package com.venombanchecker.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.webkit.CookieManager;
import android.webkit.WebStorage;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Direct Telegram login and account sync for the Android app.
 *
 * Login is the Telegram Login widget in an in-app WebView on a
 * blank page at the trusted check origin (the check website
 * itself never loads); only its id_token crosses the JS bridge
 * and is sent for server verification as an app_widget_login
 * relay event. Sync rides the existing encrypted relay (app
 * events out, per-session response chunks back). The contract is
 * docs/app-telegram-link.md in the parent project. No bot token,
 * no bot chat and no extra service are involved. A pending
 * one-time-code login from an older build still finishes by
 * polling, but no new one is started.
 *
 * Synced history is a separate cache merged for display only:
 * the on-device SQLite history stays append-only and is never
 * rewritten or cleared by sync or disconnect. Favorites, watches,
 * settings and the profile name merge into the local store while
 * connected; a pre-login baseline plus the numbers/fields the
 * user changed while connected are restored on disconnect, so
 * synced data clears immediately and local data stays.
 */
final class TelegramSync {
    private TelegramSync() {}

    static final int DISCONNECTED = 0;
    static final int PENDING = 1;
    static final int CONNECTED = 2;

    private static final String PREFS = "venom_telegram_sync";
    private static final String SECURE_PREFS = "venom_telegram_secure_v1";
    private static final String KEY_ALIAS = "venom_telegram_sync_key_v1";
    private static final long LOGIN_TTL_MS = 10L * 60L * 1000L;
    // The relay is processed by a once-a-minute server task, so a
    // response can legitimately take over a minute (event sent just
    // after a tick, or queued behind one busy batch). One combined
    // push+pull poll of 150s covers two ticks; the old two 45s
    // phases timed out before the first tick and then ignored the
    // acks that arrived during the pull phase, failing the cycle
    // even though the server had done the work.
    private static final long SYNC_POLL_MS = 150_000L;
    private static final long PHOTO_REFRESH_MS = 24L * 60L * 60L * 1000L;
    private static final Object APPLY_LOCK = new Object();
    private static final Object SECURE_LOCK = new Object();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    interface Listener {
        /** errorKind: null, or connected/disconnected/login_expired/
         *  connect_failed/rate_limited/session_expired/sync_failed. */
        void onTelegramSyncChanged(String errorKind);
    }

    // Sync status shown to the user (see SyncCore.syncStatus).
    static final int SYNC_IDLE = SyncCore.SYNC_IDLE;
    static final int SYNC_SYNCING = SyncCore.SYNC_SYNCING;
    static final int SYNC_FINISHED = SyncCore.SYNC_FINISHED;
    static final int SYNC_FAILED = SyncCore.SYNC_FAILED;
    /**
     * Safety net for a cycle whose thread wedges (a relay read
     * that never ends): far beyond the bounded push/pull polls,
     * the status is marked failed and the flag cleared so the
     * UI can never sit on "syncing" forever. The wedged thread,
     * if it ever returns, cannot overwrite a newer cycle.
     */
    private static final long SYNC_WATCHDOG_MS = 4L * 60L * 1000L;

    private static Listener listener;
    private static volatile boolean syncing;
    /** Owner token of the live sync cycle; only its owner (or
     *  disconnect/the watchdog) may clear the syncing flag. */
    private static volatile long syncOwner;
    private static volatile long syncStartedAtMs;
    private static Runnable syncWatchdog;
    private static volatile boolean rerunRequested;
    private static volatile boolean rerunPushAll;
    private static volatile boolean loginPolling;
    private static Runnable debouncedSync;

    static void setListener(Listener value) { listener = value; }
    static void clearListener(Listener value) {
        if (listener == value) listener = null;
    }

    private static void notifyListener(final String errorKind) {
        final Listener current = listener;
        if (current == null) return;
        MAIN.post(new Runnable() {
            @Override public void run() {
                current.onTelegramSyncChanged(errorKind);
            }
        });
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int state(Context ctx) {
        String value = prefs(ctx).getString("state", "");
        if ("connected".equals(value)) return CONNECTED;
        if ("pending".equals(value)) return PENDING;
        return DISCONNECTED;
    }

    static boolean isConnected(Context ctx) {
        return state(ctx) == CONNECTED;
    }

    static boolean isPending(Context ctx) {
        return state(ctx) == PENDING;
    }

    /**
     * True only while a sync cycle is actually running. Login
     * polling is not syncing: including it left the connected
     * card showing "syncing" after login finished, because the
     * login thread cleared its flag silently after the last
     * listener notification.
     */
    static boolean isSyncing() { return syncing; }

    static long lastSyncedAt(Context ctx) {
        return prefs(ctx).getLong("lastSyncedAt", 0L);
    }

    /** When the last sync cycle started, 0 when none recorded. */
    static long lastSyncAttemptAt(Context ctx) {
        return prefs(ctx).getLong("lastSyncAttemptAt", 0L);
    }

    /**
     * When the last sync cycle failed, 0 when none recorded.
     * Kept after a later success as history; compare with
     * lastSyncedAt (or use syncStatus) for the current state.
     */
    static long lastSyncFailedAt(Context ctx) {
        return prefs(ctx).getLong("lastSyncFailedAt", 0L);
    }

    /** Last sync failure kind (sync_failed/rate_limited/...). */
    static String lastSyncError(Context ctx) {
        return value(prefs(ctx).getString("lastSyncError", ""));
    }

    /**
     * SYNC_IDLE / SYNC_SYNCING / SYNC_FINISHED / SYNC_FAILED.
     * Never stuck on syncing: with no live cycle a persisted
     * "syncing" (process death, cancel, disconnect) resolves to
     * failed/finished/idle from the recorded timestamps.
     */
    static int syncStatus(Context ctx) {
        SharedPreferences p = prefs(ctx);
        return SyncCore.syncStatus(syncing,
                p.getString("syncStatus", ""),
                p.getLong("lastSyncedAt", 0L),
                p.getLong("lastSyncFailedAt", 0L));
    }

    static long pendingExpiresAt(Context ctx) {
        return prefs(ctx).getLong("pendingExpiresAt", 0L);
    }

    /**
     * Begin a sync cycle: claim the syncing flag under a fresh
     * owner token, record the attempt, arm the watchdog and
     * notify. Returns the owner token, or -1 when a cycle is
     * already running (the caller then requests a rerun).
     */
    private static synchronized long beginSyncCycle(Context app) {
        if (syncing) return -1L;
        syncing = true;
        syncOwner = syncOwner + 1L;
        final long owner = syncOwner;
        syncStartedAtMs = System.currentTimeMillis();
        prefs(app).edit()
                .putString("syncStatus", "syncing")
                .putLong("lastSyncAttemptAt", syncStartedAtMs)
                .apply();
        if (syncWatchdog != null) {
            MAIN.removeCallbacks(syncWatchdog);
        }
        syncWatchdog = new Runnable() {
            @Override public void run() {
                if (syncing && syncOwner == owner) {
                    noteFailure(app);
                    endSyncCycle(app, owner, "sync_failed");
                }
            }
        };
        MAIN.postDelayed(syncWatchdog, SYNC_WATCHDOG_MS);
        notifyListener(null);
        return owner;
    }

    /**
     * End the cycle owned by {@code owner} with a terminal
     * outcome ("finished", "sync_failed", "rate_limited",
     * "session_expired" or "cancelled"): clear the flag, persist
     * finished/failed plus last-synced/last-failed times, and
     * notify so the UI always leaves the syncing state. A stale
     * owner (watchdog, disconnect or a newer cycle took over)
     * changes nothing. "finished" is the only outcome that
     * advances lastSyncedAt.
     */
    private static synchronized void endSyncCycle(Context app,
                                                  long owner,
                                                  String outcome) {
        if (!syncing || syncOwner != owner) return;
        syncing = false;
        syncStartedAtMs = 0L;
        if (syncWatchdog != null) {
            MAIN.removeCallbacks(syncWatchdog);
            syncWatchdog = null;
        }
        long now = System.currentTimeMillis();
        SharedPreferences.Editor ed = prefs(app).edit();
        if ("finished".equals(outcome)) {
            ed.putString("syncStatus", "done")
                    // Fingerprint of the state this cycle landed
                    // (remote applies included), so unchanged
                    // open/resume/check nudges do not sync again.
                    // A change made during the cycle keeps its
                    // dirty mark, which stays pending regardless.
                    .putString("lastSyncFingerprint",
                            syncFingerprint(app))
                    .putLong("lastSyncedAt", now)
                    .putInt("failures", 0)
                    .putLong("nextRetryAt", 0L)
                    .remove("lastSyncError");
        } else if ("cancelled".equals(outcome)
                || "session_expired".equals(outcome)) {
            // Disconnect/session clearing owns the stored state;
            // only the live flag ends here.
            ed.remove("syncStatus");
        } else {
            ed.putString("syncStatus", "failed")
                    .putLong("lastSyncFailedAt", now)
                    .putString("lastSyncError",
                            outcome == null ? "sync_failed" : outcome);
        }
        ed.apply();
        notifyListener(null);
    }

    /** Drop the live sync flag without touching stored state. */
    private static synchronized void abandonSyncCycle() {
        syncing = false;
        syncStartedAtMs = 0L;
        syncOwner = syncOwner + 1L;
        if (syncWatchdog != null) {
            MAIN.removeCallbacks(syncWatchdog);
            syncWatchdog = null;
        }
        rerunRequested = false;
        rerunPushAll = false;
    }

    static final class ProfileInfo {
        String name = "";
        String telegramName = "";
        String username = "";
        String telegramId = "";
        String photoDataUri = "";
    }

    static ProfileInfo profile(Context ctx) {
        if (!isConnected(ctx)) return null;
        SharedPreferences p = prefs(ctx);
        ProfileInfo info = new ProfileInfo();
        info.name = value(p.getString("profileName", ""));
        info.telegramName = value(p.getString("telegramName", ""));
        info.username = value(p.getString("telegramUsername", ""));
        info.telegramId = value(p.getString("telegramId", ""));
        info.photoDataUri = value(p.getString("profilePhoto", ""));
        return info;
    }

    private static String value(String v) { return v == null ? "" : v; }

    // ---- secure session storage (AndroidKeyStore-backed) ----

    private static SecretKey secureKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            return (SecretKey) keyStore.getKey(KEY_ALIAS, null);
        }
        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT
                        | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(
                        KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }

    private static boolean securePut(Context ctx, String key, String plain) {
        synchronized (SECURE_LOCK) {
            try {
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, secureKey());
                byte[] iv = cipher.getIV();
                byte[] ct = cipher.doFinal(
                        plain.getBytes(StandardCharsets.UTF_8));
                byte[] blob = new byte[iv.length + ct.length];
                System.arraycopy(iv, 0, blob, 0, iv.length);
                System.arraycopy(ct, 0, blob, iv.length, ct.length);
                return ctx.getApplicationContext()
                        .getSharedPreferences(SECURE_PREFS,
                                Context.MODE_PRIVATE)
                        .edit()
                        .putString(key, SyncCore.base64Encode(blob))
                        .commit();
            } catch (Exception e) {
                return false;
            }
        }
    }

    private static String secureGet(Context ctx, String key) {
        synchronized (SECURE_LOCK) {
            try {
                String encoded = ctx.getApplicationContext()
                        .getSharedPreferences(SECURE_PREFS,
                                Context.MODE_PRIVATE)
                        .getString(key, null);
                byte[] blob = SyncCore.base64Decode(encoded);
                if (blob == null || blob.length < 29) return null;
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, secureKey(),
                        new GCMParameterSpec(128, blob, 0, 12));
                byte[] plain = cipher.doFinal(blob, 12, blob.length - 12);
                return new String(plain, StandardCharsets.UTF_8);
            } catch (Exception e) {
                return null;
            }
        }
    }

    private static void secureRemove(Context ctx, String key) {
        synchronized (SECURE_LOCK) {
            ctx.getApplicationContext()
                    .getSharedPreferences(SECURE_PREFS,
                            Context.MODE_PRIVATE)
                    .edit().remove(key).commit();
        }
    }

    private static void secureClear(Context ctx) {
        synchronized (SECURE_LOCK) {
            ctx.getApplicationContext()
                    .getSharedPreferences(SECURE_PREFS,
                            Context.MODE_PRIVATE)
                    .edit().clear().commit();
            try {
                KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
                keyStore.load(null);
                if (keyStore.containsAlias(KEY_ALIAS)) {
                    keyStore.deleteEntry(KEY_ALIAS);
                }
            } catch (Exception ignored) {}
        }
    }

    // ---- local change marks (called by Store mutations) ----

    /**
     * Record a local change for the next sync. Prefs only, no
     * network and no locks, so Store can call it while holding
     * its own lock. Touched numbers/fields are what disconnect
     * keeps as the user's own data.
     */
    static void markLocalChange(Context ctx, String domain, String key) {
        try {
            SharedPreferences p = prefs(ctx);
            Set<String> dirty = stringSet(p.getString("dirty", ""));
            dirty.add(domain);
            SharedPreferences.Editor ed = p.edit()
                    .putString("dirty", joinSet(dirty))
                    .putLong("dirtyVersion",
                            p.getLong("dirtyVersion", 0L) + 1L);
            String state = p.getString("state", "");
            if (("connected".equals(state) || "pending".equals(state))
                    && key != null) {
                if ("favorites".equals(domain)) {
                    Set<String> touched =
                            stringSet(p.getString("touchedFav", ""));
                    touched.add(key);
                    ed.putString("touchedFav", joinSet(touched));
                } else if ("watches".equals(domain)) {
                    Set<String> touched =
                            stringSet(p.getString("touchedWatch", ""));
                    touched.add(key);
                    ed.putString("touchedWatch", joinSet(touched));
                } else if ("settings".equals(domain)) {
                    Set<String> touched =
                            stringSet(p.getString("touchedSettings", ""));
                    touched.add(key);
                    ed.putString("touchedSettings", joinSet(touched));
                }
            }
            if (("connected".equals(state) || "pending".equals(state))
                    && "profile".equals(domain)) {
                ed.putBoolean("touchedProfile", true);
            }
            ed.apply();
        } catch (Exception ignored) {}
    }

    private static Set<String> stringSet(String raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                if (!part.trim().isEmpty()) out.add(part.trim());
            }
        }
        return out;
    }

    private static String joinSet(Set<String> set) {
        StringBuilder out = new StringBuilder();
        for (String part : set) {
            if (out.length() > 0) out.append(',');
            out.append(part);
        }
        return out.toString();
    }

    private static Set<String> dirtyDomains(Context ctx) {
        return stringSet(prefs(ctx).getString("dirty", ""));
    }

    private static void addDirty(Context ctx, String domain) {
        SharedPreferences p = prefs(ctx);
        Set<String> dirty = stringSet(p.getString("dirty", ""));
        dirty.add(domain);
        p.edit().putString("dirty", joinSet(dirty)).apply();
    }

    private static void clearDirty(Context ctx, Set<String> domains) {
        SharedPreferences p = prefs(ctx);
        Set<String> dirty = stringSet(p.getString("dirty", ""));
        dirty.removeAll(domains);
        p.edit().putString("dirty", joinSet(dirty)).apply();
    }

    /**
     * Canonical fingerprint of everything sync pushes: history
     * size/newest entry, favorite and watch records, synced
     * settings values+stamps and the profile name+stamp. Remote
     * applies are part of the fingerprint recorded when a cycle
     * finishes, so they never look like a new local change.
     */
    private static String syncFingerprint(Context app) {
        try {
            Store store = Store.get(app);
            StringBuilder out = new StringBuilder();
            out.append("h:").append(store.historySize()).append(':');
            List<Store.Entry> newest = store.historyPage(0, 1);
            if (!newest.isEmpty()) {
                Store.Entry e = newest.get(0);
                out.append(entryId(e)).append('|').append(e.checkedAt)
                        .append('|').append(SyncCore.digits(e.phone))
                        .append('|').append(e.status);
            }
            appendRecords(out.append(";f:"),
                    store.favoriteRecords(), true);
            appendRecords(out.append(";w:"),
                    store.watchRecords(), false);
            out.append(";s:")
                    .append(store.language()).append('|')
                    .append(store.settingsStamp("language")).append('|')
                    .append(store.theme()).append('|')
                    .append(store.settingsStamp("theme")).append('|')
                    .append(store.notifications()).append('|')
                    .append(store.settingsStamp("notify")).append('|')
                    .append(store.saveResults()).append('|')
                    .append(store.settingsStamp("saveResults"));
            out.append(";p:").append(store.username()).append('|')
                    .append(store.profileStamp());
            return SyncCore.sha256Hex(out.toString());
        } catch (Exception e) {
            // Deterministic fallback: dirty marks still gate
            // real changes, and this alone cannot loop syncs.
            return "unreadable";
        }
    }

    private static void appendRecords(StringBuilder out,
                                      List<Map<String, Object>> records,
                                      boolean withAddedAt) {
        List<Map<String, Object>> sorted = new ArrayList<>(records);
        java.util.Collections.sort(sorted,
                new java.util.Comparator<Map<String, Object>>() {
                    @Override public int compare(Map<String, Object> a,
                                                 Map<String, Object> b) {
                        return SyncCore.digits(Json.str(a, "number"))
                                .compareTo(SyncCore.digits(
                                        Json.str(b, "number")));
                    }
                });
        for (Map<String, Object> record : sorted) {
            out.append(SyncCore.digits(Json.str(record, "number")))
                    .append('|');
            if (withAddedAt) {
                out.append(SyncCore.num(record.get("addedAt")))
                        .append('|');
            }
            out.append(SyncCore.num(record.get("updatedAt")))
                    .append('|')
                    .append(Boolean.TRUE.equals(
                            Json.bool(record, "deleted")))
                    .append(',');
        }
    }

    /**
     * True when an automatic sync has work: dirty domains, a
     * changed fingerprint, or no finished cycle yet for this
     * connection (first sync). This is the only gate automatic
     * triggers (open/resume, after a check, settings nudges)
     * use; manual Sync Now / pull-refresh stay explicit.
     */
    private static boolean hasPendingChange(Context app) {
        SharedPreferences p = prefs(app);
        return SyncCore.syncPending(!dirtyDomains(app).isEmpty(),
                syncFingerprint(app),
                p.getString("lastSyncFingerprint", ""),
                p.getLong("lastSyncedAt", 0L));
    }

    /**
     * Resolve a persisted status with no live cycle so the UI
     * never sticks on "syncing" and a finished sync stays
     * persisted as "done": an interrupted cycle resolves to
     * done when the last success is at least as new as the last
     * failure, failed when a failure is newer, idle otherwise.
     * Returns true when the stored status changed.
     */
    private static boolean repairPersistedStatus(Context app) {
        if (syncing) return false;
        SharedPreferences p = prefs(app);
        String persisted = p.getString("syncStatus", "");
        long lastSynced = p.getLong("lastSyncedAt", 0L);
        long lastFailed = p.getLong("lastSyncFailedAt", 0L);
        String resolved;
        if ("syncing".equals(persisted)) {
            resolved = lastFailed > lastSynced ? "failed"
                    : lastSynced > 0L ? "done" : "";
        } else if ("finished".equals(persisted)
                && lastSynced >= lastFailed && lastSynced > 0L) {
            resolved = "done";
        } else {
            return false;
        }
        SharedPreferences.Editor ed = p.edit();
        if (resolved.isEmpty()) ed.remove("syncStatus");
        else ed.putString("syncStatus", resolved);
        ed.apply();
        return true;
    }

    // ---- merged display data ----

    private static List<Store.Entry> syncedHistory(Context ctx) {
        List<Store.Entry> out = new ArrayList<>();
        if (!isConnected(ctx)) return out;
        try {
            Object parsed = Json.parse(
                    prefs(ctx).getString("syncedHistory", "[]"));
            if (parsed instanceof List) {
                for (Object o : (List<?>) parsed) {
                    Store.Entry e = Store.Entry.fromJson(Json.obj(o));
                    if (e != null) out.add(e);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    /**
     * Local checks plus the synced cache, newest first. Dedupe
     * is one-for-one (multiset): a synced entry that matches a
     * local entry is the same check and is not shown twice, but
     * two identical checks (same number, moment and verdict)
     * still count as two on either side.
     */
    static List<Store.Entry> mergedHistory(Context ctx, Store store) {
        // Same lock as snapshot apply: a reader must never see a
        // half-applied snapshot (cache replaced, total not yet
        // raised, or the reverse) and flicker.
        synchronized (APPLY_LOCK) {
            return mergedFrom(store.history(), syncedHistory(ctx));
        }
    }

    private static List<Store.Entry> mergedFrom(
            List<Store.Entry> local, List<Store.Entry> synced) {
        if (synced.isEmpty()) return local;
        Map<String, Integer> localByKey = new HashMap<>();
        for (Store.Entry e : local) {
            String key = SyncCore.historyKey(
                    e.phone, e.checkedAt, e.status);
            Integer count = localByKey.get(key);
            localByKey.put(key, count == null ? 1 : count + 1);
        }
        List<Store.Entry> out = new ArrayList<>(local);
        Map<String, Integer> syncedSeen = new HashMap<>();
        for (Store.Entry e : synced) {
            String key = SyncCore.historyKey(
                    e.phone, e.checkedAt, e.status);
            Integer matched = localByKey.get(key);
            if (matched != null && matched.intValue() > 0) {
                localByKey.put(key, matched.intValue() - 1);
                continue;
            }
            // Collapse exact synced duplicates (same number,
            // moment, verdict under different server ids) to
            // one, unless local history proves repeats happened.
            Integer seen = syncedSeen.get(key);
            int seenCount = seen == null ? 0 : seen.intValue();
            syncedSeen.put(key, seenCount + 1);
            if (seenCount == 0) out.add(e);
        }
        java.util.Collections.sort(out,
                new java.util.Comparator<Store.Entry>() {
                    @Override public int compare(Store.Entry a,
                                                 Store.Entry b) {
                        if (a.checkedAt != b.checkedAt) {
                            return a.checkedAt > b.checkedAt ? -1 : 1;
                        }
                        return 0;
                    }
                });
        return out;
    }

    /**
     * Display counts [total, banned, notBanned, official, today,
     * thisWeek, unknown], exact while connected: the total is
     * the account lifetime total plus local checks the account
     * cannot include yet (not in the synced cache, not pushed
     * and acked), never frozen at the last snapshot and never
     * below the visible entries. Classification comes from the
     * visible entries; the lifetime remainder beyond the capped
     * synced cache lands in unknown so the classification sums
     * exactly to the total.
     */
    static int[] mergedCounts(Context ctx, Store store) {
        synchronized (APPLY_LOCK) {
            return mergedCountsLocked(ctx, store);
        }
    }

    private static int[] mergedCountsLocked(Context ctx, Store store) {
        List<Store.Entry> local = store.history();
        List<Store.Entry> synced = syncedHistory(ctx);
        List<Store.Entry> merged = mergedFrom(local, synced);
        List<String> statuses = new ArrayList<>(merged.size());
        List<Long> checkedAts = new ArrayList<>(merged.size());
        for (Store.Entry e : merged) {
            statuses.add(e.status);
            checkedAts.add(e.checkedAt);
        }
        long lifetime = 0L;
        if (isConnected(ctx)) {
            long total = prefs(ctx).getLong("totalSearches", 0L);
            if (total > 0L) {
                List<String> localKeys = new ArrayList<>(local.size());
                List<String> localIds = new ArrayList<>(local.size());
                for (Store.Entry e : local) {
                    localKeys.add(SyncCore.historyKey(
                            e.phone, e.checkedAt, e.status));
                    localIds.add(entryId(e));
                }
                List<String> syncedKeys = new ArrayList<>();
                for (Store.Entry e : synced) {
                    syncedKeys.add(SyncCore.historyKey(
                            e.phone, e.checkedAt, e.status));
                }
                lifetime = total + SyncCore.unsyncedLocalCount(
                        localKeys, localIds, syncedKeys,
                        pushedIds(ctx));
            }
        }
        long dayStart = startOfToday();
        long weekStart = dayStart - 6L * 24L * 60L * 60L * 1000L;
        long[] exact = SyncCore.classifyCounts(statuses, checkedAts,
                dayStart, weekStart, lifetime);
        if (isConnected(ctx)) {
            // Snapshot/ack application must not shrink the total
            // already shown (see SyncCore.stableTotal): hold the
            // persisted floor, with the held remainder classified
            // as unknown so the counts still sum exactly.
            SharedPreferences p = prefs(ctx);
            long[] stable = SyncCore.stableTotal(exact[0],
                    p.getLong("displayTotalFloor", 0L),
                    p.getLong("displayTotalBase", 0L));
            if (stable[1] != p.getLong("displayTotalFloor", 0L)
                    || stable[2] != p.getLong("displayTotalBase", 0L)) {
                p.edit().putLong("displayTotalFloor", stable[1])
                        .putLong("displayTotalBase", stable[2])
                        .apply();
            }
            exact[6] += stable[0] - exact[0];
            exact[0] = stable[0];
        }
        int[] counts = new int[7];
        for (int i = 0; i < counts.length; i++) {
            counts[i] = (int) Math.min(exact[i], Integer.MAX_VALUE);
        }
        return counts;
    }

    private static long startOfToday() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    // ---- relay transport ----

    private static byte[] relayKey() {
        return SyncCore.base64Decode(Secrets.relayKey());
    }

    /** Send one encrypted event; false when oversize or offline. */
    private static boolean sendEvent(Map<String, Object> payload) {
        try {
            int bytes = Json.write(payload)
                    .getBytes(StandardCharsets.UTF_8).length;
            if (bytes > SyncCore.MAX_EVENT_BYTES) return false;
            return Report.send(payload);
        } catch (Exception e) {
            return false;
        }
    }

    private static Map<String, Object> baseEvent(String type,
                                                 Store store,
                                                 String sessionToken) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("v", 1);
        event.put("type", type);
        event.put("eventId", SyncCore.randomEventId(RANDOM));
        event.put("installId", store.installId());
        if (sessionToken != null) event.put("sessionToken", sessionToken);
        return event;
    }

    private static final class PollState {
        long sinceSeconds;
        final SyncCore.ChunkAssembler assembler =
                new SyncCore.ChunkAssembler();
        final Set<String> seenMessageIds = new HashSet<>();

        PollState(long sinceSeconds) { this.sinceSeconds = sinceSeconds; }
    }

    /**
     * One bounded poll of the per-session topic. Returns completed
     * logical responses (possibly empty); advances the since cursor
     * with a small overlap so same-second messages are not missed,
     * deduped by message id and chunk identity.
     */
    private static List<Map<String, Object>> pollOnce(String sessionToken,
                                                      PollState poll) {
        List<Map<String, Object>> out = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            String url = Secrets.relayBase()
                    + SyncCore.topicForSessionToken(sessionToken)
                    + "/json?poll=1&since=" + poll.sinceSeconds;
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Accept", "application/x-ndjson");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return out;
            long maxTime = poll.sinceSeconds;
            int lines = 0;
            int chars = 0;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(),
                            StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    lines++;
                    chars += line.length();
                    if (lines > 4000 || chars > 4_000_000) break;
                    Map<String, Object> outer = Json.obj(Json.parse(line));
                    if (outer == null
                            || !"message".equals(Json.str(outer, "event"))) {
                        continue;
                    }
                    long time = SyncCore.num(outer.get("time"));
                    if (time > maxTime) maxTime = time;
                    String messageId = Json.str(outer, "id");
                    if (messageId != null
                            && !poll.seenMessageIds.add(messageId)) {
                        continue;
                    }
                    String envelope = Json.str(outer, "message");
                    String plain = SyncCore.decryptEnvelope(
                            envelope, relayKey());
                    if (plain == null) continue;
                    Map<String, Object> chunk = Json.obj(Json.parse(plain));
                    Map<String, Object> response =
                            poll.assembler.add(chunk);
                    if (response != null) out.add(response);
                }
            }
            if (poll.seenMessageIds.size() > 8000) {
                poll.seenMessageIds.clear();
            }
            poll.sinceSeconds = Math.max(poll.sinceSeconds, maxTime - 2L);
        } catch (Exception ignored) {
            // Bounded by the caller's deadline; a failed poll is
            // retried on the next cycle, never looped forever.
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    private interface ResponseMatcher {
        boolean done(List<Map<String, Object>> responses);
    }

    private interface CancelCheck {
        boolean cancelled();
    }

    /** Poll until the matcher is satisfied or the deadline passes. */
    private static List<Map<String, Object>> pollUntil(
            String sessionToken, PollState poll, long deadlineMs,
            ResponseMatcher matcher, CancelCheck cancel) {
        List<Map<String, Object>> all = new ArrayList<>();
        long started = System.currentTimeMillis();
        while (System.currentTimeMillis() < deadlineMs) {
            if (cancel != null && cancel.cancelled()) break;
            all.addAll(pollOnce(sessionToken, poll));
            if (matcher.done(all)) break;
            long remaining = deadlineMs - System.currentTimeMillis();
            if (remaining <= 0) break;
            long delay = Math.min(remaining,
                    SyncCore.pollDelayMs(
                            System.currentTimeMillis() - started));
            try {
                Thread.sleep(Math.max(250L, delay));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return all;
    }

    private static Map<String, Object> findResponse(
            List<Map<String, Object>> responses, String kind,
            String inReplyTo) {
        for (Map<String, Object> response : responses) {
            if (kind.equals(Json.str(response, "kind"))
                    && (inReplyTo == null || inReplyTo.equals(
                            Json.str(response, "inReplyTo")))) {
                return response;
            }
        }
        return null;
    }

    // ---- login ----

    /**
     * Start a widget login from an id_token captured by the login
     * WebView bridge: capture the local baseline, store a fresh
     * session token securely, send app_widget_login and poll the
     * per-session topic for the login result/snapshot. The
     * id_token is held in memory only for this attempt — never
     * stored, logged or decoded here; the server verifies it.
     * False when already connected/pending, the token shape is
     * wrong, or secure storage failed (nothing is stored in plain
     * text as a fallback).
     */
    static boolean startWidgetLogin(Context ctx, final String idToken) {
        final Context app = ctx.getApplicationContext();
        if (!SyncCore.validIdToken(idToken) || isConnected(app)) {
            return false;
        }
        // A fresh widget token replaces any stale pending attempt
        // (expired, or a previous login whose result never landed):
        // rejecting it here showed "could not connect" right after
        // the user confirmed in Telegram. The generation bump in
        // beginPending cancels the old poll task.
        if (isPending(app)) clearPending(app, true);
        String token = SyncCore.randomUrlToken(RANDOM, 32);
        if (!SyncCore.validSessionToken(token)) return false;
        if (!securePut(app, "sessionToken", token)) {
            secureClear(app);
            return false;
        }
        secureRemove(app, "pendingCode");
        final long generation = beginPending(app, "widget");
        startLoginTask(app, generation, new Runnable() {
            @Override public void run() {
                runWidgetLogin(app, generation, idToken);
            }
        });
        notifyListener(null);
        return true;
    }

    /** Pending state + pre-login baseline; returns the generation. */
    private static long beginPending(Context app, String mode) {
        Store store = Store.get(app);
        SharedPreferences p = prefs(app);
        long generation = p.getLong("generation", 0L) + 1L;
        p.edit()
                .putString("state", "pending")
                .putString("pendingMode", mode)
                .putLong("generation", generation)
                .putLong("pendingStartedAt", System.currentTimeMillis())
                .putLong("pendingExpiresAt",
                        System.currentTimeMillis() + LOGIN_TTL_MS)
                .putString("baseline",
                        Json.write(store.syncBaselineValues()))
                .putString("touchedFav", "")
                .putString("touchedWatch", "")
                .putString("touchedSettings", "")
                .putBoolean("touchedProfile", false)
                .putInt("failures", 0)
                .putLong("nextRetryAt", 0L)
                // A fresh login starts from an empty synced
                // cache: a previous account's history/total/
                // fingerprint must never merge into this one,
                // and the first sync always runs.
                .remove("syncedHistory")
                .remove("totalSearches")
                .remove("pushedIds")
                .remove("historyCursor")
                .remove("displayTotalFloor")
                .remove("displayTotalBase")
                .remove("lastSyncFingerprint")
                .remove("lastSyncedAt")
                .remove("telegramId")
                .remove("telegramName")
                .remove("telegramUsername")
                .remove("profileName")
                .remove("profilePhoto")
                .remove("syncStatus")
                .remove("lastSyncAttemptAt")
                .remove("lastSyncFailedAt")
                .remove("lastSyncError")
                .commit();
        return generation;
    }

    /** Resume polling a pending login after process restart. */
    static void resumeLoginPolling(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        if (!isPending(app)) return;
        if (System.currentTimeMillis() > pendingExpiresAt(app)) {
            clearPending(app, false);
            notifyListener("login_expired");
            return;
        }
        final long generation = prefs(app).getLong("generation", 0L);
        final boolean widget = "widget".equals(
                prefs(app).getString("pendingMode", ""));
        // Never replace a running/queued task for this generation:
        // a queued widget task still holds the only copy of the
        // id_token, and a poll-only resume would lose it.
        synchronized (LOGIN_THREAD_LOCK) {
            if (generation == activeLoginGeneration
                    || generation == queuedLoginGeneration) {
                return;
            }
        }
        startLoginTask(app, generation, new Runnable() {
            @Override public void run() {
                // A resumed widget login polls only: the id_token
                // was never stored, so it cannot be resent. If the
                // original event reached the server, its result is
                // still on the per-session topic; otherwise the
                // pending login expires and the user retries.
                if (widget) runWidgetLogin(app, generation, null);
                else runLogin(app, generation);
            }
        });
    }

    private static final Object LOGIN_THREAD_LOCK = new Object();
    private static Runnable queuedLoginTask;
    private static long activeLoginGeneration = -1L;
    private static long queuedLoginGeneration = -1L;

    /**
     * Run one login poll task at a time. A task started while an
     * older (cancelled/expired) poll is still unwinding is queued
     * behind it instead of being dropped, so a fresh login right
     * after a cancel still polls.
     */
    private static void startLoginTask(final Context app,
                                       final long generation,
                                       final Runnable task) {
        synchronized (LOGIN_THREAD_LOCK) {
            if (loginPolling) {
                queuedLoginTask = task;
                queuedLoginGeneration = generation;
                return;
            }
            loginPolling = true;
            activeLoginGeneration = generation;
        }
        try {
            new Thread(new Runnable() {
                @Override public void run() {
                    Runnable current = task;
                    long currentGeneration = generation;
                    while (current != null) {
                        try {
                            current.run();
                        } catch (Throwable failed) {
                            // A login task that dies must not leave
                            // a pending login (or a syncing status)
                            // behind: fail it terminally, unless a
                            // newer generation already took over.
                            if (!loginCancelled(app,
                                    currentGeneration)) {
                                clearPending(app, false);
                                notifyListener("connect_failed");
                            }
                        }
                        synchronized (LOGIN_THREAD_LOCK) {
                            current = queuedLoginTask;
                            currentGeneration =
                                    queuedLoginGeneration;
                            activeLoginGeneration =
                                    queuedLoginGeneration;
                            queuedLoginTask = null;
                            queuedLoginGeneration = -1L;
                            if (current == null) {
                                loginPolling = false;
                                activeLoginGeneration = -1L;
                            }
                        }
                        // Terminal notification: the last task
                        // ending (login done, failed, cancelled,
                        // sync cycle after login) must refresh
                        // the UI out of any waiting/syncing state.
                        notifyListener(null);
                    }
                }
            }, "telegram-login").start();
        } catch (Throwable startFailed) {
            synchronized (LOGIN_THREAD_LOCK) {
                loginPolling = false;
                activeLoginGeneration = -1L;
                queuedLoginTask = null;
                queuedLoginGeneration = -1L;
            }
            if (!loginCancelled(app, generation)) {
                clearPending(app, false);
                notifyListener("connect_failed");
            }
        }
    }

    /**
     * Widget login: send app_widget_login (id_token only, plus the
     * session token hash the response topic is derived from) and
     * poll for login_pending / login_result / sync_snapshot, then
     * apply the snapshot exactly like the code login did.
     * {@code idToken} is null when resuming after process restart
     * (poll-only; see resumeLoginPolling).
     */
    private static void runWidgetLogin(final Context app,
                                       final long generation,
                                       String idToken) {
        Store store = Store.get(app);
        String token = secureGet(app, "sessionToken");
        if (!SyncCore.validSessionToken(token)) {
            // A superseded generation must not clear the newer
            // login's pending state or session token.
            if (!loginCancelled(app, generation)) {
                clearPending(app, false);
                notifyListener("connect_failed");
            }
            return;
        }
        long startedAt = prefs(app).getLong("pendingStartedAt",
                System.currentTimeMillis());
        long deadline = pendingExpiresAt(app);
        PollState poll = new PollState(
                Math.max(0L, startedAt / 1000L - 60L));
        Set<String> loginEventIds = new HashSet<>();
        int sendAttempts = 0;
        boolean sent = idToken == null;
        if (idToken != null) {
            sendAttempts = 1;
            sent = sendWidgetLoginRequest(app, store, idToken, token,
                    loginEventIds);
        }
        boolean probed = false;
        boolean sawPending = false;
        List<Map<String, Object>> responses = new ArrayList<>();
        while (System.currentTimeMillis() < deadline) {
            if (loginCancelled(app, generation)) return;
            responses.addAll(pollOnce(token, poll));
            for (Map<String, Object> response : responses) {
                String kind = Json.str(response, "kind");
                if ("login_pending".equals(kind)) {
                    sawPending = true;
                    long expires = SyncCore.num(response.get("expiresAt"));
                    if (expires > 0) deadline = Math.min(deadline, expires);
                }
                if ("login_result".equals(kind)) {
                    // The topic is derived from this session token,
                    // so a login result on it is this login's result
                    // even when resuming without the original event
                    // id. Snapshot apply is generation-guarded.
                    if (Boolean.TRUE.equals(Json.bool(response, "ok"))) {
                        completeLogin(app, generation, response);
                    } else if (!loginCancelled(app, generation)) {
                        String error = Json.str(response, "error");
                        clearPending(app, false);
                        notifyListener("rate_limited".equals(error)
                                ? "rate_limited" : "connect_failed");
                    }
                    return;
                }
                if ("sync_snapshot".equals(kind)
                        && Boolean.TRUE.equals(Json.bool(response, "ok"))) {
                    // The login result publish was lost; a live
                    // snapshot proves the session (contract).
                    completeLogin(app, generation, response);
                    return;
                }
                if ("error".equals(kind)
                        && loginEventIds.contains(
                                Json.str(response, "inReplyTo"))) {
                    // A refused widget login (bad/expired token,
                    // rate limit, malformed event) does not fix
                    // itself by waiting.
                    if (!loginCancelled(app, generation)) {
                        String error = Json.str(response, "error");
                        clearPending(app, false);
                        notifyListener("rate_limited".equals(error)
                                ? "rate_limited" : "connect_failed");
                    }
                    return;
                }
            }
            responses.clear();
            long elapsed = System.currentTimeMillis() - startedAt;
            if (sent && !sawPending && idToken != null
                    && sendAttempts < 4
                    && elapsed > sendAttempts * 90_000L) {
                // No login_pending/result after 90s: the relay event
                // may have been lost or dead-lettered. Resending the
                // same id_token with the same session hash is safe:
                // the server treats an exact retry as a republish.
                sendAttempts++;
                sent = sendWidgetLoginRequest(app, store, idToken,
                        token, loginEventIds);
            } else if (!sent && sendAttempts < 4
                    && elapsed > sendAttempts * 30_000L) {
                // The relay never accepted the event (offline or
                // oversize): bounded resend with a fresh event id.
                // Once accepted it is retained by the relay, so it
                // is never resent after a successful send.
                sendAttempts++;
                sent = sendWidgetLoginRequest(app, store, idToken,
                        token, loginEventIds);
            } else if ((sawPending || sent) && !probed
                    && elapsed > 120_000L) {
                Map<String, Object> probe =
                        baseEvent("app_sync_pull", store, token);
                probe.put("historySinceId", 0);
                probe.put("includePhoto", true);
                sendEvent(probe);
                probed = true;
            }
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) break;
            try {
                Thread.sleep(Math.max(250L, Math.min(remaining,
                        SyncCore.pollDelayMs(elapsed))));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        if (!loginCancelled(app, generation)) {
            clearPending(app, false);
            notifyListener("login_expired");
        }
    }

    private static boolean sendWidgetLoginRequest(Context app,
                                                  Store store,
                                                  String idToken,
                                                  String token,
                                                  Set<String> eventIds) {
        Map<String, Object> event =
                baseEvent("app_widget_login", store, null);
        event.put("id_token", idToken);
        event.put("sessionTokenHash", SyncCore.sha256Hex(token));
        event.put("appVersion", appVersion(app));
        event.put("deviceName", deviceName());
        eventIds.add(Json.str(event, "eventId"));
        return sendEvent(event);
    }

    private static boolean loginCancelled(Context app, long generation) {
        SharedPreferences p = prefs(app);
        return !"pending".equals(p.getString("state", ""))
                || p.getLong("generation", 0L) != generation;
    }

    /** Legacy one-time-code login, resume-only (see class doc). */
    private static void runLogin(final Context app, final long generation) {
        Store store = Store.get(app);
        String code = secureGet(app, "pendingCode");
        String token = secureGet(app, "sessionToken");
        if (!SyncCore.validCode(code)
                || !SyncCore.validSessionToken(token)) {
            clearPending(app, false);
            notifyListener("connect_failed");
            return;
        }
        String codeHash = SyncCore.sha256Hex(code);
        String loginResponseId = "login-" + codeHash.substring(0, 24);
        long startedAt = prefs(app).getLong("pendingStartedAt",
                System.currentTimeMillis());
        long deadline = pendingExpiresAt(app);
        PollState poll = new PollState(
                Math.max(0L, startedAt / 1000L - 60L));
        Set<String> loginEventIds = new HashSet<>();
        boolean sent = sendLoginRequest(app, store, code, token,
                loginEventIds);
        boolean resent = false;
        boolean probed = false;
        boolean sawPending = false;
        List<Map<String, Object>> responses = new ArrayList<>();
        while (System.currentTimeMillis() < deadline) {
            if (loginCancelled(app, generation)) return;
            responses.addAll(pollOnce(token, poll));
            for (Map<String, Object> response : responses) {
                String kind = Json.str(response, "kind");
                if ("login_pending".equals(kind)) {
                    sawPending = true;
                    long expires = SyncCore.num(response.get("expiresAt"));
                    if (expires > 0) deadline = Math.min(deadline, expires);
                }
                if ("login_result".equals(kind)
                        && (loginResponseId.equals(
                                Json.str(response, "responseId"))
                                || loginEventIds.contains(
                                        Json.str(response, "inReplyTo")))) {
                    if (Boolean.TRUE.equals(Json.bool(response, "ok"))) {
                        completeLogin(app, generation, response);
                    } else {
                        String error = Json.str(response, "error");
                        clearPending(app, false);
                        notifyListener("rate_limited".equals(error)
                                ? "rate_limited" : "connect_failed");
                    }
                    return;
                }
                if ("sync_snapshot".equals(kind)
                        && Boolean.TRUE.equals(Json.bool(response, "ok"))) {
                    // The login result publish was lost; a live
                    // snapshot proves the session (contract).
                    completeLogin(app, generation, response);
                    return;
                }
                if ("error".equals(kind)
                        && loginEventIds.contains(
                                Json.str(response, "inReplyTo"))) {
                    String error = Json.str(response, "error");
                    if ("rate_limited".equals(error)) {
                        clearPending(app, false);
                        notifyListener("rate_limited");
                        return;
                    }
                }
            }
            responses.clear();
            long elapsed = System.currentTimeMillis() - startedAt;
            if (!sent || (!sawPending && !resent && elapsed > 120_000L)) {
                // One bounded resend with a fresh event id.
                sent = sendLoginRequest(app, store, code, token,
                        loginEventIds);
                resent = true;
            } else if (sawPending && !probed && elapsed > 180_000L) {
                Map<String, Object> probe =
                        baseEvent("app_sync_pull", store, token);
                probe.put("historySinceId", 0);
                probe.put("includePhoto", true);
                sendEvent(probe);
                probed = true;
            }
            long remaining = deadline - System.currentTimeMillis();
            if (remaining <= 0) break;
            try {
                Thread.sleep(Math.max(250L, Math.min(remaining,
                        SyncCore.pollDelayMs(elapsed))));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        if (!loginCancelled(app, generation)) {
            clearPending(app, false);
            notifyListener("login_expired");
        }
    }

    private static boolean sendLoginRequest(Context app, Store store,
                                            String code, String token,
                                            Set<String> eventIds) {
        Map<String, Object> event =
                baseEvent("app_login_request", store, null);
        event.put("codeHash", SyncCore.sha256Hex(code));
        event.put("sessionTokenHash", SyncCore.sha256Hex(token));
        event.put("appVersion", appVersion(app));
        event.put("deviceName", deviceName());
        eventIds.add(Json.str(event, "eventId"));
        return sendEvent(event);
    }

    private static String appVersion(Context app) {
        try {
            String name = app.getPackageManager()
                    .getPackageInfo(app.getPackageName(), 0).versionName;
            return name == null ? "" : name;
        } catch (Exception e) {
            return "";
        }
    }

    private static String deviceName() {
        String name = ((Build.MANUFACTURER == null ? ""
                : Build.MANUFACTURER) + " "
                + (Build.MODEL == null ? "" : Build.MODEL)).trim();
        return name.length() > 64 ? name.substring(0, 64) : name;
    }

    private static void completeLogin(Context app, long generation,
                                      Map<String, Object> snapshot) {
        synchronized (APPLY_LOCK) {
            if (loginCancelled(app, generation)) return;
            prefs(app).edit()
                    .putString("state", "connected")
                    .remove("pendingExpiresAt")
                    .remove("pendingStartedAt")
                    .remove("pendingMode")
                    .putString("syncStatus", "done")
                    .putLong("lastSyncedAt", System.currentTimeMillis())
                    .remove("lastSyncFailedAt")
                    .remove("lastSyncError")
                    .commit();
            secureRemove(app, "pendingCode");
            // A local display name gets its last-writer-wins say
            // in the first push instead of being overwritten here.
            Map<String, Object> profile =
                    Json.obj(snapshot.get("profile"));
            String remoteName = profile == null ? null
                    : Json.str(profile, "name");
            Store store = Store.get(app);
            if (!store.username().isEmpty()
                    && remoteName != null
                    && !store.username().equals(
                            Inputs.cleanName(remoteName))) {
                addDirty(app, "profile");
            }
            applySnapshot(app, snapshot, true, false);
        }
        notifyListener("connected");
        // Push the local union up, then pull anything newer.
        runSyncCycle(app, true, true, false);
    }

    /** Cancel a pending login; local data is untouched. */
    static void cancelLogin(Context ctx) {
        final Context app = ctx.getApplicationContext();
        if (!isPending(app)) return;
        final String token = secureGet(app, "sessionToken");
        clearPending(app, true);
        if (token != null) {
            // Best effort: invalidate server-side if the login
            // completed just before the cancel landed.
            new Thread(new Runnable() {
                @Override public void run() {
                    sendEvent(baseEvent("app_disconnect",
                            Store.get(app), token));
                }
            }, "telegram-cancel").start();
        }
        notifyListener(null);
    }

    private static void clearPending(Context app, boolean bumpGeneration) {
        synchronized (APPLY_LOCK) {
            SharedPreferences p = prefs(app);
            SharedPreferences.Editor ed = p.edit()
                    .putString("state", "disconnected")
                    .remove("pendingExpiresAt")
                    .remove("pendingStartedAt")
                    .remove("pendingMode")
                    .remove("baseline")
                    .putString("touchedFav", "")
                    .putString("touchedWatch", "")
                    .putString("touchedSettings", "")
                    .putBoolean("touchedProfile", false)
                    .remove("syncStatus")
                    .remove("lastSyncAttemptAt")
                    .remove("lastSyncFailedAt")
                    .remove("lastSyncError");
            if (bumpGeneration) {
                ed.putLong("generation",
                        p.getLong("generation", 0L) + 1L);
            }
            ed.commit();
            secureClear(app);
        }
    }

    // ---- snapshot apply ----

    private static String effectiveLanguage(Store store) {
        String saved = store.language();
        if (saved != null && !saved.isEmpty()) return saved;
        String system = Locale.getDefault().getLanguage();
        for (String code : I18n.CODES) {
            if (code.equals(system)) return system;
        }
        return "en";
    }

    private static boolean knownLanguage(String code) {
        if (code == null) return false;
        for (String known : I18n.CODES) {
            if (known.equals(code)) return true;
        }
        return false;
    }

    /**
     * Merge one server snapshot into local state. Favorites and
     * watches merge by last-writer-wins records (tombstones
     * included), settings per field by stamp, history into the
     * synced cache only. Returns true when visible data changed.
     * Caller must hold APPLY_LOCK or accept the internal lock.
     */
    private static boolean applySnapshot(Context app,
                                         Map<String, Object> snapshot,
                                         boolean photoAuthoritative,
                                         boolean profileAuthoritative) {
        if (snapshot == null) return false;
        synchronized (APPLY_LOCK) {
            if (!isConnected(app)) return false;
            Store store = Store.get(app);
            SharedPreferences p = prefs(app);
            SharedPreferences.Editor ed = p.edit();
            boolean changed = false;

            Map<String, Object> profile =
                    Json.obj(snapshot.get("profile"));
            if (profile != null) {
                String telegramId = Json.str(profile, "telegramId");
                if (telegramId == null) {
                    telegramId = Json.str(snapshot, "telegramId");
                }
                if (telegramId != null) {
                    ed.putString("telegramId", telegramId);
                }
                String telegramName = Json.str(profile, "telegramName");
                if (telegramName != null) {
                    ed.putString("telegramName",
                            Inputs.cleanName(telegramName));
                }
                String username = Json.str(profile, "username");
                ed.putString("telegramUsername",
                        username == null ? "" : username);
                String name = Json.str(profile, "name");
                if (name != null) {
                    String cleaned = Inputs.cleanName(name);
                    ed.putString("profileName", cleaned);
                    boolean localDirty =
                            dirtyDomains(app).contains("profile");
                    if (profileAuthoritative || !localDirty
                            || store.username().isEmpty()) {
                        if (!cleaned.equals(store.username())) {
                            store.applyRemoteUsername(cleaned,
                                    SyncCore.num(snapshot.get("serverTime")));
                            changed = true;
                        }
                    }
                }
                if (photoAuthoritative) {
                    String photo = Json.str(profile, "photo");
                    if (photo != null
                            && SyncCore.decodePhotoDataUri(photo,
                                    16 * 1024) != null) {
                        ed.putString("profilePhoto", photo);
                    } else {
                        ed.remove("profilePhoto");
                    }
                    ed.putLong("lastPhotoAt", System.currentTimeMillis());
                    changed = true;
                }
                String photoFileId = Json.str(profile, "photoFileId");
                String photoUniqueId = Json.str(profile, "photoUniqueId");
                if (photoFileId != null) {
                    ed.putString("photoFileId", photoFileId);
                }
                if (photoUniqueId != null) {
                    ed.putString("photoUniqueId", photoUniqueId);
                }
            }

            Map<String, Object> settings =
                    Json.obj(snapshot.get("settings"));
            Map<String, Object> stamps =
                    Json.obj(snapshot.get("settingsUpdatedAt"));
            if (settings != null) {
                for (String field : new String[]{"language", "theme",
                        "notify", "saveResults"}) {
                    if (!settings.containsKey(field)) continue;
                    long remoteStamp = stamps == null ? 0L
                            : SyncCore.num(stamps.get(field));
                    ed.putLong("serverStamp_" + field, remoteStamp);
                    if (!SyncCore.remoteSettingWins(
                            store.settingsStamp(field), remoteStamp)) {
                        continue;
                    }
                    if ("language".equals(field)) {
                        String language = Json.str(settings, field);
                        if (knownLanguage(language)
                                && !language.equals(store.language())) {
                            store.applyRemoteLanguage(language,
                                    remoteStamp);
                            changed = true;
                        }
                    } else if ("theme".equals(field)) {
                        int theme = SyncCore.themeFromServer(
                                Json.str(settings, field));
                        if (theme >= 0 && theme != store.theme()) {
                            store.applyRemoteTheme(theme, remoteStamp);
                            changed = true;
                        }
                    } else if ("notify".equals(field)) {
                        Boolean notify = Json.bool(settings, field);
                        if (notify != null
                                && notify.booleanValue()
                                        != store.notifications()) {
                            store.applyRemoteNotifications(notify,
                                    remoteStamp);
                            changed = true;
                        }
                    } else if ("saveResults".equals(field)) {
                        Boolean save = Json.bool(settings, field);
                        if (save != null
                                && save.booleanValue()
                                        != store.saveResults()) {
                            store.applyRemoteSaveResults(save,
                                    remoteStamp);
                            changed = true;
                        }
                    }
                }
            }

            Object favoritesValue = snapshot.get("favorites");
            if (favoritesValue instanceof List) {
                List<Map<String, Object>> localRecords =
                        store.favoriteRecords();
                ensureFavoriteRecords(store, localRecords);
                Map<String, Map<String, Object>> merged =
                        SyncCore.mergeRecords(localRecords,
                                Store.recordList(favoritesValue));
                Set<String> active = new LinkedHashSet<>();
                List<Map<String, Object>> records = new ArrayList<>();
                for (Map<String, Object> record : merged.values()) {
                    records.add(record);
                    if (!Boolean.TRUE.equals(
                            Json.bool(record, "deleted"))) {
                        active.add(Json.str(record, "number"));
                    }
                }
                if (!active.equals(store.favorites())) changed = true;
                store.replaceFavoritesFromSync(active, records);
            }

            Object watchesValue = snapshot.get("watches");
            if (watchesValue instanceof List) {
                if (applyWatches(app, store,
                        Store.recordList(watchesValue))) {
                    changed = true;
                }
            }

            Object historyValue = snapshot.get("history");
            if (historyValue instanceof List) {
                if (applySyncedHistory(app, (List<?>) historyValue)) {
                    changed = true;
                }
            }
            long cursor = SyncCore.num(snapshot.get("historyCursor"));
            if (cursor > p.getLong("historyCursor", 0L)) {
                ed.putLong("historyCursor", cursor);
            }
            long total = SyncCore.num(snapshot.get("totalSearches"));
            if (total > p.getLong("totalSearches", 0L)) {
                ed.putLong("totalSearches", total);
                changed = true;
            }
            long sessionExpires =
                    SyncCore.num(snapshot.get("sessionExpiresAt"));
            if (sessionExpires > 0) {
                ed.putLong("sessionExpiresAt", sessionExpires);
            }
            ed.apply();
            return changed;
        }
    }

    private static void ensureFavoriteRecords(
            Store store, List<Map<String, Object>> records) {
        Set<String> covered = new HashSet<>();
        for (Map<String, Object> record : records) {
            covered.add(SyncCore.digits(Json.str(record, "number")));
        }
        for (String number : store.favorites()) {
            if (covered.add(number)) {
                Map<String, Object> record = new LinkedHashMap<>();
                record.put("number", number);
                record.put("addedAt", store.memberSince());
                record.put("updatedAt", store.memberSince());
                record.put("deleted", false);
                records.add(record);
            }
        }
    }

    private static boolean applyWatches(
            Context app, Store store,
            List<Map<String, Object>> remoteWatches) {
        List<Map<String, Object>> localRecords = store.watchRecords();
        Map<String, Store.WatchEntry> localByNumber = new HashMap<>();
        for (Store.WatchEntry w : store.allWatches()) {
            localByNumber.put(SyncCore.digits(w.phone), w);
        }
        Set<String> covered = new HashSet<>();
        for (Map<String, Object> record : localRecords) {
            covered.add(SyncCore.digits(Json.str(record, "number")));
        }
        for (Store.WatchEntry w : store.allWatches()) {
            String number = SyncCore.digits(w.phone);
            if (covered.add(number)) {
                Map<String, Object> record = new LinkedHashMap<>();
                record.put("number", number);
                record.put("updatedAt", w.terminal
                        ? Math.max(w.outcomeAt, w.watchStart)
                        : Math.max(w.watchStart, store.memberSince()));
                record.put("deleted", w.terminal);
                localRecords.add(record);
            }
        }
        // Remote watch objects carry the rich fields; keep them
        // beside the merge so a new watch can be built from them.
        Map<String, Map<String, Object>> remoteByNumber = new HashMap<>();
        for (Map<String, Object> w : remoteWatches) {
            remoteByNumber.put(
                    SyncCore.digits(Json.str(w, "number")), w);
        }
        Map<String, Map<String, Object>> merged =
                SyncCore.mergeRecords(localRecords, remoteWatches);
        List<Map<String, Object>> records = new ArrayList<>();
        List<Store.WatchEntry> active = new ArrayList<>();
        Set<String> activeNumbers = new HashSet<>();
        for (Map<String, Object> record : merged.values()) {
            // Store only the record fields, not the rich payload.
            Map<String, Object> slim = new LinkedHashMap<>();
            slim.put("number", Json.str(record, "number"));
            slim.put("updatedAt", SyncCore.num(record.get("updatedAt")));
            slim.put("deleted", Boolean.TRUE.equals(
                    Json.bool(record, "deleted")));
            records.add(slim);
            if (Boolean.TRUE.equals(Json.bool(record, "deleted"))) {
                continue;
            }
            String number = Json.str(record, "number");
            Store.WatchEntry entry = localByNumber.get(number);
            if (entry == null) {
                entry = watchFromRemote(remoteByNumber.get(number),
                        number);
            } else {
                entry = entry.copy();
                if (entry.terminal) {
                    // Re-added on the account: start a fresh cycle.
                    entry.terminal = false;
                    entry.outcomeDone = false;
                    entry.outcomeAt = 0L;
                    entry.pendingAlert = false;
                    entry.nextCheck = Watch.nextCheckAt(
                            System.currentTimeMillis(), entry.watchStart,
                            entry.lastChecked, entry.appealCreatedAt,
                            false, Watch.isPermanent(entry.banType),
                            entry.banDate);
                    if (entry.nextCheck < 0) {
                        entry.nextCheck = System.currentTimeMillis()
                                + 6L * Watch.HOUR;
                    }
                }
            }
            if (entry != null && activeNumbers.add(number)) {
                active.add(entry);
            }
        }
        // Account cap is 20 active; keep the newest watches.
        java.util.Collections.sort(active,
                new java.util.Comparator<Store.WatchEntry>() {
                    @Override public int compare(Store.WatchEntry a,
                                                 Store.WatchEntry b) {
                        if (a.watchStart != b.watchStart) {
                            return a.watchStart > b.watchStart ? -1 : 1;
                        }
                        return 0;
                    }
                });
        List<Store.WatchEntry> result = new ArrayList<>();
        Set<String> kept = new HashSet<>();
        for (Store.WatchEntry w : active) {
            if (result.size() >= Watch.MAX_WATCHES) break;
            result.add(w);
            kept.add(SyncCore.digits(w.phone));
        }
        // Completed local watches stay as completed history.
        for (Store.WatchEntry w : store.allWatches()) {
            String number = SyncCore.digits(w.phone);
            if (w.terminal && !kept.contains(number)) {
                result.add(w.copy());
            }
        }
        Set<String> before = new HashSet<>();
        for (Store.WatchEntry w : store.watches()) {
            before.add(SyncCore.digits(w.phone));
        }
        store.replaceWatchesFromSync(result, records);
        Notify.scheduleNext(app);
        return !before.equals(kept);
    }

    private static Store.WatchEntry watchFromRemote(
            Map<String, Object> remote, String number) {
        if (number == null || number.isEmpty()) return null;
        Store.WatchEntry w = new Store.WatchEntry();
        w.phone = "+" + number;
        String[] detected = Countries.detect(number);
        w.countryIso = detected == null ? null : detected[0];
        w.countryName = w.countryIso == null ? null
                : Countries.byIso(w.countryIso)[1];
        w.status = "banned";
        w.source = "telegram";
        long now = System.currentTimeMillis();
        w.watchStart = now;
        w.lastChecked = now;
        if (remote != null) {
            String lastStatus = Json.str(remote, "lastStatus");
            if (lastStatus != null) {
                w.status = SyncCore.toAppStatus(lastStatus);
            }
            w.banType = Json.str(remote, "banType");
            w.appealStatus = Json.str(remote, "appealStatus");
            w.appealCreatedAt =
                    SyncCore.num(remote.get("appealCreatedAt"));
            w.banDate = SyncCore.num(remote.get("banDate"));
            w.canAppeal = Json.bool(remote, "canAppeal");
            long created = SyncCore.num(remote.get("createdAt"));
            if (created > 0) w.watchStart = created;
            long checked = SyncCore.num(remote.get("lastCheckedAt"));
            if (checked > 0) w.lastChecked = checked;
            long next = SyncCore.num(remote.get("nextCheckAt"));
            if (next > 0) w.nextCheck = next;
        }
        if (w.nextCheck <= 0) {
            w.nextCheck = Watch.nextCheckAt(now, w.watchStart,
                    w.lastChecked, w.appealCreatedAt, false,
                    Watch.isPermanent(w.banType), w.banDate);
            if (w.nextCheck < 0) w.nextCheck = now + 6L * Watch.HOUR;
        }
        return w;
    }

    private static boolean applySyncedHistory(Context app,
                                              List<?> remoteHistory) {
        SharedPreferences p = prefs(app);
        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        try {
            Object parsed = Json.parse(
                    p.getString("syncedHistory", "[]"));
            if (parsed instanceof List) {
                for (Object o : (List<?>) parsed) {
                    Map<String, Object> entry = Json.obj(o);
                    if (entry != null) {
                        byKey.put(syncedHistoryKey(entry), entry);
                    }
                }
            }
        } catch (Exception ignored) {}
        int before = byKey.size();
        for (Object o : remoteHistory) {
            Map<String, Object> remote = Json.obj(o);
            if (remote == null) continue;
            String number = SyncCore.digits(Json.str(remote, "number"));
            if (number.isEmpty()) continue;
            long checkedAt = SyncCore.num(remote.get("checkedAt"));
            String status = SyncCore.toAppStatus(
                    Json.str(remote, "status"));
            Store.Entry entry = new Store.Entry();
            entry.phone = "+" + number;
            String[] detected = Countries.detect(number);
            entry.countryIso = detected == null ? null : detected[0];
            entry.countryName = entry.countryIso == null ? null
                    : Countries.byIso(entry.countryIso)[1];
            entry.status = status;
            entry.needOfficialWa = "blocked".equals(status);
            entry.checkedAt = checkedAt;
            entry.source = "telegram";
            Object serverId = remote.get("id");
            entry.id = serverId == null
                    ? SyncCore.localEntryId(number, checkedAt, status)
                    : "srv:" + serverId;
            Map<String, Object> json = entry.toJson();
            byKey.put(syncedHistoryKey(json), json);
        }
        List<Map<String, Object>> entries =
                new ArrayList<>(byKey.values());
        java.util.Collections.sort(entries,
                new java.util.Comparator<Map<String, Object>>() {
                    @Override public int compare(Map<String, Object> a,
                                                 Map<String, Object> b) {
                        long at = SyncCore.num(a.get("at"));
                        long bt = SyncCore.num(b.get("at"));
                        return at > bt ? -1 : (at < bt ? 1 : 0);
                    }
                });
        int cap = SyncCore.syncedHistoryCap(entries.size());
        if (entries.size() > cap) {
            entries = new ArrayList<>(entries.subList(0, cap));
        }
        List<Object> arr = new ArrayList<>();
        arr.addAll(entries);
        p.edit().putString("syncedHistory", Json.write(arr)).apply();
        return entries.size() != before;
    }

    private static String syncedHistoryKey(Map<String, Object> entry) {
        return SyncCore.historyKey(Json.str(entry, "phone"),
                SyncCore.num(entry.get("at")),
                Json.str(entry, "status"));
    }

    // ---- sync cycle ----

    /**
     * Sync soon, coalescing bursts of local changes. A nudge
     * with nothing pending (unchanged check/settings tap) does
     * not even schedule a cycle.
     */
    static void requestSyncDebounced(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        if (!isConnected(app)) return;
        if (!syncing && !hasPendingChange(app)) return;
        if (debouncedSync != null) MAIN.removeCallbacks(debouncedSync);
        debouncedSync = new Runnable() {
            @Override public void run() { requestSync(app, false); }
        };
        MAIN.postDelayed(debouncedSync, 2500L);
    }

    /** Start a sync cycle unless one is running or backing off. */
    static void requestSync(Context ctx, boolean force) {
        requestSync(ctx, force, force);
    }

    static void requestSync(Context ctx, boolean force,
                            final boolean manual) {
        final Context app = ctx.getApplicationContext();
        if (!isConnected(app)) return;
        if (syncing) {
            // A change that landed during this cycle reruns
            // exactly once after it (checked again then, so a
            // change this cycle already included does not).
            // Unchanged nudges and repeat manual taps during a
            // cycle never chain another cycle.
            if (hasPendingChange(app)) rerunRequested = true;
            return;
        }
        if (!force && !manual && !hasPendingChange(app)) {
            // Nothing changed since the last finished cycle:
            // no repeated sync on open/resume/check. Keep the
            // persisted done state truthful and stay quiet.
            repairPersistedStatus(app);
            return;
        }
        if (!force
                && System.currentTimeMillis()
                        < prefs(app).getLong("nextRetryAt", 0L)) {
            return;
        }
        // Claim the cycle now, on the caller's thread, so the
        // syncing state is visible immediately and a thread that
        // fails to start still ends in a recorded failure.
        final long owner = beginSyncCycle(app);
        if (owner < 0L) {
            if (hasPendingChange(app)) rerunRequested = true;
            return;
        }
        try {
            new Thread(new Runnable() {
                @Override public void run() {
                    runSyncCycle(app, owner, force, false, manual);
                }
            }, "telegram-sync").start();
        } catch (Throwable startFailed) {
            noteFailure(app);
            endSyncCycle(app, owner, "sync_failed");
            if (manual) notifyListener("sync_failed");
        }
    }

    /**
     * On app open/resume: resume a pending login, or sync only
     * when a local change is pending (dirty/fingerprint/first
     * sync). Merely opening or resuming the app unchanged never
     * starts another cycle.
     */
    static void resume(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (isPending(app)) {
            resumeLoginPolling(app);
            return;
        }
        if (!isConnected(app)) return;
        // A persisted "syncing" with no live cycle means the
        // process died mid-cycle: resolve it to done/failed
        // instead of showing syncing forever, then let the
        // pending check below retry only real pending work.
        if (repairPersistedStatus(app)) notifyListener(null);
        if (hasPendingChange(app)) {
            requestSync(app, false);
        }
    }

    private static final class Payload {
        Map<String, Object> event;
        final Set<String> domains = new HashSet<>();
        final List<String> historyIds = new ArrayList<>();
        boolean profile;
    }

    private static String entryId(Store.Entry entry) {
        if (entry.id != null && !entry.id.isEmpty()
                && !entry.id.startsWith("srv:")) {
            return entry.id;
        }
        return SyncCore.localEntryId(entry.phone, entry.checkedAt,
                entry.status);
    }

    private static Set<String> pushedIds(Context app) {
        Set<String> out = new HashSet<>();
        try {
            Object parsed = Json.parse(
                    prefs(app).getString("pushedIds", "[]"));
            if (parsed instanceof List) {
                for (Object o : (List<?>) parsed) {
                    if (o != null) out.add(String.valueOf(o));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static void rememberPushedIds(Context app,
                                          List<String> ids,
                                          Store store) {
        Set<String> pushed = pushedIds(app);
        pushed.addAll(ids);
        // Keep only ids still in the newest local window; older
        // entries are beyond the retained-history cap anyway and
        // the server dedupes any rare re-push.
        List<Store.Entry> local = store.history();
        Set<String> window = new HashSet<>();
        for (int i = 0; i < local.size() && i < 1000; i++) {
            window.add(entryId(local.get(i)));
        }
        pushed.retainAll(window);
        List<Object> arr = new ArrayList<>();
        arr.addAll(pushed);
        prefs(app).edit().putString("pushedIds", Json.write(arr)).apply();
    }

    /**
     * Build the push payloads for dirty domains (or everything on
     * first login / manual sync). Each payload is one relay event
     * under the size cap; settings fields travel separately so
     * each keeps its own last-writer-wins stamp.
     */
    private static List<Payload> buildPushPayloads(
            Context app, Store store, String token,
            boolean pushAll, boolean force) {
        List<Payload> payloads = new ArrayList<>();
        Set<String> dirty = dirtyDomains(app);
        SharedPreferences p = prefs(app);

        // Adding a watch means notify-when-unbanned: turn the
        // shared notify setting on unless the user explicitly
        // turned it off after adding the watch.
        boolean watchesWanted = pushAll || force
                || dirty.contains("watches");
        boolean notifyExplicitOff = false;
        if (watchesWanted && !store.notifications()
                && !store.watches().isEmpty()) {
            long newestWatch = 0L;
            for (Map<String, Object> record : store.watchRecords()) {
                if (!Boolean.TRUE.equals(Json.bool(record, "deleted"))) {
                    newestWatch = Math.max(newestWatch,
                            SyncCore.num(record.get("updatedAt")));
                }
            }
            if (store.settingsStamp("notify") > newestWatch
                    && store.settingsStamp("notify") > 0L) {
                notifyExplicitOff = true;
            } else {
                store.setNotifications(true);
                dirty = dirtyDomains(app);
            }
        }

        boolean historyWanted = pushAll || force
                || dirty.contains("history");
        boolean totalIncluded = false;
        if (historyWanted) {
            Set<String> pushed = pushedIds(app);
            List<Store.Entry> local = store.history();
            List<Map<String, Object>> candidates = new ArrayList<>();
            Map<String, String> idByKey = new HashMap<>();
            int window = Math.min(local.size(), 600);
            // Chronological order so server history ids follow time.
            for (int i = window - 1; i >= 0; i--) {
                Store.Entry entry = local.get(i);
                String id = entryId(entry);
                if (pushed.contains(id)) continue;
                Map<String, Object> record = new LinkedHashMap<>();
                record.put("id", id);
                record.put("number", SyncCore.digits(entry.phone));
                record.put("status",
                        SyncCore.toServerStatus(entry.status));
                record.put("checkedAt", entry.checkedAt);
                candidates.add(record);
                idByKey.put(id, id);
            }
            for (List<Map<String, Object>> batch : SyncCore.batch(
                    candidates, 25, SyncCore.MAX_EVENT_BYTES, 320)) {
                Payload payload = new Payload();
                payload.event = baseEvent("app_sync_push", store, token);
                List<Object> history = new ArrayList<>();
                history.addAll(batch);
                payload.event.put("history", history);
                if (!totalIncluded) {
                    payload.event.put("totalChecks", local.size());
                    totalIncluded = true;
                }
                for (Map<String, Object> record : batch) {
                    payload.historyIds.add(Json.str(record, "id"));
                }
                payload.domains.add("history");
                payloads.add(payload);
            }
        }
        if ((pushAll || force || dirty.contains("history"))
                && !totalIncluded) {
            Payload payload = new Payload();
            payload.event = baseEvent("app_sync_push", store, token);
            payload.event.put("totalChecks", store.historySize());
            payload.domains.add("history");
            payloads.add(payload);
            totalIncluded = true;
        }

        if (pushAll || force || dirty.contains("favorites")) {
            List<Map<String, Object>> records = store.favoriteRecords();
            ensureFavoriteRecords(store, records);
            for (List<Map<String, Object>> batch : SyncCore.batch(
                    records, 100, SyncCore.MAX_EVENT_BYTES, 320)) {
                Payload payload = new Payload();
                payload.event = baseEvent("app_sync_push", store, token);
                List<Object> favorites = new ArrayList<>();
                favorites.addAll(batch);
                payload.event.put("favorites", favorites);
                payload.domains.add("favorites");
                payloads.add(payload);
            }
            if (records.isEmpty() && dirty.contains("favorites")) {
                clearDirty(app, new HashSet<>(
                        java.util.Collections.singletonList("favorites")));
            }
        }

        if (watchesWanted) {
            Map<String, Store.WatchEntry> activeByNumber =
                    new HashMap<>();
            for (Store.WatchEntry w : store.watches()) {
                activeByNumber.put(SyncCore.digits(w.phone), w);
            }
            List<Map<String, Object>> storedRecords =
                    store.watchRecords();
            Set<String> covered = new HashSet<>();
            for (Map<String, Object> record : storedRecords) {
                covered.add(SyncCore.digits(
                        Json.str(record, "number")));
            }
            for (Store.WatchEntry w : store.allWatches()) {
                String number = SyncCore.digits(w.phone);
                if (covered.add(number)) {
                    Map<String, Object> record = new LinkedHashMap<>();
                    record.put("number", number);
                    record.put("updatedAt", w.terminal
                            ? Math.max(w.outcomeAt, w.watchStart)
                            : Math.max(w.watchStart,
                                    store.memberSince()));
                    record.put("deleted", w.terminal);
                    storedRecords.add(record);
                }
            }
            List<Map<String, Object>> records = new ArrayList<>();
            for (Map<String, Object> record : storedRecords) {
                Map<String, Object> enriched =
                        new LinkedHashMap<>(record);
                Store.WatchEntry active = activeByNumber.get(
                        SyncCore.digits(Json.str(record, "number")));
                if (active != null
                        && !Boolean.TRUE.equals(
                                Json.bool(record, "deleted"))) {
                    if (active.banType != null) {
                        enriched.put("banType", active.banType);
                    }
                    if (active.appealStatus != null) {
                        enriched.put("appealStatus",
                                active.appealStatus);
                    }
                    if (active.appealCreatedAt > 0) {
                        enriched.put("appealCreatedAt",
                                active.appealCreatedAt);
                    }
                    if (active.banDate > 0) {
                        enriched.put("banDate", active.banDate);
                    }
                    if (active.canAppeal != null) {
                        enriched.put("canAppeal", active.canAppeal);
                    }
                }
                records.add(enriched);
            }
            for (List<Map<String, Object>> batch : SyncCore.batch(
                    records, 25, SyncCore.MAX_EVENT_BYTES, 420)) {
                Payload payload = new Payload();
                payload.event = baseEvent("app_sync_push", store, token);
                List<Object> watches = new ArrayList<>();
                watches.addAll(batch);
                payload.event.put("watches", watches);
                if (notifyExplicitOff) {
                    // Preserve the explicit off; the server then
                    // skips watch additions rather than flipping
                    // notify back on against the user's choice.
                    Map<String, Object> settings =
                            new LinkedHashMap<>();
                    settings.put("notify", false);
                    settings.put("updatedAt",
                            store.settingsStamp("notify"));
                    payload.event.put("settings", settings);
                }
                payload.domains.add("watches");
                payloads.add(payload);
            }
            if (records.isEmpty() && dirty.contains("watches")) {
                clearDirty(app, new HashSet<>(
                        java.util.Collections.singletonList("watches")));
            }
        }

        for (String field : new String[]{"language", "theme",
                "notify", "saveResults"}) {
            long stamp = store.settingsStamp(field);
            long serverStamp = p.getLong("serverStamp_" + field, 0L);
            boolean wanted = dirty.contains("settings")
                    && (touchedSettings(app).contains(field)
                            || stamp > serverStamp);
            if (!wanted && (pushAll || force)) {
                wanted = stamp > serverStamp && stamp > 0L;
            }
            if (!wanted || stamp <= 0L) continue;
            if (notifyExplicitOff && "notify".equals(field)) {
                continue; // already carried with the watch batches
            }
            Map<String, Object> settings = new LinkedHashMap<>();
            if ("language".equals(field)) {
                settings.put("language", effectiveLanguage(store));
            } else if ("theme".equals(field)) {
                settings.put("theme",
                        SyncCore.themeToServer(store.theme()));
            } else if ("notify".equals(field)) {
                settings.put("notify", store.notifications());
            } else {
                settings.put("saveResults", store.saveResults());
            }
            settings.put("updatedAt", stamp);
            Payload payload = new Payload();
            payload.event = baseEvent("app_sync_push", store, token);
            payload.event.put("settings", settings);
            payload.domains.add("settings:" + field);
            payloads.add(payload);
        }

        boolean profileWanted = dirty.contains("profile")
                || (pushAll && !store.username().isEmpty()
                        && !store.username().equals(
                                value(p.getString("profileName", ""))));
        if (profileWanted) {
            Map<String, Object> profile = new LinkedHashMap<>();
            profile.put("name", store.username());
            profile.put("updatedAt", Math.max(store.profileStamp(),
                    store.memberSince()));
            Payload payload = new Payload();
            payload.event = baseEvent("app_sync_push", store, token);
            payload.event.put("profile", profile);
            payload.domains.add("profile");
            payload.profile = true;
            payloads.add(payload);
        }
        return payloads;
    }

    private static Set<String> touchedSettings(Context app) {
        return stringSet(prefs(app).getString("touchedSettings", ""));
    }

    /** Entry from login completion: claim a cycle, then run it. */
    private static void runSyncCycle(final Context app, boolean force,
                                     boolean pushAll, boolean manual) {
        long owner = beginSyncCycle(app);
        if (owner < 0L) {
            rerunRequested = true;
            rerunPushAll = pushAll;
            return;
        }
        runSyncCycle(app, owner, force, pushAll, manual);
    }

    /**
     * Run one claimed cycle to a terminal outcome. Whatever the
     * inner cycle does — finish, fail, expire, get cancelled or
     * throw — the syncing flag is cleared by its owner, the
     * finished/failed state is recorded and the listener is
     * notified, so the UI never sticks on "syncing".
     */
    private static void runSyncCycle(final Context app, long owner,
                                     boolean force, boolean pushAll,
                                     boolean manual) {
        String outcome;
        try {
            outcome = runSyncCycleInner(app, force, pushAll, manual);
        } catch (Throwable failed) {
            noteFailure(app);
            outcome = "sync_failed";
            if (manual) notifyListener("sync_failed");
        }
        endSyncCycle(app, owner, outcome);
        if (rerunRequested || rerunPushAll) {
            boolean pushAllRerun = rerunPushAll;
            rerunRequested = false;
            rerunPushAll = false;
            if (!isConnected(app)) return;
            if (pushAllRerun) {
                // First sync after login: always runs once.
                runSyncCycle(app, true, true, false);
            } else if (hasPendingChange(app)) {
                // One follow-up for changes that landed during
                // the cycle; automatic, so failure backoff is
                // respected and it cannot chain when unchanged.
                requestSync(app, false, false);
            }
        }
    }

    /**
     * One bounded sync cycle: push dirty data, collect acks, then
     * pull newer account data. Every wait has a deadline and every
     * failure keeps its dirty marks for a backed-off retry.
     * Returns the terminal outcome for endSyncCycle.
     */
    private static String runSyncCycleInner(
            final Context app, boolean force, boolean pushAll,
            boolean manual) {
        if (!isConnected(app)) return "cancelled";
        final long generation = prefs(app).getLong("generation", 0L);
        Store store = Store.get(app);
        String token = secureGet(app, "sessionToken");
        if (!SyncCore.validSessionToken(token)) {
            clearSynced(app, true);
            notifyListener("session_expired");
            return "session_expired";
        }
        List<Payload> payloads =
                buildPushPayloads(app, store, token, pushAll, force);
        final long dirtyVersionAtBuild =
                prefs(app).getLong("dirtyVersion", 0L);
        Map<String, Payload> byEventId = new HashMap<>();
        int sentCount = 0;
        for (Payload payload : payloads) {
            if (sendEvent(payload.event)) {
                byEventId.put(Json.str(payload.event, "eventId"),
                        payload);
                sentCount++;
            }
        }
        // Pull newer account data (history since cursor, photo
        // when missing or stale) in the SAME cycle: the pull event
        // is sent right after the pushes and one poll collects
        // every ack plus the snapshot. The server task runs once
        // a minute, so separate 45s push/pull phases timed out
        // before a tick and discarded late acks.
        SharedPreferences p = prefs(app);
        boolean photoNeeded = force
                || value(p.getString("profilePhoto", "")).isEmpty()
                || System.currentTimeMillis()
                        - p.getLong("lastPhotoAt", 0L)
                        > PHOTO_REFRESH_MS;
        Map<String, Object> pull =
                baseEvent("app_sync_pull", store, token);
        pull.put("historySinceId", p.getLong("historyCursor", 0L));
        pull.put("includePhoto", photoNeeded);
        final String pullEventId = Json.str(pull, "eventId");
        final boolean pullSent = sendEvent(pull);

        PollState poll = new PollState(Math.max(0L,
                System.currentTimeMillis() / 1000L - 60L));
        boolean changed = false;
        boolean anyAck = false;
        boolean pushComplete = payloads.isEmpty();
        boolean pulled = false;
        if (pullSent || !byEventId.isEmpty()) {
            final Set<String> expected =
                    new HashSet<>(byEventId.keySet());
            List<Map<String, Object>> responses = pollUntil(
                    token, poll,
                    System.currentTimeMillis() + SYNC_POLL_MS,
                    new ResponseMatcher() {
                        @Override public boolean done(
                                List<Map<String, Object>> all) {
                            Set<String> answered = new HashSet<>();
                            boolean pullAnswered = !pullSent;
                            for (Map<String, Object> r : all) {
                                String kind = Json.str(r, "kind");
                                String reply = Json.str(r, "inReplyTo");
                                if ("sync_ack".equals(kind)
                                        || "error".equals(kind)) {
                                    answered.add(reply);
                                }
                                if (pullEventId.equals(reply)
                                        && ("sync_snapshot".equals(kind)
                                                || "error".equals(kind))) {
                                    pullAnswered = true;
                                }
                            }
                            return pullAnswered
                                    && answered.containsAll(expected);
                        }
                    },
                    new CancelCheck() {
                        @Override public boolean cancelled() {
                            return generation != prefs(app)
                                    .getLong("generation", 0L)
                                    || !isConnected(app);
                        }
                    });
            if (generation != prefs(app).getLong("generation", 0L)) {
                return "cancelled";
            }
            // Session/rate errors first, whichever event raised them.
            for (Map<String, Object> response : responses) {
                if (!"error".equals(Json.str(response, "kind"))) {
                    continue;
                }
                String reply = Json.str(response, "inReplyTo");
                if (!byEventId.containsKey(reply)
                        && !pullEventId.equals(reply)) {
                    continue;
                }
                String error = Json.str(response, "error");
                if ("invalid_session".equals(error)
                        || "session_expired".equals(error)) {
                    clearSynced(app, true);
                    notifyListener("session_expired");
                    return "session_expired";
                }
                if ("rate_limited".equals(error)) {
                    noteFailure(app);
                    notifyListener("rate_limited");
                    return "rate_limited";
                }
            }
            // Snapshot first, then acks: ack snapshots are built
            // after their push was applied, so they are never older
            // than the pull snapshot in the same batch.
            Map<String, Object> snapshot = findResponse(responses,
                    "sync_snapshot", pullEventId);
            if (snapshot != null
                    && Boolean.TRUE.equals(
                            Json.bool(snapshot, "ok"))) {
                pulled = true;
                if (applySnapshot(app, snapshot, photoNeeded,
                        false)) {
                    changed = true;
                }
            }
            Set<Payload> ackedPayloads = new HashSet<>();
            for (Map<String, Object> response : responses) {
                if (!"sync_ack".equals(Json.str(response, "kind"))
                        || !Boolean.TRUE.equals(
                                Json.bool(response, "ok"))) {
                    continue;
                }
                Payload payload = byEventId.get(
                        Json.str(response, "inReplyTo"));
                if (payload == null
                        || ackedPayloads.contains(payload)) {
                    continue;
                }
                anyAck = true;
                ackedPayloads.add(payload);
                // Snapshot total and pushed-id confirmation land
                // together: a counts reader between them would
                // see the total shrink or double-count.
                synchronized (APPLY_LOCK) {
                    if (applySnapshot(app, response, false,
                            payload.profile)) {
                        changed = true;
                    }
                    if (!payload.historyIds.isEmpty()) {
                        rememberPushedIds(app, payload.historyIds,
                                store);
                    }
                }
            }
            // A domain is clean only when every batch for it
            // was acked; a failed batch keeps its dirty mark.
            Map<String, Integer> sentByDomain = new HashMap<>();
            Map<String, Integer> ackedByDomain = new HashMap<>();
            for (Payload payload : byEventId.values()) {
                for (String domain : payload.domains) {
                    Integer count = sentByDomain.get(domain);
                    sentByDomain.put(domain,
                            count == null ? 1 : count + 1);
                }
            }
            for (Payload payload : ackedPayloads) {
                for (String domain : payload.domains) {
                    Integer count = ackedByDomain.get(domain);
                    ackedByDomain.put(domain,
                            count == null ? 1 : count + 1);
                }
            }
            Set<String> clear = new HashSet<>();
            for (Map.Entry<String, Integer> entry
                    : sentByDomain.entrySet()) {
                String domain = entry.getKey();
                Integer acked = ackedByDomain.get(domain);
                if (acked == null
                        || acked.intValue() < entry.getValue()) {
                    continue;
                }
                if (domain.startsWith("settings:")) {
                    Set<String> touched = touchedSettings(app);
                    touched.remove(domain.substring(9));
                    prefs(app).edit().putString("touchedSettings",
                            joinSet(touched)).apply();
                    if (touched.isEmpty()) clear.add("settings");
                } else {
                    clear.add(domain);
                }
            }
            // Changes made while this cycle was in flight keep
            // their dirty marks for the next cycle.
            if (sentCount == payloads.size()
                    && prefs(app).getLong("dirtyVersion", 0L)
                            == dirtyVersionAtBuild) {
                clearDirty(app, clear);
            }
            pushComplete = sentCount == payloads.size()
                    && ackedPayloads.size() == byEventId.size();
            if (sentCount < payloads.size() && !anyAck && !pulled) {
                noteFailure(app);
                if (manual) notifyListener("sync_failed");
                return "sync_failed";
            }
        }
        if (changed) notifyListener(null);
        // Finished means the whole cycle landed: every push
        // batch acked and the pull snapshot received. A
        // partial ack, an unsent batch or a missing snapshot
        // is a recorded failure with dirty marks kept for
        // retry — never a fresh last-synced time. (The old
        // rule also called an offline no-op cycle finished.)
        if (pulled && pushComplete) {
            return "finished";
        }
        noteFailure(app);
        if (manual) notifyListener("sync_failed");
        return "sync_failed";
    }

    private static void noteFailure(Context app) {
        SharedPreferences p = prefs(app);
        int failures = p.getInt("failures", 0) + 1;
        p.edit()
                .putInt("failures", failures)
                .putLong("nextRetryAt", System.currentTimeMillis()
                        + SyncCore.backoffMs(failures))
                .apply();
    }

    // ---- disconnect ----

    /**
     * Disconnect now: synced profile/history cache/settings/
     * favorites/watches clear immediately (the caller rebuilds the
     * UI in the same tap, no refresh needed), the pre-login local
     * baseline is restored with the user's own connected-period
     * changes kept, and the on-device SQLite history is untouched.
     * Pending changes and the server disconnect are sent best
     * effort in the background with the captured token.
     */
    static void disconnect(Context ctx) {
        final Context app = ctx.getApplicationContext();
        if (!isConnected(app)) {
            if (isPending(app)) cancelLogin(app);
            return;
        }
        Store store = Store.get(app);
        final String token = secureGet(app, "sessionToken");
        final List<Payload> pending = token == null
                ? new ArrayList<Payload>()
                : buildPushPayloads(app, store, token, false, false);
        clearSynced(app, true);
        if (token != null) {
            new Thread(new Runnable() {
                @Override public void run() {
                    for (Payload payload : pending) {
                        sendEvent(payload.event);
                    }
                    sendEvent(baseEvent("app_disconnect",
                            Store.get(app), token));
                }
            }, "telegram-disconnect").start();
        }
        notifyListener("disconnected");
    }

    /**
     * Clear every synced trace and restore the local baseline.
     * Used by disconnect and by an invalid/expired session.
     */
    private static void clearSynced(Context app, boolean restoreBaseline) {
        abandonSyncCycle();
        synchronized (APPLY_LOCK) {
            SharedPreferences p = prefs(app);
            Store store = Store.get(app);
            if (restoreBaseline) {
                Map<String, Object> baseline = null;
                try {
                    baseline = Json.obj(Json.parse(
                            value(p.getString("baseline", ""))));
                } catch (Exception ignored) {}
                if (baseline != null) {
                    Map<String, Object> current =
                            store.syncBaselineValues();
                    overlayTouched(app, baseline, current);
                    store.restoreSyncBaselineValues(baseline);
                }
            }
            long generation = p.getLong("generation", 0L) + 1L;
            p.edit().clear()
                    .putString("state", "disconnected")
                    .putLong("generation", generation)
                    .commit();
            secureClear(app);
            Notify.scheduleNext(app);
        }
        clearWebLoginData();
    }

    /** Clear WebView cookies/storage (main thread) on disconnect. */
    private static void clearWebLoginData() {
        MAIN.post(new Runnable() {
            @Override public void run() {
                try {
                    CookieManager.getInstance()
                            .removeAllCookies(null);
                    CookieManager.getInstance().flush();
                } catch (Exception ignored) {}
                try {
                    WebStorage.getInstance().deleteAllData();
                } catch (Exception ignored) {}
            }
        });
    }

    /** Keep the user's own connected-period changes over baseline. */
    private static void overlayTouched(Context app,
                                       Map<String, Object> baseline,
                                       Map<String, Object> current) {
        SharedPreferences p = prefs(app);
        if (p.getBoolean("touchedProfile", false)) {
            baseline.put("username", current.get("username"));
            baseline.put("profileStamp", current.get("profileStamp"));
        }
        for (String field : touchedSettings(app)) {
            if ("language".equals(field)) {
                baseline.put("language", current.get("language"));
            } else if ("theme".equals(field)) {
                baseline.put("theme", current.get("theme"));
            } else if ("notify".equals(field)) {
                baseline.put("notifications",
                        current.get("notifications"));
            } else if ("saveResults".equals(field)) {
                baseline.put("saveResults", current.get("saveResults"));
            }
            baseline.put("stamp_" + field,
                    current.get("stamp_" + field));
        }
        Set<String> touchedFav =
                stringSet(p.getString("touchedFav", ""));
        if (!touchedFav.isEmpty()) {
            Set<String> favorites = new LinkedHashSet<>();
            Object baselineFavs = baseline.get("favorites");
            if (baselineFavs instanceof List) {
                for (Object o : (List<?>) baselineFavs) {
                    favorites.add(SyncCore.digits(String.valueOf(o)));
                }
            }
            Set<String> currentFavs = new HashSet<>();
            Object currentFavList = current.get("favorites");
            if (currentFavList instanceof List) {
                for (Object o : (List<?>) currentFavList) {
                    currentFavs.add(SyncCore.digits(String.valueOf(o)));
                }
            }
            for (String number : touchedFav) {
                if (currentFavs.contains(number)) {
                    favorites.add(number);
                } else {
                    favorites.remove(number);
                }
            }
            List<Object> favList = new ArrayList<>();
            favList.addAll(favorites);
            baseline.put("favorites", favList);
            baseline.put("favoriteRecords", overlayRecords(
                    Store.recordList(baseline.get("favoriteRecords")),
                    Store.recordList(current.get("favoriteRecords")),
                    touchedFav));
        }
        Set<String> touchedWatch =
                stringSet(p.getString("touchedWatch", ""));
        if (!touchedWatch.isEmpty()) {
            List<Object> watches = new ArrayList<>();
            Object baselineWatches = baseline.get("watches");
            if (baselineWatches instanceof List) {
                for (Object o : (List<?>) baselineWatches) {
                    Map<String, Object> w = Json.obj(o);
                    if (w != null && !touchedWatch.contains(
                            SyncCore.digits(Json.str(w, "phone")))) {
                        watches.add(w);
                    }
                }
            }
            Object currentWatches = current.get("watches");
            if (currentWatches instanceof List) {
                for (Object o : (List<?>) currentWatches) {
                    Map<String, Object> w = Json.obj(o);
                    if (w != null && touchedWatch.contains(
                            SyncCore.digits(Json.str(w, "phone")))) {
                        watches.add(w);
                    }
                }
            }
            baseline.put("watches", watches);
            baseline.put("watchRecords", overlayRecords(
                    Store.recordList(baseline.get("watchRecords")),
                    Store.recordList(current.get("watchRecords")),
                    touchedWatch));
        }
    }

    private static List<Object> overlayRecords(
            List<Map<String, Object>> baseline,
            List<Map<String, Object>> current,
            Set<String> touched) {
        Map<String, Map<String, Object>> byNumber =
                new LinkedHashMap<>();
        for (Map<String, Object> record : baseline) {
            byNumber.put(SyncCore.digits(Json.str(record, "number")),
                    record);
        }
        for (Map<String, Object> record : current) {
            String number = SyncCore.digits(Json.str(record, "number"));
            if (touched.contains(number)) byNumber.put(number, record);
        }
        List<Object> out = new ArrayList<>();
        out.addAll(byNumber.values());
        return out;
    }
}
