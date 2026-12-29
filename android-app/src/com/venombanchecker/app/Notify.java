package com.venombanchecker.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;

import java.util.List;

/**
 * Watch engine + notifications. Background rechecks run from a chained
 * alarm (no WorkManager/AndroidX), on boot reschedule, and when the
 * app opens. The alarm is exact when Android allows it (before
 * Android 12 always; from Android 12 only with the user's
 * SCHEDULE_EXACT_ALARM grant — see scheduleNext) and otherwise the
 * strongest inexact alarm, setAndAllowWhileIdle. Battery optimisation
 * and Doze can still delay inexact alarms, so this is best-effort;
 * opening the app always catches up due watches and pending alerts.
 */
final class Notify {
    static final String CHANNEL_ID = "unban_alerts";
    static final String EXTRA_PHONE = "open_phone";
    static final String EXTRA_WATCH = "open_watch";
    static final String ACTION_RECHECK = "com.venombanchecker.app.WATCH_RECHECK";
    static final String ACTION_STOP = "com.venombanchecker.app.WATCH_STOP";
    static final String EXTRA_NOTIF_ID = "notif_id";
    private static final int ALARM_REQUEST = 7001;
    private static final Object LOCK = new Object();
    private static boolean running;

    private Notify() {}

    /** Stored language, else phone language, else English. */
    static String lang(Context ctx) {
        String saved = Store.get(ctx).language();
        if (saved != null && !saved.isEmpty()) return saved;
        String sys = java.util.Locale.getDefault().getLanguage();
        for (String c : I18n.CODES) if (c.equals(sys)) return sys;
        return "en";
    }

    private static String tr(Context ctx, String key) {
        return I18n.t(lang(ctx), key);
    }

    private static String statusText(Context ctx, String status) {
        if ("banned".equals(status)) return tr(ctx, "banned");
        if ("blocked".equals(status)) {
            return tr(ctx, "official_required");
        }
        if ("active".equals(status)) return tr(ctx, "not_banned");
        return tr(ctx, "status_unknown");
    }

    static final class Outcome {
        int notifyKind = Watch.NOTIFY_NONE;
        Store.Entry entry;      // saved history entry, when one was saved
        Store.WatchEntry watch; // updated watch, null if removed/expired
        Checker.CheckException error;
    }

    static void ensureChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel existing = nm.getNotificationChannel(CHANNEL_ID);
        if (existing != null) {
            // After creation Android owns importance/sound/vibration:
            // re-creating the channel cannot raise importance the user
            // lowered or change vibration they set in system settings,
            // and trying only pretends the in-app toggle worked. Only
            // the name/description (language) may still be updated.
            String name = tr(ctx, "unban_alerts_channel");
            if (!name.equals(String.valueOf(existing.getName()))) {
                existing.setName(name);
                existing.setDescription(tr(ctx, "unban_alerts_sub"));
                nm.createNotificationChannel(existing);
            }
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, tr(ctx, "unban_alerts_channel"),
                NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription(tr(ctx, "unban_alerts_sub"));
        // First creation is the one moment the stored vibration
        // preference can be honoured on Android 8+.
        boolean vib = Store.get(ctx).notifVibration();
        ch.enableVibration(vib);
        if (vib) ch.setVibrationPattern(new long[]{0, 250, 120, 250});
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);
    }

    /**
     * Schedule one alarm for the earliest due watch / pending alert
     * (or cancel if none). Exact when permitted: Android &lt; 12 needs
     * no permission; Android 12+ needs the SCHEDULE_EXACT_ALARM grant
     * (declared in the manifest; from Android 13 it is not granted by
     * default and the user enables it under Settings &gt; Apps &gt;
     * Special app access &gt; Alarms &amp; reminders). USE_EXACT_ALARM
     * is deliberately not declared: it is auto-granted but restricted
     * to alarm-clock/calendar apps. Without the grant the strongest
     * inexact alarm is used and the outcome check may land late under
     * Doze — never silently dropped. BootReceiver reschedules when
     * the grant changes.
     */
    static void scheduleNext(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Report.init(ctx);
        Store store = Store.get(ctx);
        long now = System.currentTimeMillis();
        long earliestCheck = Long.MAX_VALUE;
        long earliestPending = Long.MAX_VALUE;
        boolean showable = notificationsShowable(ctx, store);
        // Include terminal watches: a pending alert on a finished
        // watch must never be stranded without a retry alarm.
        for (Store.WatchEntry w : store.allWatches()) {
            if (!w.terminal && w.nextCheck > 0) {
                earliestCheck = Math.min(earliestCheck, w.nextCheck);
            }
            if (w.pendingAlert) {
                earliestPending = Math.min(earliestPending,
                        Watch.pendingAlarmAt(now, w.pendingAlertAt,
                                showable));
            }
        }
        PendingIntent pi = alarmIntent(ctx);
        long when = Watch.alarmAt(now, earliestCheck, earliestPending,
                Report.online(ctx));
        if (when == Long.MAX_VALUE) {
            am.cancel(pi);
            return;
        }
        // Exactness matters for a future due check (appeal outcome);
        // retry/offline wake-ups stay inexact so they neither burn
        // the Doze exact-alarm quota nor wake the phone precisely
        // for a poll.
        boolean exactWanted = earliestCheck == when && when > now;
        if (exactWanted && canScheduleExact(am)) {
            try {
                am.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, when, pi);
                return;
            } catch (SecurityException ignored) {
                // Grant revoked between check and call: fall through.
            } catch (Exception ignored) {}
        }
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        } catch (Exception e) {
            try {
                am.set(AlarmManager.RTC_WAKEUP, when, pi);
            } catch (Exception ignored) {}
        }
    }

    private static boolean canScheduleExact(AlarmManager am) {
        if (Build.VERSION.SDK_INT < 31) return true;
        try {
            return am.canScheduleExactAlarms();
        } catch (Exception e) {
            return false;
        }
    }

    private static PendingIntent alarmIntent(Context ctx) {
        Intent i = new Intent(ctx, WatchReceiver.class);
        i.setAction("com.venombanchecker.app.WATCH_CHECK");
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, ALARM_REQUEST, i, flags);
    }

    /**
     * Run every due watch now (blocking — call off the main thread).
     * Returns how many watches were checked. Staggers requests and backs
     * off cleanly on rate limit.
     */
    static int runDue(Context ctx) {
        synchronized (LOCK) {
            if (running) return 0;
            running = true;
        }
        int checked = 0;
        try {
            Report.init(ctx);
            Store store = Store.get(ctx);
            long now = System.currentTimeMillis();
            List<Store.WatchEntry> due = new java.util.ArrayList<>();
            for (Store.WatchEntry w : store.watches()) {
                if (w.nextCheck > 0 && w.nextCheck <= now) due.add(w);
            }
            // Appeal-outcome checks first, then earliest due: if the
            // background window closes mid-batch, the alert the user
            // is waiting for is the one that already ran.
            java.util.Collections.sort(due,
                    new java.util.Comparator<Store.WatchEntry>() {
                        @Override public int compare(Store.WatchEntry a,
                                                     Store.WatchEntry b) {
                            boolean ao = Watch.isOutcomeCheck(now,
                                    a.appealCreatedAt, a.outcomeDone);
                            boolean bo = Watch.isOutcomeCheck(now,
                                    b.appealCreatedAt, b.outcomeDone);
                            if (ao != bo) return ao ? -1 : 1;
                            return a.nextCheck < b.nextCheck ? -1
                                    : a.nextCheck > b.nextCheck ? 1 : 0;
                        }
                    });
            // Retry alerts that could not be shown earlier,
            // including terminal watches. Clear only after the
            // notification actually posted; stamp every blocked or
            // failed attempt so retries space out instead of looping.
            ensureChannel(ctx);
            boolean showable = notificationsShowable(ctx, store);
            for (Store.WatchEntry w : store.allWatches()) {
                if (!w.pendingAlert) continue;
                boolean posted = false;
                if (showable) {
                    int kind = Watch.pendingKind(w.pendingAlertKind,
                            w.status);
                    posted = postNotification(ctx, w, "banned",
                            w.status, kind);
                }
                if (posted) {
                    w.pendingAlert = false;
                    w.pendingAlertKind = Watch.NOTIFY_NONE;
                    w.pendingAlertAt = 0L;
                } else {
                    w.pendingAlertAt = now;
                }
                store.updateWatch(w);
            }
            if (!Report.online(ctx)) {
                // No validated connection: keep watches due, burn
                // no outcome, post nothing; retry silently.
                return 0;
            }
            // Bounded background work: at most 20 checks and a soft
            // 45s budget per run (a broadcast receiver's process is
            // not guaranteed to live longer). Anything still due is
            // picked up by the alarm scheduleNext sets in finally.
            long deadline = System.currentTimeMillis() + 45_000L;
            int bounded = 0;
            for (Store.WatchEntry w : due) {
                if (++bounded > 20) break;
                if (checked > 0
                        && System.currentTimeMillis() > deadline) break;
                Outcome o;
                try {
                    o = checkOne(ctx, store, w, false);
                } catch (RuntimeException e) {
                    continue;
                }
                checked++;
                if (o.error != null && o.error.code == Checker.ERR_RATE_LIMITED) break;
                try { Thread.sleep(600); } catch (InterruptedException e) { break; }
            }
            // Deliver any queued owner reports while we are awake
            // and online; failures stay queued for the next run.
            Report.flushOutbox();
            return checked;
        } finally {
            synchronized (LOCK) { running = false; }
            scheduleNext(ctx);
        }
    }

    /**
     * Recheck one watch (blocking). Saves history + notifies per Watch.decide;
     * unchanged periodic checks only update the watch silently.
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, Object>
            NUMBER_LOCKS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Serialized per number: manual + background never race. */
    static Outcome checkOne(Context ctx, Store store,
                            Store.WatchEntry w, boolean manual) {
        String key = w.phone == null ? ""
                : w.phone.replaceAll("[^0-9]", "");
        Object lock = NUMBER_LOCKS.get(key);
        if (lock == null) {
            Object fresh = new Object();
            lock = NUMBER_LOCKS.putIfAbsent(key, fresh);
            if (lock == null) lock = fresh;
        }
        synchronized (lock) {
            // Re-read the freshest watch inside the lock.
            Store.WatchEntry freshWatch = null;
            for (Store.WatchEntry x : store.allWatches()) {
                if (key.equals(x.phone.replaceAll("[^0-9]", ""))) {
                    freshWatch = x;
                    break;
                }
            }
            return checkOneLocked(ctx, store,
                    freshWatch == null ? w : freshWatch, manual);
        }
    }

    private static Outcome checkOneLocked(Context ctx, Store store, Store.WatchEntry w, boolean manual) {
        Outcome o = new Outcome();
        o.watch = w;
        long now = System.currentTimeMillis();
        String digits = w.phone.replaceAll("[^0-9]", "");
        if (!Report.online(ctx)) {
            o.error = new Checker.CheckException(Checker.ERR_NETWORK);
            if (!manual) {
                w.nextCheck = Math.min(
                        w.nextCheck > 0 ? w.nextCheck : now,
                        now + 15L * 60L * 1000L);
                store.updateWatch(w);
            }
            scheduleNext(ctx);
            return o;
        }
        Checker.Result r;
        try {
            r = manual ? Checker.checkWithRetry(digits) : Checker.check(digits);
        } catch (Checker.CheckException e) {
            o.error = e;
            w.nextCheck = Watch.backoffAt(now, e.code, e.retryAfterMs);
            store.updateWatch(w);
            scheduleNext(ctx);
            return o;
        }
        boolean outcomeCheck = Watch.isOutcomeCheck(now, w.appealCreatedAt, w.outcomeDone);
        int kind = Watch.decide(w.status, r.status, outcomeCheck, w.outcomeDone);
        o.notifyKind = kind;

        // Refresh watch metadata from the fresh result.
        String oldStatus = w.status;
        w.status = r.status;
        String bt = Watch.banType(r.banInfo);
        if (bt != null) w.banType = bt;
        long appeal = Watch.appealCreatedMs(r.banInfo);
        if (appeal > 0) w.appealCreatedAt = appeal;
        long banDate = Watch.banDateMs(r.banInfo);
        if (banDate > 0) w.banDate = banDate;
        w.lastChecked = now;
        if (outcomeCheck && !"unknown".equals(r.status)) {
            w.outcomeDone = true;
            w.outcomeAt = now;
        }
        if ("unknown".equals(r.status)) {
            // Honest unknown: keep watching, short retry, no alert,
            // no history entry claiming a result.
            w.status = oldStatus;
            w.nextCheck = now + Watch.HOUR;
            store.updateWatch(w);
            o.notifyKind = Watch.NOTIFY_NONE;
            scheduleNext(ctx);
            return o;
        }

        if (kind != Watch.NOTIFY_NONE || manual) {
            o.entry = store.addResult(r);
        }

        boolean terminal = Watch.isTerminal(oldStatus, r.status)
                || kind == Watch.NOTIFY_UNBANNED;
        if (terminal) {
            // Keep the completed watch;
            // it leaves the active watchlist via terminal=true.
            w.terminal = true;
            w.outcomeDone = true;
            if (w.outcomeAt <= 0) w.outcomeAt = now;
            w.nextCheck = 0L;
            store.updateWatch(w);
            o.watch = null;
        } else {
            long next = Watch.nextCheckAt(now, w.watchStart, w.lastChecked,
                    w.appealCreatedAt, w.outcomeDone,
                    Watch.isPermanent(w.banType), w.banDate);
            if (next < 0) {
                w.terminal = true;
                w.outcomeDone = true;
                if (w.outcomeAt <= 0) w.outcomeAt = now;
                w.nextCheck = 0L;
                store.updateWatch(w);
                o.watch = null;
            } else {
                w.nextCheck = next;
                store.updateWatch(w);
            }
        }

        if (kind != Watch.NOTIFY_NONE) {
            boolean posted = notificationsShowable(ctx, store)
                    && postNotification(ctx, w, oldStatus, r.status, kind);
            if (posted) {
                if (w.pendingAlert) {
                    w.pendingAlert = false;
                    w.pendingAlertKind = Watch.NOTIFY_NONE;
                    w.pendingAlertAt = 0L;
                    store.updateWatch(w);
                }
            } else {
                // Not consumed: visible pending state (kind + time
                // stored) + retry alarm, terminal included.
                w.pendingAlert = true;
                w.pendingAlertKind = kind;
                w.pendingAlertAt = now;
                store.updateWatch(w);
            }
        }
        // Owner check report, same shape as a manual check, only
        // when this recheck produced a saved result (manual tap or
        // a status change/outcome) — silent periodic rechecks do
        // not spam the owner every few hours per watch. Queued in
        // Report's outbox, so a failed send retries with the same
        // eventId and the server dedupes.
        if (o.entry != null) {
            try {
                java.util.Map<String, Object> m = Report.base(ctx,
                        store, lang(ctx), Report.appVersion(ctx),
                        Report.TYPE_CHECK);
                m.put("checkedNumber", o.entry.phone);
                m.put("result", o.entry.status);
                m.put("checkedCountry", o.entry.countryName);
                m.put("checkedAt", o.entry.checkedAt);
                m.put("checkSource", "watch");
                m.put("needOfficialWa", o.entry.needOfficialWa);
                m.put("favorite", store.isFavorite(o.entry.phone));
                if (o.entry.banInfo != null
                        && !o.entry.banInfo.isEmpty()) {
                    m.put("banInfo", new java.util.LinkedHashMap<>(
                            o.entry.banInfo));
                }
                Report.send(m);
            } catch (RuntimeException ignored) {}
        }
        scheduleNext(ctx);
        return o;
    }

    static boolean notificationsShowable(Context ctx, Store store) {
        boolean permission = true;
        if (Build.VERSION.SDK_INT >= 33) {
            permission = ctx.checkSelfPermission(
                    android.Manifest.permission.POST_NOTIFICATIONS)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        }
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean channel = true;
        if (nm != null) {
            if (!nm.areNotificationsEnabled()) channel = false;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch =
                        nm.getNotificationChannel(CHANNEL_ID);
                if (ch == null || ch.getImportance()
                        == NotificationManager.IMPORTANCE_NONE) {
                    channel = false;
                }
            }
        }
        return Watch.canConsumeAlert(store.notifications(),
                permission, channel);
    }

    /** Returns true only when the notification actually posted. */
    static boolean postNotification(Context ctx, Store.WatchEntry w,
                                 String oldStatus, String newStatus, int kind) {
        ensureChannel(ctx);
        // Android 13+ runtime permission: without it notify() is
        // silently dropped, so report failure and let the caller
        // keep the alert pending instead of consuming it.
        if (Build.VERSION.SDK_INT >= 33
                && ctx.checkSelfPermission(
                        android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager
                                .PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || !nm.areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = nm.getNotificationChannel(CHANNEL_ID);
            if (ch == null || ch.getImportance()
                    == NotificationManager.IMPORTANCE_NONE) return false;
        }
        String title;
        String body;
        if (kind == Watch.NOTIFY_UNBANNED) {
            title = tr(ctx, "notif_unbanned_title");
            body = tr(ctx, "notif_unbanned_body")
                    .replace("{phone}", w.phone);
        } else if (kind == Watch.NOTIFY_STILL_BANNED) {
            title = tr(ctx, "notif_still_title");
            body = tr(ctx, "notif_still_body")
                    .replace("{phone}", w.phone);
        } else {
            title = tr(ctx, "notif_changed_title");
            body = tr(ctx, "notif_changed_body")
                    .replace("{phone}", w.phone)
                    .replace("{status}", statusText(ctx, newStatus));
        }
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        // Unique data URI: PendingIntent identity ignores extras, so
        // without this two numbers' notifications could share one
        // PendingIntent and open the wrong number.
        open.setData(android.net.Uri.parse("venom://watch/open/"
                + w.phone.replaceAll("[^0-9]", "") + "/" + kind));
        open.putExtra(EXTRA_PHONE, w.phone);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        int requestCode = Watch.notificationId(w.phone, kind);
        PendingIntent pi = PendingIntent.getActivity(ctx, requestCode, open, flags);

        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(ctx, CHANNEL_ID);
        } else {
            b = new Notification.Builder(ctx);
            b.setPriority(Notification.PRIORITY_HIGH);
            b.setDefaults(Notification.DEFAULT_ALL);
        }
        b.setSmallIcon(R.drawable.ic_stat_venom);
        // Exact-V silhouette tinted royal in both themes.
        b.setColor(LogoTheme.NOTIFICATION_TINT);
        try {
            Bitmap logo = BitmapFactory.decodeResource(ctx.getResources(), R.drawable.logo);
            if (logo != null) {
                // Fitted circular large icon with padding. The
                // shade follows the phone's light/dark (not the
                // in-app choice), so the real logo is duotone-
                // recoloured for the system theme: royal V on
                // white, blue-white V on black, exact shape.
                boolean light = (ctx.getResources()
                        .getConfiguration().uiMode
                        & android.content.res.Configuration
                                .UI_MODE_NIGHT_MASK)
                        != android.content.res.Configuration
                                .UI_MODE_NIGHT_YES;
                int size = 192;
                Bitmap fitted = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                android.graphics.Canvas cv = new android.graphics.Canvas(fitted);
                android.graphics.Path clip = new android.graphics.Path();
                clip.addCircle(size / 2f, size / 2f, size * 0.40f,
                        android.graphics.Path.Direction.CW);
                cv.clipPath(clip);
                cv.drawColor(LogoTheme.background(light));
                // 0.76 (was 0.80): whole exact V inside the
                // circle, top-bar corners included.
                float sc = Math.max((size * 0.76f) / logo.getWidth(),
                        (size * 0.76f) / logo.getHeight());
                float dw = logo.getWidth() * sc, dh = logo.getHeight() * sc;
                android.graphics.Paint logoPaint = new android.graphics.Paint(
                        android.graphics.Paint.ANTI_ALIAS_FLAG
                                | android.graphics.Paint.FILTER_BITMAP_FLAG);
                logoPaint.setColorFilter(
                        new android.graphics.ColorMatrixColorFilter(
                                new android.graphics.ColorMatrix(
                                        LogoTheme.matrix(light))));
                cv.drawBitmap(logo, null, new android.graphics.RectF(
                        size / 2f - dw / 2, size / 2f - dh / 2,
                        size / 2f + dw / 2, size / 2f + dh / 2),
                        logoPaint);
                b.setLargeIcon(fitted);
            }
        } catch (Exception ignored) {}
        String richBody = body + "\n" + tr(ctx, "ban_status") + ": "
                + statusText(ctx, newStatus)
                + "\n" + MainActivity.BRAND;
        b.setContentTitle(title);
        b.setContentText(body);
        b.setStyle(new Notification.BigTextStyle().bigText(richBody));
        b.setContentIntent(pi);
        b.setAutoCancel(true);
        b.setWhen(System.currentTimeMillis());
        b.setShowWhen(true);
        b.setCategory(Notification.CATEGORY_MESSAGE);
        Store store = Store.get(ctx);
        int defaults = Notification.DEFAULT_SOUND;
        if (store.notifVibration()) {
            defaults |= Notification.DEFAULT_VIBRATE;
            b.setVibrate(new long[]{0, 250, 120, 250});
        }
        b.setDefaults(defaults);
        // Interactive actions: View result / Recheck now / Stop watching.
        b.addAction(new Notification.Action.Builder(null, tr(ctx, "view_result"), pi).build());
        if (kind != Watch.NOTIFY_UNBANNED) {
            String digits = w.phone.replaceAll("[^0-9]", "");
            Intent recheck = new Intent(ctx, WatchReceiver.class);
            recheck.setAction(ACTION_RECHECK);
            recheck.setData(android.net.Uri.parse(
                    "venom://watch/recheck/" + digits + "/" + kind));
            recheck.putExtra(EXTRA_PHONE, w.phone);
            recheck.putExtra(EXTRA_NOTIF_ID, requestCode);
            PendingIntent recheckPi = PendingIntent.getBroadcast(ctx,
                    Watch.actionRequestCode(w.phone, kind, 1),
                    recheck, flags);
            b.addAction(new Notification.Action.Builder(
                    null, tr(ctx, "check_again"), recheckPi).build());
            Intent stop = new Intent(ctx, WatchReceiver.class);
            stop.setAction(ACTION_STOP);
            stop.setData(android.net.Uri.parse(
                    "venom://watch/stop/" + digits + "/" + kind));
            stop.putExtra(EXTRA_PHONE, w.phone);
            stop.putExtra(EXTRA_NOTIF_ID, requestCode);
            PendingIntent stopPi = PendingIntent.getBroadcast(ctx,
                    Watch.actionRequestCode(w.phone, kind, 2),
                    stop, flags);
            b.addAction(new Notification.Action.Builder(
                    null, tr(ctx, "stop_watching"), stopPi).build());
        }
        try {
            nm.notify(requestCode, b.build());
            return true;
        } catch (SecurityException ignored) {
            // Notification permission denied: caller keeps the
            // alert pending instead of consuming it.
            return false;
        }
    }

    /** Earlier checks finished when connection returned. */
    static void postQueueDone(Context ctx, int completed) {
        if (completed <= 0) return;
        ensureChannel(ctx);
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Store store = Store.get(ctx);
        if (!notificationsShowable(ctx, store)) return;
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pi = PendingIntent.getActivity(ctx, 7901, open, flags);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            b = new Notification.Builder(ctx, CHANNEL_ID);
        } else {
            b = new Notification.Builder(ctx);
            b.setPriority(Notification.PRIORITY_HIGH);
        }
        b.setSmallIcon(R.drawable.ic_stat_venom);
        // Exact-V silhouette tinted royal in both themes.
        b.setColor(LogoTheme.NOTIFICATION_TINT);
        b.setContentTitle(tr(ctx, "checks_ready_title"));
        b.setContentText(completed == 1
                ? tr(ctx, "checks_ready_one")
                : tr(ctx, "checks_ready_many").replace("{n}",
                        String.valueOf(completed)));
        b.setContentIntent(pi);
        b.setAutoCancel(true);
        b.setWhen(System.currentTimeMillis());
        b.setShowWhen(true);
        try {
            nm.notify(7901, b.build());
        } catch (SecurityException ignored) {}
    }
}
