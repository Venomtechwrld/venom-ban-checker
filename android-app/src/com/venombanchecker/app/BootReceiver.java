package com.venombanchecker.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Reschedules watch alarms after the phone restarts, after the app
 * itself is updated (alarms are cleared on package replace), after
 * clock/timezone changes (RTC alarms are wall-clock), and when the
 * exact-alarm grant changes so a newly granted permission takes
 * effect without waiting for the next app open. A watch that fell
 * due while the phone was off gets an alarm a few seconds out, so
 * it runs (and alerts) without the app being opened. Not
 * direct-boot aware on purpose: watch data lives in
 * credential-encrypted storage, available only after first unlock,
 * which is when BOOT_COMPLETED arrives.
 */
public class BootReceiver extends BroadcastReceiver {
    // AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
    // (Android 12+); spelled out so older runtimes need no new API.
    static final String ACTION_EXACT_ALARM_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED";

    @Override public void onReceive(final Context ctx, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        boolean replaced = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if (!replaced
                && !Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
                && !Intent.ACTION_TIME_CHANGED.equals(action)
                && !Intent.ACTION_TIMEZONE_CHANGED.equals(action)
                && !ACTION_EXACT_ALARM_CHANGED.equals(action)) {
            return;
        }
        final Context app = ctx.getApplicationContext();
        Report.init(app);
        Notify.ensureChannel(app);
        Notify.scheduleNext(app);
        if (replaced) {
            // The update just installed: queue the owner update
            // report (deduped by version) and flush queued reports.
            // Network work, so off the receiver thread under goAsync.
            final PendingResult pending = goAsync();
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        Report.onAppUpdated(app);
                        Report.flushOutbox();
                    } catch (RuntimeException ignored) {
                    } finally {
                        pending.finish();
                    }
                }
            }, "report-update").start();
        }
    }
}
