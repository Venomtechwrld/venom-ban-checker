package com.venombanchecker.app;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Alarm receiver: rechecks due watches in the background, and handles
 * notification actions (Recheck Now / Stop Watching) without opening
 * the app. Work runs on a thread under goAsync; Notify.runDue bounds
 * each run and reschedules anything still due, so a slow check can
 * never strand the remaining watches without an alarm.
 */
public class WatchReceiver extends BroadcastReceiver {
    @Override public void onReceive(final Context ctx, final Intent intent) {
        final PendingResult pending = goAsync();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Context app = ctx.getApplicationContext();
                    Report.init(app);
                    String action = intent == null ? null : intent.getAction();
                    if (Notify.ACTION_STOP.equals(action)) {
                        String phone = intent.getStringExtra(Notify.EXTRA_PHONE);
                        Store store = Store.get(app);
                        // Removes active and finished watches alike,
                        // so a pending alert on a finished watch is
                        // stopped too, not retried forever.
                        store.removeWatch(phone);
                        cancelNotification(app, intent);
                    } else if (Notify.ACTION_RECHECK.equals(action)) {
                        String phone = intent.getStringExtra(Notify.EXTRA_PHONE);
                        Store store = Store.get(app);
                        // All watches, not only active ones: a
                        // "changed" alert can sit on a finished watch
                        // (banned -> blocked) and Recheck must still
                        // recheck that number.
                        Store.WatchEntry w = null;
                        String digits = phone == null ? ""
                                : phone.replaceAll("[^0-9]", "");
                        for (Store.WatchEntry x : store.allWatches()) {
                            if (digits.equals(
                                    x.phone.replaceAll("[^0-9]", ""))) {
                                w = x;
                                break;
                            }
                        }
                        cancelNotification(app, intent);
                        if (w != null) {
                            Notify.checkOne(app, store, w, true);
                        }
                    } else {
                        Notify.runDue(app);
                    }
                } catch (RuntimeException ignored) {
                } finally {
                    try { Notify.scheduleNext(ctx.getApplicationContext()); }
                    catch (RuntimeException ignored) {}
                    pending.finish();
                }
            }
        }, "watch-check").start();
    }

    private void cancelNotification(Context ctx, Intent intent) {
        int id = intent.getIntExtra(Notify.EXTRA_NOTIF_ID, -1);
        if (id < 0) return;
        NotificationManager nm = (NotificationManager)
                ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(id);
    }
}
