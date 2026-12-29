package com.venombanchecker.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * On-device storage: profile, settings and every check result.
 * History lives in an app-private SQLite database (HistoryDb),
 * migrated once from the old SharedPreferences JSON list.
 * History is append-only by owner rule — there is deliberately no
 * delete/clear API here.
 */
final class Store {
    private static final String PREFS = "venom_app";
    /** One lock for every Store instance (UI and receivers). */
    static final Object LOCK = new Object();
    private static Store shared;
    private final SharedPreferences p;
    private final Context appCtx;
    private static boolean saveError;
    /** True once after a save failed / corrupt data was protected. */
    boolean consumeSaveError() {
        boolean e = saveError;
        saveError = false;
        return e;
    }

    static void noteSaveError() { saveError = true; }

    static Store get(Context ctx) {
        synchronized (LOCK) {
            if (shared == null) shared = new Store(ctx);
            return shared;
        }
    }

    Store(Context ctx) {
        appCtx = ctx.getApplicationContext();
        p = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        clearLegacySyncData();
        if (!p.contains("memberSince")) {
            p.edit().putLong("memberSince", System.currentTimeMillis()).apply();
        }
        ensureSyncMetadata();
    }

    /** One-time local cleanup for the removed Telegram connection.
     *  History, favorites, watches, profile and settings stay. */
    private void clearLegacySyncData() {
        if (p.getBoolean("syncRemovedV540", false)) return;
        SharedPreferences.Editor ed = p.edit();
        for (String key : new String[]{
                "pendingSync", "syncPendingIds", "syncPendingIds_backup",
                "syncPendingIds_corrupt", "favoriteMeta", "favoriteMeta_backup",
                "favoriteMeta_corrupt", "favoriteRemovals",
                "favoriteRemovals_backup", "favoriteRemovals_corrupt",
                "watchRemovals", "watchRemovals_backup",
                "watchRemovals_corrupt", "settingsRemovals",
                "settingsRemovals_backup", "settingsRemovals_corrupt",
                "profileRemovalAt", "settingsHash", "settingsUpdatedAt",
                "tgName", "tgUsername", "tgId", "tgLanguage", "syncCursor",
                "syncAccountId", "syncPushWatermark", "syncFailures",
                "lastSyncAttemptAt", "lastSyncFailedAt", "lastSyncedAt",
                "syncHistoryTotal", "syncHistoryCap", "syncHistoryTruncated",
                "syncWatchesTotal", "syncWatchesCap", "syncWatchesTruncated",
                "syncFavoritesTotal"}) ed.remove(key);
        ed.putBoolean("syncRemovedV540", true).commit();
        appCtx.getSharedPreferences("venom_link_wait", Context.MODE_PRIVATE)
                .edit().clear().commit();
        appCtx.getSharedPreferences("venom_secure", Context.MODE_PRIVATE)
                .edit().clear().commit();
        try {
            java.security.KeyStore ks =
                    java.security.KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias("venom_session_key")) {
                ks.deleteEntry("venom_session_key");
            }
        } catch (Exception ignored) {}
    }

    // ---- profile ----
    String username() { return Inputs.displayName(p.getString("username", "")); }
    void setUsername(String v) {
        String cleaned = Inputs.cleanName(v);
        if (cleaned.equals(username())) return;
        p.edit().putString("username", cleaned)
                .putLong("tgProfileStamp", System.currentTimeMillis())
                .commit();
        TelegramSync.markLocalChange(appCtx, "profile", null);
    }
    long profileStamp() { return p.getLong("tgProfileStamp", 0L); }
    /** Apply a synced display name without marking a local change. */
    void applyRemoteUsername(String v, long stamp) {
        p.edit().putString("username", Inputs.cleanName(v))
                .putLong("tgProfileStamp", Math.max(stamp, profileStamp()))
                .commit();
    }
    long memberSince() { return p.getLong("memberSince", System.currentTimeMillis()); }

    // ---- settings ----
    /** Dark/Light/Auto only. A saved legacy fancy theme
     *  (Gold/Emerald/Royal/Rose) migrates to Dark on first read. */
    int theme() {
        int saved = p.getInt("theme", Ui.THEME_DARK);
        int normalized = Ui.normalizeThemeSetting(saved);
        if (normalized != saved) {
            p.edit().putInt("theme", normalized).apply();
        }
        return normalized;
    }
    void setTheme(int v) {
        int normalized = Ui.normalizeThemeSetting(v);
        if (normalized == theme()) return;
        p.edit().putInt("theme", normalized)
                .putLong("tgStamp_theme", System.currentTimeMillis())
                .apply();
        TelegramSync.markLocalChange(appCtx, "settings", "theme");
    }
    void applyRemoteTheme(int v, long stamp) {
        p.edit().putInt("theme", Ui.normalizeThemeSetting(v))
                .putLong("tgStamp_theme",
                        Math.max(stamp, settingsStamp("theme")))
                .apply();
    }
    boolean animations() { return p.getBoolean("animations", true); }
    void setAnimations(boolean v) { p.edit().putBoolean("animations", v).apply(); }
    boolean haptics() { return p.getBoolean("haptics", true); }
    void setHaptics(boolean v) { p.edit().putBoolean("haptics", v).apply(); }
    // ---- country: saved default vs current checker country ----
    // The saved default is the launch country and changes ONLY on
    // an explicit manual pick (setPickedCountryIso) or the default
    // country setting (setDefaultCountryIso). Checking a foreign
    // number, or pasting a complete foreign number that switches
    // the current checker country (setCurrentCountryIso), never
    // rewrites the default. Unknown codes are refused so a bad
    // value can never replace a good default.
    String defaultCountryIso() {
        String iso = defaultCountryIsoOrNull();
        return iso == null ? "NG" : iso;
    }
    String defaultCountryIsoOrNull() {
        return Countries.normalizeIso(
                p.getString("defaultCountry", null));
    }
    String lastCountryIsoOrNull() {
        return Countries.normalizeIso(p.getString("lastCountry", null));
    }
    /** Explicit default-country setting: the new launch country. */
    void setDefaultCountryIso(String iso) {
        String code = Countries.normalizeIso(iso);
        if (code == null) return;
        p.edit().putString("defaultCountry", code)
                .putString("lastCountry", code).apply();
    }
    String lastCountryIso() {
        String iso = lastCountryIsoOrNull();
        return iso == null ? defaultCountryIso() : iso;
    }
    /**
     * Current checker country only (a pasted complete number
     * switched to it for this check). Stored apart from the
     * default and the legacy last pick, so it can never become
     * the launch country by itself.
     */
    void setCurrentCountryIso(String iso) {
        String code = Countries.normalizeIso(iso);
        if (code == null) return;
        p.edit().putString("currentCountry", code).apply();
    }
    String currentCountryIsoOrNull() {
        return Countries.normalizeIso(
                p.getString("currentCountry", null));
    }
    /** Legacy name for the current-country switch; never the default. */
    void setLastCountryIso(String iso) { setCurrentCountryIso(iso); }
    /**
     * A country the user picked himself in the picker: an explicit
     * choice, so it becomes both the current country and the
     * saved default until he picks or sets another.
     */
    void setPickedCountryIso(String iso) {
        String code = Countries.normalizeIso(iso);
        if (code == null) return;
        p.edit().putString("lastCountry", code)
                .putString("currentCountry", code)
                .putString("defaultCountry", code).apply();
    }
    boolean notifications() { return p.getBoolean("notifications", true); }
    void setNotifications(boolean v) {
        if (v == notifications()) return;
        p.edit().putBoolean("notifications", v)
                .putLong("tgStamp_notify", System.currentTimeMillis())
                .apply();
        TelegramSync.markLocalChange(appCtx, "settings", "notify");
    }
    void applyRemoteNotifications(boolean v, long stamp) {
        p.edit().putBoolean("notifications", v)
                .putLong("tgStamp_notify",
                        Math.max(stamp, settingsStamp("notify")))
                .apply();
    }
    /** Whether check results are saved to history (shared setting). */
    boolean saveResults() { return p.getBoolean("saveResults", true); }
    void setSaveResults(boolean v) {
        if (v == saveResults()) return;
        p.edit().putBoolean("saveResults", v)
                .putLong("tgStamp_saveResults", System.currentTimeMillis())
                .apply();
        TelegramSync.markLocalChange(appCtx, "settings", "saveResults");
    }
    void applyRemoteSaveResults(boolean v, long stamp) {
        p.edit().putBoolean("saveResults", v)
                .putLong("tgStamp_saveResults",
                        Math.max(stamp, settingsStamp("saveResults")))
                .apply();
    }
    /** Last local change stamp for a synced settings field. */
    long settingsStamp(String field) {
        return p.getLong("tgStamp_" + field, 0L);
    }
    boolean notifVibration() { return p.getBoolean("notifVibration", true); }
    void setNotifVibration(boolean v) { p.edit().putBoolean("notifVibration", v).apply(); }
    String language() { return p.getString("language", ""); }
    void setLanguage(String v) {
        String value = v == null ? "" : v;
        if (value.equals(language())) return;
        p.edit().putString("language", value)
                .putLong("tgStamp_language", System.currentTimeMillis())
                .apply();
        TelegramSync.markLocalChange(appCtx, "settings", "language");
    }
    void applyRemoteLanguage(String v, long stamp) {
        p.edit().putString("language", v == null ? "" : v)
                .putLong("tgStamp_language",
                        Math.max(stamp, settingsStamp("language")))
                .apply();
    }
    boolean sound() { return p.getBoolean("sound", true); }
    void setSound(boolean v) { p.edit().putBoolean("sound", v).apply(); }
    String installId() {
        String id = p.getString("installId", "");
        if (id.isEmpty()) { id = java.util.UUID.randomUUID().toString();
            p.edit().putString("installId", id).putLong("installDate", System.currentTimeMillis()).apply(); }
        return id;
    }
    long installDate() { installId(); return p.getLong("installDate", memberSince()); }
    boolean installReported() { return p.getBoolean("installReported", false); }
    void noteAppOpened() {
        long now = System.currentTimeMillis();
        p.edit().putLong("previousOpenedAt", p.getLong("lastOpenedAt", 0))
                .putLong("lastOpenedAt", now)
                .putInt("openCount", p.getInt("openCount", 0) + 1)
                .apply();
    }
    int openCount() { return p.getInt("openCount", 0); }
    long lastOpenedAt() { return p.getLong("lastOpenedAt", 0); }
    long previousOpenedAt() { return p.getLong("previousOpenedAt", 0); }
    int crashCount() { return p.getInt("crashCount", 0); }
    long lastCrashAt() { return p.getLong("lastCrashAt", 0); }
    String lastCrashType() { return p.getString("lastCrashType", ""); }
    void setInstallReported() { p.edit().putBoolean("installReported", true).apply(); }
    java.util.List<String> checkQueue() {
        java.util.List<String> out = new ArrayList<>();
        try { Object v = Json.parse(p.getString("checkQueue", "[]"));
            if (v instanceof List) for (Object o : (List<?>) v) if (o instanceof String) out.add((String) o);
        } catch (Exception ignored) {}
        return OfflineCache.legacyQueue(out);
    }
    void setCheckQueue(java.util.List<String> q) {
        java.util.List<Object> a = new ArrayList<>(); a.addAll(q);
        p.edit().putString("checkQueue", Json.write(a)).apply();
    }
    /** Drop any stats cached by older builds (online-only now:
     *  live stats are fetched fresh, never shown from cache). */
    void clearStatsCache() {
        p.edit().remove("statsCache").remove("statsCacheAt").apply();
    }

    /** Recently used languages, newest first (language picker). */
    java.util.List<String> recentLanguages() {
        java.util.List<String> out = new ArrayList<>();
        try {
            Object v = Json.parse(p.getString("recentLanguages", "[]"));
            if (v instanceof List) {
                for (Object o : (List<?>) v) {
                    if (o instanceof String) out.add((String) o);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }
    void rememberLanguage(String code) {
        if (code == null || code.isEmpty()) return;
        java.util.List<String> out = new ArrayList<>();
        out.add(code);
        for (String c : recentLanguages()) {
            if (!c.equals(code) && out.size() < 4) out.add(c);
        }
        p.edit().putString("recentLanguages",
                Json.write(new ArrayList<Object>(out))).apply();
    }

    // ---- in-app updater ----
    long updateLastCheck() { return p.getLong("updateLastCheck", 0L); }
    void setUpdateLastCheck(long v) { p.edit().putLong("updateLastCheck", v).apply(); }
    long updateLastReminded() { return p.getLong("updateLastReminded", 0L); }
    void setUpdateLastReminded(long v) { p.edit().putLong("updateLastReminded", v).apply(); }
    int updateDismissedVersion() { return p.getInt("updateDismissedVersion", 0); }
    void setUpdateDismissedVersion(int v) {
        p.edit().putInt("updateDismissedVersion", v).apply();
    }
    /** Latest known available update (0 = none known); drives the badge. */
    int pendingUpdateVersion() { return p.getInt("pendingUpdateVersion", 0); }
    String pendingUpdateName() { return p.getString("pendingUpdateName", ""); }
    void setPendingUpdate(int versionCode, String versionName) {
        p.edit().putInt("pendingUpdateVersion", versionCode)
                .putString("pendingUpdateName", versionName == null ? "" : versionName)
                .apply();
    }
    void clearPendingUpdate() { setPendingUpdate(0, ""); }
    /** Verified update already downloaded and ready to install. */
    int readyUpdateVersion() { return p.getInt("readyUpdateVersion", 0); }
    String readyUpdateName() { return p.getString("readyUpdateName", ""); }
    void setReadyUpdate(int versionCode, String versionName) {
        p.edit().putInt("readyUpdateVersion", versionCode)
                .putString("readyUpdateName", versionName == null ? "" : versionName)
                .apply();
    }
    void clearReadyUpdate() { setReadyUpdate(0, ""); }

    // ---- What's New (v3.4) ----
    int lastSeenVersionCode() { return p.getInt("lastSeenVersionCode", 0); }
    void setLastSeenVersionCode(int v) {
        p.edit().putInt("lastSeenVersionCode", v).apply();
    }
    /** Highlights stored from the manifest before installing. */
    int whatsNewVersion() { return p.getInt("whatsNewVersion", 0); }
    java.util.List<String> whatsNewItems() {
        java.util.List<String> out = new ArrayList<>();
        try {
            Object parsed = Json.parse(p.getString("whatsNewItems", "[]"));
            if (parsed instanceof List) {
                for (Object o : (List<?>) parsed) {
                    if (o instanceof String) out.add((String) o);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }
    void setWhatsNew(int versionCode, java.util.List<String> items) {
        java.util.List<Object> arr = new ArrayList<>();
        if (items != null) arr.addAll(items);
        p.edit().putInt("whatsNewVersion", versionCode)
                .putString("whatsNewItems", Json.write(arr)).apply();
    }

    // ---- Telegram sync metadata (records, stamps) ----
    // Favorite/watch records carry added/updated stamps and
    // tombstones so removals sync instead of resurrecting. The
    // visible favorites set / watch list stay the local truth;
    // records are their sync shadow.

    /**
     * One-time metadata for data saved before sync existed.
     * Non-default settings and an existing profile name get the
     * member-since stamp: an explicit old choice, but older than
     * any recent change made in the bot or Mini App.
     */
    private void ensureSyncMetadata() {
        synchronized (LOCK) {
            if (!p.getBoolean("tgSyncMetaV1", false)) {
                long since = memberSince();
                SharedPreferences.Editor ed = p.edit();
                if (!username().isEmpty() && profileStamp() == 0L) {
                    ed.putLong("tgProfileStamp", since);
                }
                if (!language().isEmpty()
                        && settingsStamp("language") == 0L) {
                    ed.putLong("tgStamp_language", since);
                }
                if (theme() != Ui.THEME_DARK
                        && settingsStamp("theme") == 0L) {
                    ed.putLong("tgStamp_theme", since);
                }
                if (!notifications() && settingsStamp("notify") == 0L) {
                    ed.putLong("tgStamp_notify", since);
                }
                ed.putBoolean("tgSyncMetaV1", true).commit();
            }
            // Seed records for existing favorites/watches once.
            if (!p.contains("tgFavRecords")) {
                List<Map<String, Object>> records = new ArrayList<>();
                for (String number : favorites()) {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("number", number);
                    r.put("addedAt", memberSince());
                    r.put("updatedAt", memberSince());
                    r.put("deleted", false);
                    records.add(r);
                }
                persistRecords("tgFavRecords", records);
            }
            if (!p.contains("tgWatchRecords")) {
                List<Map<String, Object>> records = new ArrayList<>();
                for (WatchEntry w : allWatches()) {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("number", SyncCore.digits(w.phone));
                    r.put("updatedAt", w.terminal
                            ? Math.max(w.outcomeAt, w.watchStart)
                            : Math.max(w.watchStart, memberSince()));
                    r.put("deleted", w.terminal);
                    records.add(r);
                }
                persistRecords("tgWatchRecords", records);
            }
        }
    }

    private List<Map<String, Object>> readRecords(String key) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            Object parsed = Json.parse(p.getString(key, "[]"));
            if (parsed instanceof List) {
                for (Object o : (List<?>) parsed) {
                    Map<String, Object> m = Json.obj(o);
                    if (m != null
                            && !SyncCore.digits(Json.str(m, "number"))
                                    .isEmpty()) {
                        out.add(new LinkedHashMap<>(m));
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void persistRecords(String key,
                                List<Map<String, Object>> records) {
        // Bound tombstone growth: active first, newest tombstones.
        List<Map<String, Object>> active = new ArrayList<>();
        List<Map<String, Object>> deleted = new ArrayList<>();
        for (Map<String, Object> r : records) {
            if (Boolean.TRUE.equals(Json.bool(r, "deleted"))) {
                deleted.add(r);
            } else {
                active.add(r);
            }
        }
        java.util.Collections.sort(deleted,
                new java.util.Comparator<Map<String, Object>>() {
                    @Override public int compare(Map<String, Object> a,
                                                 Map<String, Object> b) {
                        long at = SyncCore.num(a.get("updatedAt"));
                        long bt = SyncCore.num(b.get("updatedAt"));
                        return at > bt ? -1 : (at < bt ? 1 : 0);
                    }
                });
        List<Object> arr = new ArrayList<>();
        arr.addAll(active);
        for (int i = 0; i < deleted.size() && i < 200; i++) {
            arr.add(deleted.get(i));
        }
        p.edit().putString(key, Json.write(arr)).commit();
    }

    List<Map<String, Object>> favoriteRecords() {
        synchronized (LOCK) { return readRecords("tgFavRecords"); }
    }

    List<Map<String, Object>> watchRecords() {
        synchronized (LOCK) { return readRecords("tgWatchRecords"); }
    }

    private void upsertRecord(String key, Map<String, Object> record) {
        List<Map<String, Object>> records = readRecords(key);
        String number = SyncCore.digits(Json.str(record, "number"));
        records.removeIf(r -> number.equals(
                SyncCore.digits(Json.str(r, "number"))));
        records.add(record);
        persistRecords(key, records);
    }

    /** Replace favorites + records from a sync merge / restore. */
    void replaceFavoritesFromSync(java.util.Set<String> set,
                                  List<Map<String, Object>> records) {
        synchronized (LOCK) {
            persistJson("favorites",
                    Json.write(new ArrayList<Object>(set)));
            persistRecords("tgFavRecords", records);
        }
    }

    /** Replace watches + records from a sync merge / restore. */
    void replaceWatchesFromSync(List<WatchEntry> list,
                                List<Map<String, Object>> records) {
        synchronized (LOCK) {
            persistWatches(list);
            persistRecords("tgWatchRecords", records);
        }
    }

    /** Raw settings/profile snapshot for disconnect restore. */
    Map<String, Object> syncBaselineValues() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("username", username());
        m.put("profileStamp", profileStamp());
        m.put("theme", theme());
        m.put("language", language());
        m.put("notifications", notifications());
        m.put("saveResults", saveResults());
        for (String field : new String[]{"language", "theme",
                "notify", "saveResults"}) {
            m.put("stamp_" + field, settingsStamp(field));
        }
        List<Object> favs = new ArrayList<>();
        favs.addAll(favorites());
        m.put("favorites", favs);
        List<Object> favRecords = new ArrayList<>();
        favRecords.addAll(favoriteRecords());
        m.put("favoriteRecords", favRecords);
        List<Object> watchList = new ArrayList<>();
        for (WatchEntry w : allWatches()) watchList.add(w.toJson());
        m.put("watches", watchList);
        List<Object> watchRecords = new ArrayList<>();
        watchRecords.addAll(watchRecords());
        m.put("watchRecords", watchRecords);
        return m;
    }

    /** Restore baseline values (disconnect), bypassing change marks. */
    void restoreSyncBaselineValues(Map<String, Object> m) {
        if (m == null) return;
        synchronized (LOCK) {
            SharedPreferences.Editor ed = p.edit();
            ed.putString("username",
                    Inputs.cleanName(Json.str(m, "username")));
            ed.putLong("tgProfileStamp",
                    SyncCore.num(m.get("profileStamp")));
            Object themeValue = m.get("theme");
            ed.putInt("theme", Ui.normalizeThemeSetting(
                    themeValue instanceof Number
                            ? ((Number) themeValue).intValue()
                            : Ui.THEME_DARK));
            String language = Json.str(m, "language");
            ed.putString("language", language == null ? "" : language);
            Boolean notify = Json.bool(m, "notifications");
            ed.putBoolean("notifications", notify == null || notify);
            Boolean save = Json.bool(m, "saveResults");
            ed.putBoolean("saveResults", save == null || save);
            for (String field : new String[]{"language", "theme",
                    "notify", "saveResults"}) {
                ed.putLong("tgStamp_" + field,
                        SyncCore.num(m.get("stamp_" + field)));
            }
            ed.commit();
            java.util.Set<String> favs = new java.util.LinkedHashSet<>();
            Object favList = m.get("favorites");
            if (favList instanceof List) {
                for (Object o : (List<?>) favList) {
                    String d = SyncCore.digits(String.valueOf(o));
                    if (!d.isEmpty()) favs.add(d);
                }
            }
            replaceFavoritesFromSync(favs,
                    recordList(m.get("favoriteRecords")));
            List<WatchEntry> watches = new ArrayList<>();
            Object watchList = m.get("watches");
            if (watchList instanceof List) {
                for (Object o : (List<?>) watchList) {
                    WatchEntry w = WatchEntry.fromJson(Json.obj(o));
                    if (w != null) watches.add(w);
                }
            }
            replaceWatchesFromSync(watches,
                    recordList(m.get("watchRecords")));
        }
    }

    static List<Map<String, Object>> recordList(Object value) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (value instanceof List) {
            for (Object o : (List<?>) value) {
                Map<String, Object> m = Json.obj(o);
                if (m != null) out.add(new LinkedHashMap<>(m));
            }
        }
        return out;
    }


    // ---- history ----
    static final class Entry {
        String phone;
        String countryIso;
        String countryName;
        String status; // active | banned | blocked
        boolean needOfficialWa;
        long checkedAt;
        /** Where the check came from: app | miniapp | bot | website... */
        String source = "app";
        String id;
        Map<String, Object> banInfo = new LinkedHashMap<>();

        Entry copy() {
            Entry e = new Entry();
            e.phone = phone; e.countryIso = countryIso;
            e.countryName = countryName; e.status = status;
            e.needOfficialWa = needOfficialWa; e.checkedAt = checkedAt;
            e.source = source; e.id = id;
            e.banInfo = banInfo == null ? new LinkedHashMap<String, Object>()
                    : new LinkedHashMap<>(banInfo);
            return e;
        }

        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("phone", phone);
            m.put("iso", countryIso);
            m.put("country", countryName);
            m.put("status", status);
            m.put("official", needOfficialWa);
            m.put("at", checkedAt);
            m.put("source", source == null ? "app" : source);
            if (id != null) m.put("id", id);
            m.put("banInfo", Checker.sanitizeBanInfo(banInfo));
            return m;
        }

        static Entry fromJson(Map<String, Object> m) {
            if (m == null) return null;
            Entry e = new Entry();
            e.phone = Json.str(m, "phone");
            e.countryIso = Json.str(m, "iso");
            e.countryName = Json.str(m, "country");
            e.status = Json.str(m, "status");
            Boolean off = Json.bool(m, "official");
            e.needOfficialWa = off != null && off;
            Object at = m.get("at");
            e.checkedAt = at instanceof Number ? ((Number) at).longValue() : 0L;
            String src = Json.str(m, "source");
            e.source = cleanSource(src);
            e.id = Json.str(m, "id");
            e.banInfo = Checker.sanitizeBanInfo(Json.obj(m.get("banInfo")));
            if (!"active".equals(e.status) && !"banned".equals(e.status)
                    && !"blocked".equals(e.status)) e.status = "unknown";
            if (e.phone == null || e.status == null) return null;
            return e;
        }
    }

    static String cleanSource(String src) {
        if (src == null) return "app";
        String v = src.trim().toLowerCase(java.util.Locale.ROOT);
        for (String ok : new String[]{"app", "telegram", "miniapp",
                "private", "group", "inline", "guest", "other_bot",
                "website", "both"}) {
            if (ok.equals(v)) return v;
        }
        return "app";
    }

    /** Parse a stored JSON list; null when corrupt (never silent-empty). */
    private List<Object> parseStoredList(String key) {
        String raw = p.getString(key, "[]");
        try {
            Object parsed = Json.parse(raw == null ? "[]" : raw);
            if (parsed instanceof List) {
                @SuppressWarnings("unchecked")
                List<Object> l = (List<Object>) parsed;
                return l;
            }
            throw new IllegalArgumentException("not a list");
        } catch (Exception corrupt) {
            // Preserve the corrupt bytes, then recover last-good backup.
            if (raw != null && raw.length() > 2
                    && !raw.equals(p.getString(key + "_corrupt", null))) {
                p.edit().putString(key + "_corrupt", raw).commit();
            }
            String backup = p.getString(key + "_backup", null);
            if (backup != null) {
                try {
                    Object parsed = Json.parse(backup);
                    if (parsed instanceof List) {
                        p.edit().putString(key, backup).commit();
                        @SuppressWarnings("unchecked")
                        List<Object> l = (List<Object>) parsed;
                        return l;
                    }
                } catch (Exception ignored) {}
            }
            return null; // corrupt, no backup: caller must not overwrite
        }
    }

    private boolean lowStorage() {
        try {
            android.os.StatFs fs = new android.os.StatFs(
                    appCtx.getFilesDir().getAbsolutePath());
            return fs.getAvailableBytes() < 2L * 1024 * 1024;
        } catch (Exception e) { return false; }
    }

    private static boolean isProtectedListKey(String key) {
        return "history".equals(key) || "favorites".equals(key)
                || "watches".equals(key)
                || "checkQueue".equals(key)
                || "recentLanguages".equals(key);
    }

    /**
     * Durable write with last-good backup (skipped when storage is
     * low). Corrupt stored data is NEVER overwritten: when the
     * existing value cannot be parsed (and no backup recovered
     * it), the write is refused and a save error is surfaced.
     */
    private boolean persistJson(String key, String raw) {
        if (isProtectedListKey(key)
                && !Json.isValidStoredList(p.getString(key, "[]"))) {
            saveError = true;
            return false;
        }
        SharedPreferences.Editor ed = p.edit().putString(key, raw);
        if (!lowStorage() && raw.length() < 3_000_000) {
            ed.putString(key + "_backup", raw);
        }
        boolean ok = ed.commit();
        if (!ok) saveError = true;
        return ok;
    }

    // ---- SQLite history (migrated from SharedPreferences JSON) ----
    private static final int HISTORY_DB = 0;
    private static final int HISTORY_LEGACY = 1;
    private static final int HISTORY_BLOCKED = 2;
    private HistoryDb historyDb;
    private boolean historyDbReady;

    /**
     * Decide where history lives, migrating on first use. Caller
     * must hold LOCK. Returns HISTORY_DB when SQLite is
     * authoritative, HISTORY_LEGACY when the database cannot be
     * opened but the legacy JSON is still intact (checks keep
     * saving the old way rather than being lost), and
     * HISTORY_BLOCKED when the legacy JSON is corrupt with no
     * usable backup — that data is never overwritten, matching
     * the old corrupt-history protection.
     */
    private int historyModeLocked() {
        if (historyDbReady) return HISTORY_DB;
        try {
            if (historyDb == null) historyDb = new HistoryDb(appCtx);
            if (historyDb.isMigrated()) {
                // A crash between the migration commit and the
                // legacy cleanup lands here: finish the cleanup
                // only when the database still holds at least the
                // migrated rows.
                if (p.contains("history") || p.contains("history_backup")) {
                    if (historyDb.size() >= historyDb.migratedCount()) {
                        clearLegacyHistoryPrefs();
                    } else {
                        saveError = true;
                    }
                } else if (!p.getBoolean("historySqliteMigrated", false)) {
                    clearLegacyHistoryPrefs();
                }
                historyDbReady = true;
                return HISTORY_DB;
            }
            List<Object> parsed = parseStoredList("history");
            if (parsed == null) {
                saveError = true;
                return HISTORY_BLOCKED;
            }
            List<Entry> legacy = new ArrayList<>();
            for (Object o : parsed) {
                Entry e = Entry.fromJson(Json.obj(o));
                if (e != null) legacy.add(e);
            }
            // Mark the attempt before committing to SQLite: if
            // the database then becomes unavailable, legacy writes
            // stay blocked instead of splitting history across
            // two stores.
            p.edit().putBoolean("historySqliteMigrating", true).commit();
            try {
                historyDb.migrate(legacy);
            } catch (Exception migrateFailed) {
                boolean committed;
                try { committed = historyDb.isMigrated(); }
                catch (Exception unknown) { committed = true; }
                if (!committed) {
                    // Nothing landed in SQLite; the legacy list is
                    // still authoritative and keeps saving checks.
                    p.edit().remove("historySqliteMigrating").commit();
                    return HISTORY_LEGACY;
                }
                saveError = true;
                return HISTORY_BLOCKED;
            }
            clearLegacyHistoryPrefs();
            historyDbReady = true;
            return HISTORY_DB;
        } catch (Exception dbUnavailable) {
            if (p.getBoolean("historySqliteMigrated", false)
                    || p.getBoolean("historySqliteMigrating", false)) {
                // SQLite already holds (or may hold) the history;
                // never fall back to writing the stale JSON copy.
                saveError = true;
                return HISTORY_BLOCKED;
            }
            return HISTORY_LEGACY;
        }
    }

    /** Remove the migrated JSON copy. A preserved corrupt copy
     *  (history_corrupt) is deliberately kept. */
    private void clearLegacyHistoryPrefs() {
        p.edit().remove("history").remove("history_backup")
                .remove("historySqliteMigrating")
                .putBoolean("historySqliteMigrated", true).commit();
    }

    private List<Entry> legacyHistoryLocked() {
        List<Object> parsed = parseStoredList("history");
        List<Entry> list = new ArrayList<>();
        if (parsed != null) {
            for (Object o : parsed) {
                Entry e = Entry.fromJson(Json.obj(o));
                if (e != null) list.add(e);
            }
        }
        return list;
    }

    List<Entry> history() {
        synchronized (LOCK) {
            int mode = historyModeLocked();
            if (mode == HISTORY_DB) {
                try { return historyDb.page(0, -1); }
                catch (Exception e) { saveError = true; return new ArrayList<>(); }
            }
            if (mode == HISTORY_BLOCKED) return new ArrayList<>();
            List<Entry> internal = legacyHistoryLocked();
            List<Entry> out = new ArrayList<>(internal.size());
            for (Entry e : internal) out.add(e.copy());
            return out;
        }
    }

    /** Page of history without copying/rendering everything. */
    List<Entry> historyPage(int offset, int limit) {
        synchronized (LOCK) {
            int mode = historyModeLocked();
            if (mode == HISTORY_DB) {
                try { return historyDb.page(offset, limit); }
                catch (Exception e) { saveError = true; return new ArrayList<>(); }
            }
            if (mode == HISTORY_BLOCKED) return new ArrayList<>();
            List<Entry> all = legacyHistoryLocked();
            List<Entry> out = new ArrayList<>();
            for (int i = Math.max(0, offset);
                    i < all.size() && out.size() < limit; i++) {
                out.add(all.get(i).copy());
            }
            return out;
        }
    }

    int historySize() {
        synchronized (LOCK) {
            int mode = historyModeLocked();
            if (mode == HISTORY_DB) {
                try { return historyDb.size(); }
                catch (Exception e) { saveError = true; return 0; }
            }
            if (mode == HISTORY_BLOCKED) return 0;
            return legacyHistoryLocked().size();
        }
    }

    Entry addResult(Checker.Result r) { synchronized (LOCK) { return addResultLocked(r); } }
    private Entry addResultLocked(Checker.Result r) {
        Entry e = new Entry();
        e.phone = r.phone;
        e.status = r.status;
        e.needOfficialWa = r.needOfficialWa;
        e.checkedAt = System.currentTimeMillis();
        e.banInfo = r.banInfo == null ? new LinkedHashMap<String, Object>()
                : new LinkedHashMap<>(r.banInfo);
        if (r.extra != null) {
            for (Map.Entry<String, Object> x : r.extra.entrySet()) {
                if (!e.banInfo.containsKey(x.getKey())) {
                    e.banInfo.put(x.getKey(), x.getValue());
                }
            }
        }
        // Canonical ISO only (UK -> GB); an unrecognized code
        // falls back to detecting from the number itself rather
        // than being stored as a country it is not.
        String iso = Countries.normalizeIso(r.countryIso);
        if (iso == null) {
            String digits = r.phone.replaceAll("[^0-9]", "");
            String[] detected = Countries.detect(digits);
            iso = detected == null ? null : detected[0];
        }
        e.countryIso = iso;
        e.countryName = iso == null ? null : Countries.byIso(iso)[1];
        e.id = java.util.UUID.randomUUID().toString().replace("-", "");
        if (!saveResults()) {
            // Shared save-results setting is off: show the result,
            // save nothing. History stays append-only either way.
            return e.copy();
        }
        int mode = historyModeLocked();
        boolean savedOk = mode != HISTORY_BLOCKED;
        if (mode == HISTORY_DB) {
            try {
                historyDb.add(e);
            } catch (Exception insertFailed) {
                savedOk = false;
                // The result still shows; the save error is
                // surfaced instead of pretending it was stored.
                saveError = true;
            }
        } else if (mode == HISTORY_LEGACY) {
            List<Entry> list = new ArrayList<>(legacyHistoryLocked());
            list.add(0, e);
            persistLegacy(list);
        } else {
            // Corrupt legacy history is protected, never replaced.
            saveError = true;
        }
        if (savedOk) {
            TelegramSync.markLocalChange(appCtx, "history", null);
        }
        return e.copy();
    }

    private void persistLegacy(List<Entry> list) {
        // Never silently overwrite corrupt data with an empty list.
        if (list.isEmpty() && parseStoredList("history") == null) return;
        List<Object> arr = new ArrayList<>(list.size());
        for (Entry e : list) arr.add(e.toJson());
        persistJson("history", Json.write(arr));
    }

    // counts: [total, banned, notBanned, officialRequired, today, thisWeek, unknown]
    int[] counts() {
        long dayStart = startOfToday();
        long weekStart = dayStart - 6L * 24L * 60L * 60L * 1000L;
        synchronized (LOCK) {
            if (historyModeLocked() == HISTORY_DB) {
                try { return historyDb.counts(dayStart, weekStart); }
                catch (Exception e) { saveError = true; return new int[7]; }
            }
        }
        // Same classification as the merged/synced counts:
        // unknown is never counted as not banned, and the
        // classification sums exactly to the total.
        List<Entry> entries = history();
        List<String> statuses = new ArrayList<>(entries.size());
        List<Long> checkedAts = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            statuses.add(e.status);
            checkedAts.add(e.checkedAt);
        }
        long[] exact = SyncCore.classifyCounts(statuses, checkedAts,
                dayStart, weekStart, 0L);
        int[] c = new int[7];
        for (int i = 0; i < c.length; i++) {
            c[i] = (int) Math.min(exact[i], Integer.MAX_VALUE);
        }
        return c;
    }

    private static long startOfToday() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    // ---- favorites (starred numbers; history itself is never deletable) ----
    java.util.Set<String> favorites() {
        synchronized (LOCK) {
            java.util.Set<String> set = new java.util.LinkedHashSet<>();
            List<Object> parsed = parseStoredList("favorites");
            if (parsed != null) {
                for (Object o : parsed) {
                    if (o != null) set.add(String.valueOf(o)
                            .replaceAll("[^0-9]", ""));
                }
            }
            set.remove("");
            return set;
        }
    }

    boolean isFavorite(String phone) {
        return phone != null && favorites().contains(phone.replaceAll("[^0-9]", ""));
    }

    /** Returns true if now favorite. History is never deleted. */
    boolean toggleFavorite(String phone) {
        synchronized (LOCK) {
            if (parseStoredList("favorites") == null) {
                saveError = true;
                return false;
            }
            String digits = phone == null ? "" : phone.replaceAll("[^0-9]", "");
            java.util.Set<String> set = favorites();
            boolean now;
            if (set.contains(digits)) {
                set.remove(digits);
                now = false;
            } else {
                set.add(digits);
                now = true;
            }
            persistJson("favorites",
                    Json.write(new ArrayList<Object>(set)));
            long nowMs = System.currentTimeMillis();
            long addedAt = nowMs;
            for (Map<String, Object> r : readRecords("tgFavRecords")) {
                if (digits.equals(SyncCore.digits(
                        Json.str(r, "number")))) {
                    long previous = SyncCore.num(r.get("addedAt"));
                    if (previous > 0) addedAt = previous;
                }
            }
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("number", digits);
            record.put("addedAt", addedAt);
            record.put("updatedAt", nowMs);
            record.put("deleted", !now);
            upsertRecord("tgFavRecords", record);
            TelegramSync.markLocalChange(appCtx, "favorites", digits);
            return now;
        }
    }

    // ---- watches (notify when unbanned) ----
    static final class WatchEntry {
        String phone;
        String countryIso;
        String countryName;
        String status;
        String banType;
        long appealCreatedAt;
        long banDate;
        long watchStart;
        long lastChecked;
        long nextCheck;
        boolean outcomeDone;
        long outcomeAt;
        boolean terminal;
        String source = "app";
        String violationType;
        String violationReason;
        String appealStatus;
        Boolean canAppeal;
        boolean pendingAlert; // outcome ready but notification not shown
        int pendingAlertKind; // Watch.NOTIFY_* stored with the alert
        long pendingAlertAt;  // when the outcome became ready

        WatchEntry copy() {
            WatchEntry w = new WatchEntry();
            w.phone = phone; w.countryIso = countryIso;
            w.countryName = countryName; w.status = status;
            w.banType = banType; w.appealCreatedAt = appealCreatedAt;
            w.banDate = banDate; w.watchStart = watchStart;
            w.lastChecked = lastChecked; w.nextCheck = nextCheck;
            w.outcomeDone = outcomeDone; w.outcomeAt = outcomeAt;
            w.terminal = terminal; w.source = source;
            w.violationType = violationType;
            w.violationReason = violationReason;
            w.appealStatus = appealStatus; w.canAppeal = canAppeal;
            w.pendingAlert = pendingAlert;
            w.pendingAlertKind = pendingAlertKind;
            w.pendingAlertAt = pendingAlertAt;
            return w;
        }

        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("phone", phone);
            m.put("iso", countryIso);
            m.put("country", countryName);
            m.put("status", status);
            m.put("banType", banType);
            m.put("appealCreatedAt", appealCreatedAt);
            m.put("banDate", banDate);
            m.put("watchStart", watchStart);
            m.put("lastChecked", lastChecked);
            m.put("nextCheck", nextCheck);
            m.put("outcomeDone", outcomeDone);
            m.put("outcomeAt", outcomeAt);
            m.put("terminal", terminal);
            m.put("source", source == null ? "app" : source);
            m.put("violationType", violationType);
            m.put("violationReason", violationReason);
            m.put("appealStatus", appealStatus);
            if (canAppeal != null) m.put("canAppeal", canAppeal);
            m.put("pendingAlert", pendingAlert);
            m.put("pendingAlertKind", pendingAlertKind);
            m.put("pendingAlertAt", pendingAlertAt);
            return m;
        }

        static WatchEntry fromJson(Map<String, Object> m) {
            if (m == null) return null;
            WatchEntry w = new WatchEntry();
            w.phone = Json.str(m, "phone");
            w.countryIso = Json.str(m, "iso");
            w.countryName = Json.str(m, "country");
            w.status = Json.str(m, "status");
            w.banType = Json.str(m, "banType");
            w.appealCreatedAt = num(m.get("appealCreatedAt"));
            w.banDate = num(m.get("banDate"));
            w.watchStart = num(m.get("watchStart"));
            w.lastChecked = num(m.get("lastChecked"));
            w.nextCheck = num(m.get("nextCheck"));
            Boolean od = Json.bool(m, "outcomeDone");
            w.outcomeDone = od != null && od;
            w.outcomeAt = num(m.get("outcomeAt"));
            Boolean term = Json.bool(m, "terminal");
            w.terminal = term != null && term;
            w.source = cleanSource(Json.str(m, "source"));
            w.violationType = Json.str(m, "violationType");
            w.violationReason = Json.str(m, "violationReason");
            w.appealStatus = Json.str(m, "appealStatus");
            w.canAppeal = Json.bool(m, "canAppeal");
            Boolean pa = Json.bool(m, "pendingAlert");
            w.pendingAlert = pa != null && pa;
            w.pendingAlertKind = (int) num(m.get("pendingAlertKind"));
            w.pendingAlertAt = num(m.get("pendingAlertAt"));
            if (!"active".equals(w.status) && !"banned".equals(w.status)
                    && !"blocked".equals(w.status)) w.status = "unknown";
            if (w.phone == null) return null;
            return w;
        }

        private static long num(Object v) {
            return v instanceof Number ? ((Number) v).longValue() : 0L;
        }
    }

    List<WatchEntry> watches() {
        synchronized (LOCK) {
            List<WatchEntry> out = new ArrayList<>();
            for (WatchEntry w : allWatchesLocked()) {
                if (!w.terminal) out.add(w.copy());
            }
            return out;
        }
    }

    List<WatchEntry> allWatches() {
        synchronized (LOCK) {
            List<WatchEntry> out = new ArrayList<>();
            for (WatchEntry w : allWatchesLocked()) out.add(w.copy());
            return out;
        }
    }

    private List<WatchEntry> allWatchesLocked() {
        List<WatchEntry> list = new ArrayList<>();
        List<Object> parsed = parseStoredList("watches");
        if (parsed != null) {
            for (Object o : parsed) {
                WatchEntry w = WatchEntry.fromJson(Json.obj(o));
                if (w != null) list.add(w);
            }
        }
        return list;
    }

    private void persistWatches(List<WatchEntry> list) {
        if (list.isEmpty() && parseStoredList("watches") == null) return;
        List<Object> arr = new ArrayList<>(list.size());
        for (WatchEntry w : list) arr.add(w.toJson());
        persistJson("watches", Json.write(arr));
    }

    WatchEntry watchFor(String phone) {
        if (phone == null) return null;
        String digits = phone.replaceAll("[^0-9]", "");
        for (WatchEntry w : watches()) {
            if (digits.equals(w.phone.replaceAll("[^0-9]", ""))) return w;
        }
        return null;
    }

    boolean isWatching(String phone) { return watchFor(phone) != null; }

    /**
     * Start watching a banned entry. Returns the watch, the existing watch
     * if already watching, or null when the watch cap is reached.
     */
    WatchEntry addWatch(Entry e) { synchronized (LOCK) { return addWatchLocked(e); } }
    private WatchEntry addWatchLocked(Entry e) {
        if (parseStoredList("watches") == null) {
            saveError = true;
            return null;
        }
        WatchEntry existing = watchFor(e.phone);
        if (existing != null && !existing.terminal) return existing;
        List<WatchEntry> list = allWatchesLocked();
        int active = 0;
        for (WatchEntry x : list) if (!x.terminal) active++;
        if (active >= Watch.MAX_WATCHES) return null;
        if (existing != null) { // terminal: start a fresh cycle
            list.removeIf(x -> x.phone.replaceAll("[^0-9]", "")
                    .equals(e.phone.replaceAll("[^0-9]", "")));
        }
        long now = System.currentTimeMillis();
        WatchEntry w = new WatchEntry();
        w.phone = e.phone;
        w.countryIso = e.countryIso;
        w.countryName = e.countryName;
        w.status = e.status;
        w.banType = Watch.banType(e.banInfo);
        w.appealCreatedAt = Watch.appealCreatedMs(e.banInfo);
        w.banDate = Watch.banDateMs(e.banInfo);
        w.watchStart = now;
        w.lastChecked = e.checkedAt > 0 ? e.checkedAt : now;
        w.outcomeDone = false;
        w.outcomeAt = 0L;
        w.terminal = false;
        w.violationType = Json.str(e.banInfo, "violationType");
        w.violationReason = Json.str(e.banInfo, "violationReason");
        w.appealStatus = Json.str(e.banInfo, "appealStatus");
        w.canAppeal = Json.bool(e.banInfo, "canAppeal");
        w.nextCheck = Watch.nextCheckAt(now, w.watchStart, w.lastChecked,
                w.appealCreatedAt, w.outcomeDone,
                Watch.isPermanent(w.banType), w.banDate);
        if (w.nextCheck < 0) w.nextCheck = now + 6L * Watch.HOUR;
        list.add(0, w);
        persistWatches(list);
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("number", SyncCore.digits(w.phone));
        record.put("updatedAt", now);
        record.put("deleted", false);
        upsertRecord("tgWatchRecords", record);
        TelegramSync.markLocalChange(appCtx, "watches",
                SyncCore.digits(w.phone));
        return w;
    }

    void updateWatch(WatchEntry updated) { synchronized (LOCK) {
        List<WatchEntry> list = allWatchesLocked();
        String digits = updated.phone.replaceAll("[^0-9]", "");
        for (int i = 0; i < list.size(); i++) {
            if (digits.equals(list.get(i).phone.replaceAll("[^0-9]", ""))) {
                // outcomeDone sticky at the store boundary too.
                if (list.get(i).outcomeDone && !updated.outcomeDone) {
                    long appeal = updated.appealCreatedAt;
                    if (!(appeal > list.get(i).outcomeAt
                            && list.get(i).outcomeAt > 0)) {
                        updated.outcomeDone = true;
                        updated.outcomeAt = list.get(i).outcomeAt;
                    }
                }
                list.set(i, updated.copy());
                persistWatches(list);
                if (updated.terminal) {
                    // Completed watch: sync a tombstone so the
                    // account watch ends too instead of alerting twice.
                    if (updated.outcomeAt <= 0L) {
                        updated.outcomeAt = System.currentTimeMillis();
                        list.set(i, updated.copy());
                        persistWatches(list);
                    }
                    long stamp = updated.outcomeAt;
                    boolean already = false;
                    for (Map<String, Object> r
                            : readRecords("tgWatchRecords")) {
                        if (digits.equals(SyncCore.digits(
                                Json.str(r, "number")))
                                && Boolean.TRUE.equals(
                                        Json.bool(r, "deleted"))
                                && SyncCore.num(r.get("updatedAt"))
                                        >= stamp) {
                            already = true;
                        }
                    }
                    if (!already) {
                        Map<String, Object> record =
                                new LinkedHashMap<>();
                        record.put("number", digits);
                        record.put("updatedAt", stamp);
                        record.put("deleted", true);
                        upsertRecord("tgWatchRecords", record);
                        TelegramSync.markLocalChange(appCtx, "watches",
                                digits);
                    }
                }
                        return;
            }
        }
    } }

    /** Stop watching. History is untouched. */
    void removeWatch(String phone) {
        if (phone == null) return;
        synchronized (LOCK) {
            if (parseStoredList("watches") == null) {
                saveError = true;
                return;
            }
            String digits = phone.replaceAll("[^0-9]", "");
            List<WatchEntry> kept = new ArrayList<>();
            for (WatchEntry w : allWatchesLocked()) {
                if (!digits.equals(w.phone.replaceAll("[^0-9]", ""))) {
                    kept.add(w);
                }
            }
            persistWatches(kept);
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("number", digits);
            record.put("updatedAt", System.currentTimeMillis());
            record.put("deleted", true);
            upsertRecord("tgWatchRecords", record);
            TelegramSync.markLocalChange(appCtx, "watches", digits);
        }
    }

}
