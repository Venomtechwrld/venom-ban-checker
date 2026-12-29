package com.venombanchecker.app;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Live community stats model. Parses both the v4 aggregate relay shape
 * and the full Mini App analytics shape (ranges 7/30/90, top checkers,
 * languages, countries, daily activity). Pure Java, JVM-testable.
 * Missing data stays absent — numbers are never invented.
 */
final class Stats {
    private Stats() {}

    static final class Range {
        int days;
        long dailyAverage = -1;
        /** Exact daily average with decimals, -1 when absent. */
        double dailyAverageExact = -1;
        List<Long> daily = new ArrayList<>();
        /** Local-date label per daily entry (yyyy-MM-dd), or nulls. */
        List<String> dailyDates = new ArrayList<>();
        /** True when topCheckers came from the overall list, not
         *  this range — the UI labels it overall, never as range. */
        boolean topCheckersOverall;
        String mostCountryCode;
        long mostCountryCount = -1;
        List<String[]> topCountries = new ArrayList<>(); // [code, count]
        List<String[]> topLanguages = new ArrayList<>(); // [code, count]
        List<String[]> topCheckers = new ArrayList<>();  // [name, checks]
    }

    static final class Model {
        long totalUsers = -1, totalChecks = -1, appDevices = -1, appChecks = -1;
        /** Bot/Mini App checks only; totalChecks is the overall
         *  figure (telegramChecks + appChecks when both known). */
        long telegramChecks = -1;
        /** Combined classification (saved + app), -1 when the
         *  payload does not establish the combined figure. A
         *  saved-only figure is never presented as combined. */
        long banned = -1, notBanned = -1, blocked = -1, failed = -1;
        long savedChecks = -1, savedBanned = -1, savedNotBanned = -1;
        long savedBlocked = -1, savedFailed = -1;
        long appBanned = -1, appNotBanned = -1;
        long appBlocked = -1, appFailed = -1;
        long checksToday = -1;
        /** When the stats data itself was generated (ms), -1 absent.
         *  The "updated" label shows this, not the fetch time. */
        long updatedAt = -1;
        java.util.Map<String, Long> sources = new java.util.LinkedHashMap<>();
        long sourcesSince = -1;
        java.util.Map<Integer, Range> ranges = new java.util.LinkedHashMap<>();
        boolean hasAnalytics() { return !ranges.isEmpty(); }
    }

    /**
     * First usable count among {@code keys}, else -1 (absent).
     * Negative, fractional and non-numeric values are not counts:
     * they are skipped rather than truncated or shown, so an
     * exact total is never invented from a malformed field.
     */
    static long num(Map<String, Object> m, String... keys) {
        if (m == null) return -1;
        for (String k : keys) {
            Long v = parseCount(m.get(k));
            if (v != null) return v.longValue();
        }
        return -1;
    }

    /** A non-negative integral count, or null when unusable. */
    static Long parseCount(Object v) {
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d) || d < 0
                    || d != Math.floor(d)
                    || d > (double) Long.MAX_VALUE) {
                return null;
            }
            return Long.valueOf(((Number) v).longValue());
        }
        if (v instanceof String) {
            String t = ((String) v).trim();
            try {
                long n = Long.parseLong(t);
                return n < 0 ? null : Long.valueOf(n);
            } catch (Exception ignored) {}
            try {
                double d = Double.parseDouble(t);
                if (!Double.isNaN(d) && !Double.isInfinite(d)
                        && d >= 0 && d == Math.floor(d)) {
                    return Long.valueOf((long) d);
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    static double numDouble(Map<String, Object> m, String... keys) {
        if (m == null) return -1;
        for (String k : keys) {
            Object v = m.get(k);
            double d = -1;
            if (v instanceof Number) {
                d = ((Number) v).doubleValue();
            } else if (v instanceof String) {
                try { d = Double.parseDouble(((String) v).trim()); }
                catch (Exception ignored) {}
            }
            if (!Double.isNaN(d) && !Double.isInfinite(d) && d >= 0) {
                return d;
            }
        }
        return -1;
    }

    /** Epoch seconds/ms or ISO text to ms, -1 when unusable. */
    static long timeMs(Object v) {
        if (v instanceof Number) {
            long n = ((Number) v).longValue();
            if (n <= 0) return -1;
            return n < 100000000000L ? n * 1000L : n;
        }
        if (v instanceof String) {
            String t = ((String) v).trim();
            try {
                long n = Long.parseLong(t);
                return n <= 0 ? -1 : (n < 100000000000L ? n * 1000L : n);
            } catch (Exception ignored) {}
            long parsed = BanData.parseIso(t);
            return parsed > 0 ? parsed : -1;
        }
        return -1;
    }

    /**
     * Checks today in the phone's local day: when daily entries
     * carry dates, the entry dated local today wins (0 when the
     * series ends before today — honest, not yesterday's number);
     * without dates the server's own today value stands.
     */
    /** Phone-local today as yyyy-MM-dd (daily entry date format). */
    static String localToday() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd",
                java.util.Locale.US).format(new java.util.Date());
    }

    private static boolean hasDailyDates(Range r) {
        if (r == null) return false;
        for (String d : r.dailyDates) {
            if (d != null && !d.isEmpty()) return true;
        }
        return false;
    }

    static long checksTodayLocal(Model m, String localToday) {
        if (m == null) return -1;
        Range r7 = m.ranges.get(7);
        if (r7 != null && localToday != null) {
            boolean dated = false;
            for (int i = 0; i < r7.dailyDates.size()
                    && i < r7.daily.size(); i++) {
                String d = r7.dailyDates.get(i);
                if (d != null && !d.isEmpty()) {
                    dated = true;
                    if (localToday.equals(d)) return r7.daily.get(i);
                }
            }
            if (dated) return 0;
        }
        return m.checksToday;
    }

    /** Donut centre total: every language, not just the shown top. */
    static long donutTotal(List<String[]> languages) {
        long total = 0;
        if (languages != null) {
            for (String[] row : languages) {
                if (row != null && row.length > 1) {
                    total += Math.max(0, asLong(row[1]));
                }
            }
        }
        return total;
    }

    /** Daily average text: one decimal when fractional. */
    static String fmtDailyAverage(double avg) {
        return fmtDailyAverage(avg, null);
    }

    static String fmtDailyAverage(double avg, String langCode) {
        if (avg < 0) return "\u2014";
        java.util.Locale locale = BanData.localeFor(langCode);
        if (Math.abs(avg - Math.round(avg)) < 0.05) {
            return java.text.NumberFormat.getIntegerInstance(
                    locale).format(Math.round(avg));
        }
        java.text.NumberFormat nf =
                java.text.NumberFormat.getNumberInstance(locale);
        nf.setMinimumFractionDigits(1);
        nf.setMaximumFractionDigits(1);
        return nf.format(avg);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> obj(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    /** Published combined figure, else saved + app, else absent. */
    private static long combined(long published, long saved, long app) {
        if (published >= 0) return published;
        if (saved >= 0 && app >= 0) return saved + app;
        return -1;
    }

    static Model parse(Map<String, Object> st) {
        Model m = new Model();
        if (st == null) return m;
        m.totalUsers = num(st, "totalUsers", "users");
        m.totalChecks = num(st, "totalChecks", "totalChecksOverall",
                "checks");
        m.telegramChecks = num(st, "telegramChecks");
        m.appDevices = num(st, "apkDevices", "appDevices",
                "totalDevices", "devices");
        m.appChecks = num(st, "apkChecks", "appChecks");
        // Overall total is exact only as published, or as the sum
        // of both published parts; one part alone is not overall.
        if (m.totalChecks < 0 && m.telegramChecks >= 0
                && m.appChecks >= 0) {
            m.totalChecks = m.telegramChecks + m.appChecks;
        }
        m.savedChecks = num(st, "savedChecks");
        m.savedBanned = num(st, "savedBanned");
        m.savedNotBanned = num(st, "savedNotBanned");
        m.savedBlocked = num(st, "savedBlocked");
        m.savedFailed = num(st, "savedFailed");
        m.appBanned = num(st, "apkBanned", "appBanned");
        m.appNotBanned = num(st, "apkNotBanned", "appNotBanned");
        m.appBlocked = num(st, "apkBlocked", "appBlocked");
        m.appFailed = num(st, "apkFailed", "appFailed");
        if (m.savedChecks < 0 && m.savedBanned >= 0
                && m.savedNotBanned >= 0 && m.savedBlocked >= 0
                && m.savedFailed >= 0) {
            m.savedChecks = m.savedBanned + m.savedNotBanned
                    + m.savedBlocked + m.savedFailed;
        }
        // Combined classification: as published, or saved + app
        // when both parts are known. Never saved alone — that
        // undercounts by every app check while looking combined.
        m.banned = combined(num(st, "banned", "totalBanned"),
                m.savedBanned, m.appBanned);
        m.notBanned = combined(num(st, "notBanned", "totalNotBanned"),
                m.savedNotBanned, m.appNotBanned);
        m.blocked = combined(num(st, "blocked", "totalBlocked"),
                m.savedBlocked, m.appBlocked);
        m.failed = combined(num(st, "failed", "totalFailed"),
                m.savedFailed, m.appFailed);
        m.checksToday = num(st, "checksToday", "todayChecks", "today");
        for (String k : new String[]{"updatedAt", "generatedAt",
                "publishedAt", "ts", "timestamp", "at"}) {
            long t = timeMs(st.get(k));
            if (t > 0) { m.updatedAt = t; break; }
        }
        Map<String, Object> src = obj(st.get("sources"));
        if (src != null) {
            for (String key : new String[]{"overall", "website", "app",
                    "miniapp", "private", "group", "guest", "inline",
                    "other_bot", "otherBot"}) {
                long v = num(src, key);
                String name = "otherBot".equals(key)
                        ? "other_bot" : key;
                // First spelling wins; a duplicate alias must not
                // overwrite the published figure.
                if (v >= 0 && !m.sources.containsKey(name)) {
                    m.sources.put(name, v);
                }
            }
            Object since = src.get("trackedSince");
            if (since == null) since = src.get("since");
            m.sourcesSince = timeMs(since);
        }
        if (!m.sources.containsKey("overall") && m.totalChecks >= 0) {
            m.sources.put("overall", m.totalChecks);
        }
        if (!m.sources.containsKey("app") && m.appChecks >= 0) {
            m.sources.put("app", m.appChecks);
        }

        // Ranges may live under ranges/analytics keyed by days, or as
        // range7/range30/range90, or a single flat analytics object.
        Map<String, Object> holder = obj(st.get("ranges"));
        if (holder == null) holder = obj(st.get("analytics"));
        for (int days : new int[]{7, 30, 90}) {
            Map<String, Object> r = null;
            if (holder != null) {
                r = obj(holder.get(String.valueOf(days)));
                if (r == null) r = obj(holder.get("d" + days));
            }
            if (r == null) r = obj(st.get("range" + days));
            if (r == null) r = obj(st.get("analytics" + days));
            if (r != null) m.ranges.put(days, parseRange(days, r));
        }
        if (m.ranges.isEmpty() && (st.containsKey("topChecker")
                || st.containsKey("topCheckers") || st.containsKey("dailyChecks")
                || st.containsKey("topCountries"))) {
            int days = (int) num(st, "rangeDays");
            if (days != 7 && days != 30 && days != 90) days = 7;
            m.ranges.put(days, parseRange(days, st));
        }
        List<String[]> globalCheckers = pairs(
                st.get("topChecker") != null ? st.get("topChecker")
                        : st.get("topCheckers"), "name", "username");
        if (!globalCheckers.isEmpty()) {
            for (Range r : m.ranges.values()) {
                if (r.topCheckers.isEmpty()) {
                    r.topCheckers = globalCheckers;
                    r.topCheckersOverall = true;
                }
            }
        }
        if (m.checksToday < 0) {
            Range r7 = m.ranges.get(7);
            // Undated series only: it is published ending today.
            // A dated series resolves by local date in
            // checksTodayLocal, so its last entry (which may be
            // yesterday in local time) is never claimed as today.
            if (r7 != null && !r7.daily.isEmpty()
                    && !hasDailyDates(r7)) {
                m.checksToday = r7.daily.get(r7.daily.size() - 1);
            }
        }
        return m;
    }

    static Range parseRange(int days, Map<String, Object> r) {
        Range out = new Range();
        out.days = days;
        out.dailyAverageExact = numDouble(r, "dailyAverageChecks",
                "dailyAverage", "avgPerDay", "avg");
        Object daily = r.get("dailyChecks");
        if (daily == null) daily = r.get("daily");
        if (daily instanceof List) {
            for (Object item : (List<?>) daily) {
                Long count = parseCount(item);
                if (count != null) {
                    out.daily.add(count);
                    out.dailyDates.add(null);
                    continue;
                }
                Map<String, Object> dm = obj(item);
                if (dm == null) continue;
                long c = num(dm, "count", "checks", "total");
                // No usable count: skip the entry rather than
                // invent a zero day. Remaining entries keep
                // their own dates.
                if (c < 0) continue;
                String date = null;
                for (String k : new String[]{"date", "day", "label"}) {
                    Object dv = dm.get(k);
                    if (dv instanceof String
                            && ((String) dv).matches(
                                    "\\d{4}-\\d{2}-\\d{2}.*")) {
                        date = ((String) dv).substring(0, 10);
                        break;
                    }
                }
                if (date == null) {
                    long t = timeMs(dm.get("ts"));
                    if (t <= 0) t = timeMs(dm.get("at"));
                    if (t > 0) {
                        date = new java.text.SimpleDateFormat(
                                "yyyy-MM-dd", java.util.Locale.US)
                                .format(new java.util.Date(t));
                    }
                }
                out.daily.add(c);
                out.dailyDates.add(date);
            }
        }
        // Compact shape: daily[i] is start + i days (UTC dates).
        // Without this the series looks undated and checks-today
        // falls back to the last entry, which is the publisher's
        // UTC today, not necessarily the phone's local today.
        String start = null;
        for (String k : new String[]{"start", "startDate", "from"}) {
            Object sv = r.get(k);
            if (sv instanceof String
                    && ((String) sv).matches("\\d{4}-\\d{2}-\\d{2}.*")) {
                start = ((String) sv).substring(0, 10);
                break;
            }
        }
        if (start != null) {
            for (int i = 0; i < out.dailyDates.size(); i++) {
                if (out.dailyDates.get(i) == null) {
                    out.dailyDates.set(i, addDays(start, i));
                }
            }
        }
        Object most = r.get("mostCheckedCountry");
        if (most == null) most = r.get("mc");
        if (most instanceof List) {
            List<?> pair = (List<?>) most;
            if (pair.size() >= 2 && pair.get(0) != null) {
                out.mostCountryCode = normalizeCountryCode(
                        String.valueOf(pair.get(0)));
                Long count = parseCount(pair.get(1));
                out.mostCountryCount = count == null ? -1 : count;
            }
            most = null;
        }
        if (most instanceof String) {
            out.mostCountryCode = normalizeCountryCode((String) most);
        } else {
            Map<String, Object> mm = obj(most);
            if (mm != null) {
                Object code = mm.get("code");
                if (code == null) code = mm.get("country");
                if (code != null) {
                    out.mostCountryCode = normalizeCountryCode(
                            String.valueOf(code));
                }
                out.mostCountryCount = num(mm, "count", "checks");
            }
        }
        out.topCountries = mergePairs(
                pairs(r.get("topCountries"), "code", "country"),
                true);
        if (out.topCountries.isEmpty()) {
            out.topCountries = mergePairs(
                    pairs(r.get("countries"), "code", "country"),
                    true);
        }
        out.topLanguages = mergePairs(
                pairs(r.get("topLanguages"), "code", "language"),
                false);
        if (out.topLanguages.isEmpty()) {
            out.topLanguages = mergePairs(
                    pairs(r.get("langs"), "code", "language"), false);
        }
        Object checkers = r.get("topCheckers");
        if (checkers == null) checkers = r.get("topChecker");
        // Checker names are not merged: two people can share a
        // display name, and their totals must stay separate.
        out.topCheckers = pairs(checkers, "name", "username");
        if (out.dailyAverageExact < 0 && days > 0
                && out.daily.size() >= days) {
            // Recompute only from a full window; a shorter series
            // does not establish the range average.
            long sum = 0;
            int from = out.daily.size() - days;
            for (int i = from; i < out.daily.size(); i++) {
                sum += out.daily.get(i);
            }
            out.dailyAverageExact = sum / (double) days;
        }
        out.dailyAverage = out.dailyAverageExact < 0 ? -1
                : Math.round(out.dailyAverageExact);
        if (!out.topCountries.isEmpty()) {
            if (out.mostCountryCode == null) {
                out.mostCountryCode = out.topCountries.get(0)[0];
                out.mostCountryCount = asLong(
                        out.topCountries.get(0)[1]);
            } else if (out.mostCountryCount < 0) {
                for (String[] row : out.topCountries) {
                    if (out.mostCountryCode.equals(row[0])) {
                        out.mostCountryCount = asLong(row[1]);
                        break;
                    }
                }
            }
        }
        return out;
    }

    /** yyyy-MM-dd plus {@code days}, in UTC so DST never shifts it. */
    private static String addDays(String date, int days) {
        try {
            java.text.SimpleDateFormat f =
                    new java.text.SimpleDateFormat("yyyy-MM-dd",
                            java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            f.setLenient(false);
            java.util.Calendar cal =
                    java.util.Calendar.getInstance(
                            java.util.TimeZone.getTimeZone("UTC"));
            cal.setTime(f.parse(date));
            cal.add(java.util.Calendar.DAY_OF_YEAR, days);
            return f.format(cal.getTime());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Canonical country code for a stats row: known ISO (UK -> GB)
     * when recognized, otherwise the reported code upper-cased so
     * its count is kept and the row can be shown as unknown
     * instead of as some other country. Null when blank.
     */
    private static String normalizeCountryCode(String code) {
        if (code == null) return null;
        String trimmed = code.trim();
        if (trimmed.isEmpty()) return null;
        String known = Countries.normalizeIso(trimmed);
        return known != null ? known
                : trimmed.toUpperCase(java.util.Locale.US);
    }

    /**
     * Merge duplicate country/language rows (same code reported
     * twice, or in two cases) by summing, then rank by count
     * descending, stable for ties. Totals are preserved exactly;
     * only the classification is cleaned.
     */
    private static List<String[]> mergePairs(List<String[]> rows,
                                             boolean country) {
        java.util.Map<String, Long> byCode =
                new java.util.LinkedHashMap<>();
        for (String[] row : rows) {
            String code = country
                    ? normalizeCountryCode(row[0])
                    : row[0].trim().toLowerCase(java.util.Locale.ROOT);
            if (code == null || code.isEmpty()) continue;
            Long count = byCode.get(code);
            byCode.put(code, (count == null ? 0L : count)
                    + asLong(row[1]));
        }
        List<String[]> out = new ArrayList<>();
        for (java.util.Map.Entry<String, Long> e
                : byCode.entrySet()) {
            out.add(new String[]{e.getKey(),
                    String.valueOf(e.getValue())});
        }
        java.util.Collections.sort(out,
                new java.util.Comparator<String[]>() {
                    @Override public int compare(String[] a,
                                                 String[] b) {
                        long av = asLong(a[1]);
                        long bv = asLong(b[1]);
                        return av > bv ? -1 : (av < bv ? 1 : 0);
                    }
                });
        return out;
    }

    /**
     * [[label,count],...] or [{labelKey:..,count/checks:..},...]
     * -> rows. Rows with a blank label or an unusable/negative
     * count are dropped rather than shown with an invented zero.
     */
    static List<String[]> pairs(Object v, String... labelKeys) {
        List<String[]> out = new ArrayList<>();
        if (!(v instanceof List)) return out;
        for (Object item : (List<?>) v) {
            if (item instanceof List) {
                List<?> pair = (List<?>) item;
                if (pair.size() < 2 || pair.get(0) == null) continue;
                String label = String.valueOf(pair.get(0)).trim();
                Long count = parseCount(pair.get(1));
                if (!label.isEmpty() && count != null) {
                    out.add(new String[]{label,
                            String.valueOf(count)});
                }
            } else {
                Map<String, Object> mm = obj(item);
                if (mm == null) continue;
                String label = null;
                for (String k : labelKeys) {
                    if (mm.get(k) != null) {
                        label = String.valueOf(mm.get(k)).trim();
                        break;
                    }
                }
                long count = num(mm, "count", "checks", "total");
                if (label != null && !label.isEmpty() && count >= 0) {
                    out.add(new String[]{label,
                            String.valueOf(count)});
                }
            }
        }
        return out;
    }

    private static long asLong(Object v) {
        Long count = parseCount(v);
        return count == null ? 0L : count.longValue();
    }
}
