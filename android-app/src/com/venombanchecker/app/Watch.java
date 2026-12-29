package com.venombanchecker.app;

import java.util.Locale;
import java.util.Map;

/**
 * Pure watch-scheduling and notification-decision logic (no Android,
 * JVM-testable). Timing follows the owner's model, kept quiet in the UI:
 * appeal outcome check at appealCreated + 6h, permanent bans every
 * 14 days up to 60 days, otherwise every 6 hours.
 */
final class Watch {
    static final long HOUR = 60L * 60L * 1000L;
    static final long DAY = 24L * HOUR;
    static final int MAX_WATCHES = 20;

    static final int NOTIFY_NONE = 0;
    static final int NOTIFY_UNBANNED = 1;
    static final int NOTIFY_STILL_BANNED = 2;
    static final int NOTIFY_CHANGED = 3;

    private Watch() {}

    static boolean isPermanent(String banType) {
        return banType != null && banType.toLowerCase(Locale.ENGLISH).contains("permanent");
    }

    /** Parse a banInfo timestamp value (seconds or ms, number or numeric string). */
    static long parseTimeMs(Object value) {
        if (value == null) return 0L;
        long n;
        if (value instanceof Number) {
            n = ((Number) value).longValue();
        } else {
            String s = String.valueOf(value).trim();
            if (!s.matches("\\d{9,13}")) return 0L;
            try { n = Long.parseLong(s); } catch (NumberFormatException e) { return 0L; }
        }
        if (n <= 0) return 0L;
        return n < 100000000000L ? n * 1000L : n;
    }

    static long appealCreatedMs(Map<String, Object> banInfo) {
        if (banInfo == null) return 0L;
        long t = parseTimeMs(banInfo.get("appealCreatedAt"));
        if (t == 0L) t = parseTimeMs(banInfo.get("appealCreated"));
        return t;
    }

    static long banDateMs(Map<String, Object> banInfo) {
        if (banInfo == null) return 0L;
        return parseTimeMs(banInfo.get("banDate"));
    }

    static String banType(Map<String, Object> banInfo) {
        if (banInfo == null) return null;
        Object v = banInfo.get("banType");
        return v == null ? null : String.valueOf(v);
    }

    /**
     * Next recheck time, or -1 when the watch has expired (permanent ban
     * watched for the full 60 days) and should be stopped.
     */
    static long nextCheckAt(long now, long watchStart, long lastChecked,
                            long appealCreated, boolean outcomeDone,
                            boolean permanent, long banDate) {
        // Appeal outcome check first: appealCreated + 6h.
        if (appealCreated > 0 && !outcomeDone) {
            long outcome = appealCreated + 6L * HOUR;
            if (outcome > now) return outcome;
            // Outcome time already passed: check soon (within 30 minutes).
            return now + 5L * 60L * 1000L;
        }
        if (permanent) {
            long anchor = banDate > 0 ? banDate : watchStart;
            long end = anchor + 60L * DAY;
            if (now >= end) return -1L;
            long base = Math.max(lastChecked, watchStart);
            long next = base + 14L * DAY;
            if (next <= end) return Math.max(next, now + 5L * 60L * 1000L);
            return end;
        }
        long next = Math.max(lastChecked, watchStart) + 6L * HOUR;
        return Math.max(next, now + 5L * 60L * 1000L);
    }

    /** True when this check is the appeal outcome check. */
    static boolean isOutcomeCheck(long now, long appealCreated, boolean outcomeDone) {
        return appealCreated > 0 && !outcomeDone && now >= appealCreated + 6L * HOUR;
    }

    /**
     * Backoff after a failed background check. A server Retry-After
     * (retryAfterMs &gt; 0) wins over the guess, clamped so a hostile or
     * broken value can neither hammer the service nor strand an appeal
     * outcome check for days. Transient network failures retry soon
     * enough that an outcome alert is minutes late, not an hour.
     */
    static long backoffAt(long now, int errorCode, long retryAfterMs) {
        if (retryAfterMs > 0) {
            long wait = Math.max(5L * 60L * 1000L,
                    Math.min(retryAfterMs, 6L * HOUR));
            return now + wait;
        }
        if (errorCode == Checker.ERR_RATE_LIMITED) return now + 2L * HOUR;
        if (errorCode == Checker.ERR_NETWORK) {
            return now + 15L * 60L * 1000L;
        }
        if (errorCode == Checker.ERR_INVALID) return now + 6L * HOUR;
        if (errorCode == Checker.ERR_FAILED) return now + 30L * 60L * 1000L;
        return now + HOUR;
    }

    static long backoffAt(long now, int errorCode) {
        return backoffAt(now, errorCode, 0L);
    }

    /**
     * Decide notification + history behaviour for a background recheck.
     * Returns NOTIFY_*; caller saves history unless NOTIFY_NONE, and
     * removes the watch on NOTIFY_UNBANNED.
     */
    static int decide(String oldStatus, String newStatus,
                      boolean outcomeCheck, boolean outcomeNotified) {
        if (newStatus == null || "unknown".equals(newStatus)) {
            return NOTIFY_NONE; // unknown never ends or alerts a watch
        }
        if (("banned".equals(oldStatus) || "blocked".equals(oldStatus)
                || "unknown".equals(oldStatus))
                && "active".equals(newStatus)) {
            return NOTIFY_UNBANNED;
        }
        if (outcomeCheck && "banned".equals(newStatus) && !outcomeNotified) {
            return NOTIFY_STILL_BANNED;
        }
        if (oldStatus != null && !oldStatus.equals(newStatus)) {
            return NOTIFY_CHANGED;
        }
        return NOTIFY_NONE;
    }

    /** Terminal end state: unbanned, or blocked after banned (official). */
    static boolean isTerminal(String oldStatus, String newStatus) {
        if ("active".equals(newStatus)) return true;
        return "banned".equals(oldStatus) && "blocked".equals(newStatus);
    }

    /** Stable notification id per number+kind (no %1000 collisions). */
    static int notificationId(String phone, int kind) {
        String d = phone == null ? "" : phone.replaceAll("[^0-9]", "");
        int h = 0;
        for (int i = 0; i < d.length(); i++) h = h * 31 + (d.charAt(i) - '0' + 1);
        return 100000 + (Math.abs(h) % 800000) * 4 + (kind & 3);
    }

    /** Stored pending-alert kind, falling back to status inference
     *  for watches saved before the kind was stored. */
    static int pendingKind(int storedKind, String status) {
        if (storedKind == NOTIFY_UNBANNED
                || storedKind == NOTIFY_STILL_BANNED
                || storedKind == NOTIFY_CHANGED) return storedKind;
        return "active".equals(status) ? NOTIFY_UNBANNED
                : NOTIFY_STILL_BANNED;
    }

    /** Earliest alarm time including terminal pending alerts. */
    static long earliestAlarm(long now, long nextCheck,
                              boolean pendingAlert, long earliestSoFar) {
        long earliest = earliestSoFar;
        if (pendingAlert) {
            earliest = Math.min(earliest, now + PENDING_RETRY_MS);
        }
        if (nextCheck > 0) earliest = Math.min(earliest, nextCheck);
        return earliest;
    }

    // Retry spacing. A pending alert that can be shown is retried
    // almost at once (the 60s floor only stops a tight alarm loop
    // when posting keeps failing); one that cannot be shown yet
    // (permission/channel/settings off) is retried every 15 minutes
    // and immediately when the app next opens. Offline due checks
    // poll every 15 minutes: there is no manifest connectivity
    // broadcast on modern Android, so this alarm is how a closed app
    // notices the connection coming back.
    static final long PENDING_RETRY_MS = 15L * 60L * 1000L;
    static final long OFFLINE_RETRY_MS = 15L * 60L * 1000L;
    static final long MIN_ALARM_DELAY_MS = 5_000L;

    /**
     * When to retry a pending alert. pendingAlertAt is the last
     * attempt time (stamped by Notify on every failed/blocked try).
     */
    static long pendingAlarmAt(long now, long pendingAlertAt,
                               boolean showable) {
        if (showable) {
            return pendingAlertAt > 0
                    ? Math.max(now, pendingAlertAt + 60_000L) : now;
        }
        long base = pendingAlertAt > 0 ? pendingAlertAt : now;
        return Math.max(now + 60_000L, base + PENDING_RETRY_MS);
    }

    /**
     * Combine the earliest due check and earliest pending-alert retry
     * into one alarm time. Only the check needs the network, so the
     * offline floor never delays a pending alert. Returns
     * Long.MAX_VALUE when there is nothing to wake for. A due time in
     * the past fires after MIN_ALARM_DELAY_MS, not a minute later.
     */
    static long alarmAt(long now, long earliestCheck,
                        long earliestPending, boolean online) {
        long when = earliestPending;
        if (earliestCheck != Long.MAX_VALUE) {
            long checkWhen = online ? earliestCheck
                    : Math.max(earliestCheck, now + OFFLINE_RETRY_MS);
            when = Math.min(when, checkWhen);
        }
        if (when == Long.MAX_VALUE) return when;
        return Math.max(when, now + MIN_ALARM_DELAY_MS);
    }

    /**
     * PendingIntent request code for a notification action. Kept in
     * ranges disjoint from notificationId (100000..3300000) so an
     * action for one number can never collide with another number's
     * notification or action; Notify also puts the number in the
     * intent data URI, which PendingIntent identity does compare
     * (extras are ignored by Intent.filterEquals).
     */
    static int actionRequestCode(String phone, int kind, int action) {
        int id = notificationId(phone, kind);
        return 10_000_000 + (action & 3) * 4_000_000 + id;
    }

    /** Alert may be consumed only when it can actually be shown. */
    static boolean canConsumeAlert(boolean notificationsOn,
                                   boolean permissionGranted,
                                   boolean channelEnabled) {
        return notificationsOn && permissionGranted && channelEnabled;
    }
}
