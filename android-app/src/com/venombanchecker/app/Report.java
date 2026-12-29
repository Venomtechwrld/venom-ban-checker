package com.venombanchecker.app;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Device reports + live stats via an encrypted relay. No bot token in
 * the app and no location/GPS is collected or requested. The relay
 * key only keeps reports unreadable to casual observers of the public
 * relay; the bot itself stays server-side.
 *
 * Report shape is the previous flat format (username, install ID,
 * brand/model, Android/app version, language, country/timezone,
 * install date, device total checks, network, battery) plus the
 * charging flag. The expanded nested device snapshot that a held
 * build briefly carried has been removed; no other device details
 * are collected for the report. Every owner-report event uses that
 * same shape: install, check, connect/link, download, update and
 * new user.
 *
 * Reliability: report events go through a persistent outbox. Each
 * event keeps its eventId across retries, is removed only after the
 * relay accepts it, and the server dedupes by eventId, so a report
 * is neither lost to a transient failure nor delivered twice.
 * Telegram login/sync events are not reports: they keep the direct
 * send path (their caller retries), except that login events carry
 * a nested report snapshot so the server can send the owner the
 * connect report, in the same format, when the login succeeds.
 */
final class Report {
    static String reportTopic() { return Secrets.reportTopic(); }
    static String statsTopic() { return Secrets.statsTopic(); }
    static String keyB64() { return Secrets.relayKey(); }

    static final String TYPE_INSTALL = "install";
    static final String TYPE_CHECK = "check";
    static final String TYPE_CONNECT = "connect";
    static final String TYPE_DOWNLOAD = "download";
    static final String TYPE_UPDATE = "update";
    static final String TYPE_NEW_USER = "new_user";

    private static final String PREFS = "venom_report";
    private static final int OUTBOX_MAX = 100;
    private static final Object OUTBOX_LOCK = new Object();
    private static Context appCtx;
    private static boolean kickDone;

    private Report() {}

    /** Remember the app context for the outbox and login enrichment. */
    static void init(Context ctx) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
    }

    private static boolean crashCounterInstalled;

    /** Count uncaught crashes locally. Only the exception class is
     *  kept, never its message or stack trace, and it is not sent
     *  in the report. Also kicks the report outbox/version check
     *  once per process, off the calling (main) thread. */
    static synchronized void installCrashCounter(Context ctx) {
        init(ctx);
        if (!kickDone) {
            kickDone = true;
            final Context app = appCtx;
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        onAppUpdated(app);
                        flushOutbox();
                    } catch (RuntimeException ignored) {}
                }
            }, "report-kick").start();
        }
        if (crashCounterInstalled) return;
        crashCounterInstalled = true;
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                SharedPreferences p = app.getSharedPreferences(
                        "venom_app", Context.MODE_PRIVATE);
                p.edit()
                        .putInt("crashCount", p.getInt("crashCount", 0) + 1)
                        .putLong("lastCrashAt", System.currentTimeMillis())
                        .putString("lastCrashType", error == null ? ""
                                : cap(error.getClass().getSimpleName(), 48))
                        .commit();
            } catch (Exception ignored) {}
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    private static String cap(String value, int max) {
        if (value == null) return "";
        String v = value.replaceAll("[\\u0000-\\u001f\\u007f]", " ")
                .replaceAll("\\s+", " ").trim();
        return v.length() <= max ? v : v.substring(0, max);
    }

    static String networkType(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null || cm.getActiveNetwork() == null) return "offline";
            NetworkCapabilities cap = cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (cap == null) return "unknown";
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "Mobile data";
            if (cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet";
            return "other";
        } catch (Exception e) { return "unknown"; }
    }

    static boolean online(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null || cm.getActiveNetwork() == null) return false;
            NetworkCapabilities cap =
                    cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (cap == null) return false;
            return OnlineGate.validated(
                    cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                    cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
        } catch (Exception e) { return false; }
    }

    private static Intent batteryIntent(Context ctx) {
        try {
            return ctx.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Exception e) { return null; }
    }

    static int batteryPercent(Context ctx) {
        Intent i = batteryIntent(ctx);
        if (i == null) return -1;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        return (level >= 0 && scale > 0) ? Math.round(level * 100f / scale) : -1;
    }

    /** True while charging (including full on the charger). */
    static boolean charging(Context ctx) {
        Intent i = batteryIntent(ctx);
        if (i == null) return false;
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        return status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
    }

    static String appVersion(Context ctx) {
        try {
            String v = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
            return v == null ? "" : v;
        } catch (Exception e) {
            return "";
        }
    }

    static Map<String, Object> base(Context ctx, Store store, String language,
                                    String appVersion, String event) {
        init(ctx);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("v", 1);
        m.put("type", event);
        m.put("eventId", java.util.UUID.randomUUID().toString());
        m.put("ts", System.currentTimeMillis());
        m.put("username", store.username());
        m.put("installId", store.installId());
        m.put("brand", Build.BRAND == null ? "" : Build.BRAND);
        m.put("model", Build.MODEL == null ? "" : Build.MODEL);
        m.put("androidVersion", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
        m.put("appVersion", appVersion);
        m.put("language", language);
        Locale loc = Locale.getDefault();
        m.put("country", loc.getCountry() == null ? "" : loc.getCountry());
        m.put("timezone", TimeZone.getDefault().getID());
        m.put("installDate", store.installDate());
        m.put("deviceTotalChecks", store.counts()[0]);
        m.put("network", networkType(ctx));
        m.put("battery", batteryPercent(ctx));
        m.put("charging", charging(ctx));
        return m;
    }

    private static boolean isReportType(String type) {
        return TYPE_INSTALL.equals(type) || TYPE_CHECK.equals(type)
                || TYPE_CONNECT.equals(type) || TYPE_DOWNLOAD.equals(type)
                || TYPE_UPDATE.equals(type) || TYPE_NEW_USER.equals(type);
    }

    /**
     * Emit one owner-report event in the previous format. Blocking
     * (network) — call off the main thread. Returns true when the
     * event is safely queued/delivered; delivery retries from the
     * outbox until the relay accepts it.
     */
    static boolean emit(Context ctx, String type,
                        Map<String, Object> extras) {
        init(ctx);
        Store store = Store.get(ctx);
        Map<String, Object> m = base(ctx, store, Notify.lang(ctx),
                appVersion(ctx), type);
        if (extras != null) m.putAll(extras);
        return send(m);
    }

    /** Update download finished (call from the updater). The server
     *  dedupes repeats for the same version. */
    static boolean emitDownload(Context ctx, String version) {
        Map<String, Object> extras = new LinkedHashMap<>();
        if (version != null && !version.isEmpty()) {
            extras.put("appVersion", version);
        }
        return emit(ctx, TYPE_DOWNLOAD, extras);
    }

    /** Explicit new-user report; the server accepts it once per
     *  install. A fresh install is already reported as install, and
     *  a first Telegram account is reported by the server with the
     *  connect report, so callers normally need neither. */
    static boolean emitNewUser(Context ctx) {
        return emit(ctx, TYPE_NEW_USER, null);
    }

    /**
     * Detect an app update and queue the owner update report once
     * per version. Called after package replace and on app open
     * (covers a missed broadcast). A fresh install records the
     * version silently: the install report already covers it.
     */
    static void onAppUpdated(Context ctx) {
        if (ctx == null) return;
        init(ctx);
        String current = appVersion(ctx);
        if (current.isEmpty()) return;
        SharedPreferences p = ctx.getSharedPreferences(
                PREFS, Context.MODE_PRIVATE);
        String last = p.getString("lastReportedVersion", "");
        if (current.equals(last)) return;
        Store store = Store.get(ctx);
        if (last.isEmpty() && !store.installReported()) {
            p.edit().putString("lastReportedVersion", current).apply();
            return;
        }
        Map<String, Object> extras = new LinkedHashMap<>();
        if (!last.isEmpty()) extras.put("fromVersion", last);
        // Deterministic eventId: re-detecting the same update after
        // a crash re-queues the same event, which the server dedupes.
        extras.put("eventId", java.util.UUID.nameUUIDFromBytes(
                ("update:" + store.installId() + ":" + last + ">"
                        + current).getBytes(StandardCharsets.UTF_8))
                .toString());
        if (emit(ctx, TYPE_UPDATE, extras)) {
            p.edit().putString("lastReportedVersion", current).apply();
        }
    }

    /**
     * Send one relay payload. Report types are queued in the outbox
     * first and flushed in order (true = queued or delivered, so
     * existing install reporting can mark itself done); login/sync
     * types go direct and return the real delivery result, with
     * login events enriched by a report snapshot for the server's
     * connect report.
     */
    static boolean send(Map<String, Object> payload) {
        if (payload == null) return false;
        String type = String.valueOf(payload.get("type"));
        if (isReportType(type) && appCtx != null) {
            if (!enqueue(payload)) return sendDirect(payload);
            flushOutbox();
            return true;
        }
        if (("app_login_request".equals(type)
                || "app_widget_login".equals(type)) && appCtx != null) {
            enrichLogin(payload);
        }
        return sendDirect(payload);
    }

    private static void enrichLogin(Map<String, Object> payload) {
        try {
            Map<String, Object> report = base(appCtx, Store.get(appCtx),
                    Notify.lang(appCtx), appVersion(appCtx), TYPE_CONNECT);
            report.remove("type");
            report.remove("eventId");
            Object prior = payload.put("report", report);
            // Relay plaintext cap: a long id_token plus the snapshot
            // must still fit, or the login itself would be rejected.
            if (Json.write(payload).getBytes(StandardCharsets.UTF_8).length
                    > 3800) {
                if (prior == null) payload.remove("report");
                else payload.put("report", prior);
            }
        } catch (RuntimeException ignored) {}
    }

    private static boolean enqueue(Map<String, Object> payload) {
        synchronized (OUTBOX_LOCK) {
            try {
                List<Object> queue = readOutboxLocked();
                String eventId = String.valueOf(payload.get("eventId"));
                for (Object item : queue) {
                    Map<String, Object> queued = Json.obj(item);
                    if (queued != null && eventId.equals(
                            String.valueOf(queued.get("eventId")))) {
                        return true; // already queued: dedupe
                    }
                }
                queue.add(new LinkedHashMap<>(payload));
                while (queue.size() > OUTBOX_MAX) queue.remove(0);
                writeOutboxLocked(queue);
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }
    }

    /**
     * Flush queued reports in order; stop at the first failure so
     * order is kept and a dead relay is not hammered. Blocking —
     * call off the main thread. Safe to call when empty/offline.
     */
    static void flushOutbox() {
        if (appCtx == null) return;
        synchronized (OUTBOX_LOCK) {
            List<Object> queue = readOutboxLocked();
            if (queue.isEmpty()) return;
            if (!online(appCtx)) return;
            boolean changed = false;
            while (!queue.isEmpty()) {
                Map<String, Object> next = Json.obj(queue.get(0));
                if (next == null) {
                    queue.remove(0);
                    changed = true;
                    continue;
                }
                if (!sendDirect(next)) break;
                queue.remove(0);
                changed = true;
                // Persist after each delivery: a crash here must not
                // resend what the relay already accepted (the stable
                // eventId is the second line of defence).
                writeOutboxLocked(queue);
            }
            if (changed) writeOutboxLocked(queue);
        }
    }

    private static List<Object> readOutboxLocked() {
        try {
            String raw = appCtx.getSharedPreferences(PREFS,
                    Context.MODE_PRIVATE).getString("outbox", "");
            if (raw == null || raw.isEmpty()) return new ArrayList<>();
            Object parsed = Json.parse(raw);
            if (parsed instanceof List) {
                return new ArrayList<>((List<?>) parsed);
            }
        } catch (RuntimeException ignored) {}
        return new ArrayList<>();
    }

    private static void writeOutboxLocked(List<Object> queue) {
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString("outbox", Json.write(queue)).apply();
    }

    private static boolean sendDirect(Map<String, Object> payload) {
        try {
            byte[] key = android.util.Base64.decode(keyB64(), android.util.Base64.DEFAULT);
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(Json.write(payload).getBytes(StandardCharsets.UTF_8));
            byte[] blob = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, blob, 0, iv.length);
            System.arraycopy(ct, 0, blob, iv.length, ct.length);
            String body = "v1." + android.util.Base64.encodeToString(blob,
                    android.util.Base64.NO_WRAP);
            HttpURLConnection conn = (HttpURLConnection)
                    new URL(Secrets.relayBase() + reportTopic()).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/plain");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            conn.disconnect();
            return code >= 200 && code < 300;
        } catch (Exception e) { return false; }
    }

    static Map<String, Object> fetchStats() {
        try {
            // Only the newest snapshot is needed. Asking for 12h of
            // snapshots can mean downloading hundreds of ~2 KB
            // messages and timing out on slow mobile data before
            // the newest one is reached.
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    Secrets.relayBase() + statsTopic() + "/json?poll=1&since=latest")
                    .openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept", "application/x-ndjson");
            String last = null;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.contains("\"message\"")) last = line;
                }
            }
            conn.disconnect();
            if (last == null) return null;
            Object outer = Json.parse(last);
            if (outer instanceof Map) {
                Object msg = ((Map<?, ?>) outer).get("message");
                if (msg instanceof String) {
                    Object inner = Json.parse((String) msg);
                    if (inner instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> out = (Map<String, Object>) inner;
                        return out;
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }
}
