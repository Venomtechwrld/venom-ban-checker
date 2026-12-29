package com.venombanchecker.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** JVM tests for Watch scheduling/decisions + Csv (no Android/network). */
public final class WatchTest {
    private static int passed = 0;
    private static final long H = Watch.HOUR;
    private static final long D = Watch.DAY;
    private static final long NOW = 1_800_000_000_000L;

    private static void ok(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
        System.out.println("ok - " + name);
    }

    public static void main(String[] args) {
        // Appeal outcome in future: exactly appealCreated + 6h.
        long appeal = NOW - 2 * H;
        ok(Watch.nextCheckAt(NOW, NOW, NOW, appeal, false, false, 0) == appeal + 6 * H,
                "appeal outcome future = appeal+6h");
        ok(!Watch.isOutcomeCheck(NOW, appeal, false), "not outcome before appeal+6h");

        // Appeal outcome already past: check soon (within 30 min), is outcome.
        long oldAppeal = NOW - 10 * H;
        long next = Watch.nextCheckAt(NOW, NOW, NOW, oldAppeal, false, false, 0);
        ok(next > NOW && next <= NOW + 30 * 60 * 1000L, "appeal outcome past = soon");
        ok(Watch.isOutcomeCheck(NOW, oldAppeal, false), "outcome when past appeal+6h");
        ok(!Watch.isOutcomeCheck(NOW, oldAppeal, true), "outcome done is not outcome again");

        // After outcome done, periodic 6h.
        ok(Watch.nextCheckAt(NOW, NOW - 8 * H, NOW, oldAppeal, true, false, 0) == NOW + 6 * H,
                "periodic 6h after outcome");

        // Periodic without appeal: lastChecked + 6h.
        ok(Watch.nextCheckAt(NOW, NOW - H, NOW - H, 0, false, false, 0) == NOW + 5 * H,
                "periodic from last checked");

        // Permanent: 14-day cadence.
        ok(Watch.nextCheckAt(NOW, NOW, NOW, 0, false, true, NOW) == NOW + 14 * D,
                "permanent 14d cadence");
        // Permanent near 60-day cap: final check at cap.
        long ban = NOW - 50 * D;
        ok(Watch.nextCheckAt(NOW, NOW, NOW, 0, false, true, ban) == ban + 60 * D,
                "permanent capped at 60d");
        // Permanent past cap: expired.
        ok(Watch.nextCheckAt(NOW, NOW - 70 * D, NOW - 70 * D, 0, false, true, NOW - 70 * D) == -1L,
                "permanent expired after 60d");
        ok(Watch.isPermanent("Permanent Ban") && !Watch.isPermanent("temporary"),
                "permanent detection");

        // Backoff.
        ok(Watch.backoffAt(NOW, Checker.ERR_RATE_LIMITED) == NOW + 2 * H, "rate-limit backoff 2h");
        ok(Watch.backoffAt(NOW, Checker.ERR_NETWORK) == NOW + 15 * 60 * 1000L,
                "network backoff 15m");
        ok(Watch.backoffAt(NOW, Checker.ERR_FAILED) == NOW + 30 * 60 * 1000L,
                "failed backoff 30m");
        ok(Watch.backoffAt(NOW, Checker.ERR_INVALID) == NOW + 6 * H,
                "invalid backoff 6h");
        // Server Retry-After wins, clamped to [5m, 6h].
        ok(Watch.backoffAt(NOW, Checker.ERR_RATE_LIMITED, 20 * 60 * 1000L)
                == NOW + 20 * 60 * 1000L, "retry-after honoured");
        ok(Watch.backoffAt(NOW, Checker.ERR_RATE_LIMITED, 1000L)
                == NOW + 5 * 60 * 1000L, "retry-after floor 5m");
        ok(Watch.backoffAt(NOW, Checker.ERR_RATE_LIMITED, 30 * D)
                == NOW + 6 * H, "retry-after cap 6h");

        // Pending-alert retry timing.
        ok(Watch.pendingAlarmAt(NOW, NOW - H, true) == NOW,
                "showable pending alert retries at once");
        ok(Watch.pendingAlarmAt(NOW, NOW, true) == NOW + 60 * 1000L,
                "just-failed pending alert floors at 60s");
        ok(Watch.pendingAlarmAt(NOW, NOW, false) == NOW + 15 * 60 * 1000L,
                "unshowable pending alert retries in 15m");
        ok(Watch.pendingAlarmAt(NOW, 0L, false) == NOW + 15 * 60 * 1000L,
                "unshowable pending alert without stamp retries in 15m");

        // Alarm combination: offline floor never delays a pending
        // alert; due-in-past fires in seconds, not a minute.
        ok(Watch.alarmAt(NOW, NOW - H, Long.MAX_VALUE, true)
                == NOW + Watch.MIN_ALARM_DELAY_MS, "due check fires soon");
        ok(Watch.alarmAt(NOW, NOW - H, Long.MAX_VALUE, false)
                == NOW + 15 * 60 * 1000L, "offline due check polls in 15m");
        ok(Watch.alarmAt(NOW, NOW - H, NOW + 60 * 1000L, false)
                == NOW + 60 * 1000L, "pending alert not delayed offline");
        ok(Watch.alarmAt(NOW, NOW + 6 * H, Long.MAX_VALUE, true)
                == NOW + 6 * H, "future outcome alarm exact time");
        ok(Watch.alarmAt(NOW, Long.MAX_VALUE, Long.MAX_VALUE, true)
                == Long.MAX_VALUE, "nothing due, no alarm");

        // Notification action request codes never collide with
        // notification ids or each other.
        int notifId = Watch.notificationId("+12025550123", 2);
        int recheckCode = Watch.actionRequestCode("+12025550123", 2, 1);
        int stopCode = Watch.actionRequestCode("+12025550123", 2, 2);
        ok(recheckCode != notifId && stopCode != notifId
                && recheckCode != stopCode, "action codes disjoint");
        ok(Watch.actionRequestCode("+12025550124", 2, 1) != recheckCode,
                "action codes differ per number");

        // Decisions.
        ok(Watch.decide("banned", "active", false, false) == Watch.NOTIFY_UNBANNED,
                "banned->active notifies unbanned");
        ok(Watch.decide("banned", "banned", false, false) == Watch.NOTIFY_NONE,
                "unchanged periodic silent");
        ok(Watch.decide("banned", "banned", true, false) == Watch.NOTIFY_STILL_BANNED,
                "outcome still banned notifies once");
        ok(Watch.decide("banned", "banned", true, true) == Watch.NOTIFY_NONE,
                "outcome still banned not repeated");
        ok(Watch.decide("banned", "blocked", false, false) == Watch.NOTIFY_CHANGED,
                "banned->blocked notifies change");
        ok(Watch.decide("banned", "active", true, false) == Watch.NOTIFY_UNBANNED,
                "outcome unbanned wins");

        // banInfo parsing (seconds + ms + numeric string).
        Map<String, Object> info = new HashMap<>();
        info.put("appealCreatedAt", (NOW - 2 * H) / 1000);
        info.put("banDate", String.valueOf((NOW - 3 * D) / 1000));
        info.put("banType", "permanent");
        ok(Watch.appealCreatedMs(info) == NOW - 2 * H, "appealCreated seconds parsed");
        ok(Watch.banDateMs(info) == NOW - 3 * D, "banDate string parsed");
        ok("permanent".equals(Watch.banType(info)), "banType parsed");
        ok(Watch.parseTimeMs("not-a-time") == 0L, "bad time ignored");

        // CSV escaping + build.
        ok("\"a,\"\"b\"\"\"".equals(Csv.escape("a,\"b\"")), "csv escape quotes/commas");
        ok("plain".equals(Csv.escape("plain")), "csv plain untouched");
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[]{"+12025550123", "United States", "Not Banned"});
        rows.add(new String[]{"+12025550124", "A, B", "Banned"});
        String csv = Csv.build(new String[]{"Phone", "Country", "Status"}, rows);
        ok(csv.startsWith("\uFEFFPhone,Country,Status\r\n"), "csv BOM + header");
        ok(csv.contains("\"A, B\""), "csv row quoting");
        ok(csv.split("\r\n").length == 3, "csv row count");

        // Favorites filter logic mirror (digits set membership).
        java.util.Set<String> favs = new java.util.HashSet<>(Arrays.asList("12025550123"));
        ok(favs.contains("+12025550123".replaceAll("[^0-9]", "")), "favorite digits match");
        ok(!favs.contains("12025550124"), "non-favorite excluded");

        System.out.println("ALL WATCH TESTS PASSED (" + passed + " checks)");
    }
}
