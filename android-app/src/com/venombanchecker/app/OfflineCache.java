package com.venombanchecker.app;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure helpers (JVM-tested): legacy queued-check migration and
 * watch-all-banned selection. The app is online-only now: new
 * checks are never queued and no cached result/stats are shown.
 */
final class OfflineCache {
    private OfflineCache() {}

    private static String digitsOnly(String value) {
        return value == null ? "" : value.replaceAll("[^0-9]", "");
    }

    /**
     * Sanitize a legacy queued-checks list from older builds:
     * deduped international digits, capped. These run once when
     * back online (migration), then the queue stays empty — new
     * checks are never queued (online-only).
     */
    static List<String> legacyQueue(List<String> queue) {
        List<String> out = new ArrayList<>();
        if (queue != null) {
            for (String q : queue) {
                String d = digitsOnly(q);
                if (!d.isEmpty() && !out.contains(d) && out.size() < 50) {
                    out.add(d);
                }
            }
        }
        return out;
    }

    /** Legacy queue after one number finished. */
    static List<String> legacyDequeue(List<String> queue, String digits) {
        List<String> out = new ArrayList<>();
        String done = digitsOnly(digits);
        for (String d : legacyQueue(queue)) {
            if (!d.equals(done)) out.add(d);
        }
        return out;
    }

    /**
     * Watch-all-banned selection (bulk results): the banned numbers
     * not already watched, deduped, capped by the remaining watch
     * slots. Rows are [phone, status]; alreadyWatched holds digits.
     * Returns digits to watch, in result order.
     */
    static List<String> watchAllSelection(List<String[]> rows,
                                          java.util.Set<String> alreadyWatched,
                                          int slotsLeft) {
        List<String> out = new ArrayList<>();
        if (rows == null || slotsLeft <= 0) return out;
        for (String[] row : rows) {
            if (out.size() >= slotsLeft) break;
            if (row == null || row.length < 2) continue;
            if (!"banned".equals(row[1])) continue;
            String d = digitsOnly(row[0]);
            if (d.isEmpty() || out.contains(d)) continue;
            if (alreadyWatched != null && alreadyWatched.contains(d)) continue;
            out.add(d);
        }
        return out;
    }

    /** How many banned bulk results could be watched right now. */
    static int watchAllCount(List<String[]> rows,
                             java.util.Set<String> alreadyWatched,
                             int slotsLeft) {
        return watchAllSelection(rows, alreadyWatched, slotsLeft).size();
    }
}
