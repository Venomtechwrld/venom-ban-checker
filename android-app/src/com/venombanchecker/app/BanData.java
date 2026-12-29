package com.venombanchecker.app;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Full ban-source data presentation. Every genuine scalar field the
 * checker source returns is kept and shown in table form; only
 * credential-like keys (tokens/secrets) are withheld. Times are always
 * converted to readable local date/time — never raw epoch values.
 * Pure Java so it is unit-testable on the JVM.
 */
final class BanData {
    private BanData() {}

    /** Known banInfo keys in display order, with English labels. */
    static final String[][] KNOWN = {
            {"banType", "Ban Type"},
            {"violationType", "Violation Type"},
            {"violationReason", "Violation Reason"},
            {"banDate", "Banned On"},
            {"canAppeal", "Can Appeal"},
            {"appealStatus", "Appeal Status"},
            {"appealCreatedAt", "Appeal Created"},
    };

    /** Fields that tell the user nothing: never shown. */
    static boolean meaningless(String key) {
        return "valid".equals(key) || "type".equals(key)
                || "callingCode".equals(key)
                || "checkedAt".equals(key)
                || "checked_at".equals(key);
    }

    private static boolean sensitive(String key) {
        return Json.sensitiveKey(key);
    }

    private static boolean isTimeKey(String key) {
        String k = key.toLowerCase(Locale.ROOT);
        return k.contains("date") || k.contains("time") || k.endsWith("at")
                || k.contains("created") || k.contains("updated")
                || k.contains("expires") || k.contains("expiry")
                || k.contains("until") || k.contains("since");
    }

    /** Epoch seconds/ms (number or numeric string) to ms, else 0. */
    static long epochMs(Object value) {
        long n = 0;
        if (value instanceof Number) n = ((Number) value).longValue();
        else if (value instanceof String) {
            String s = ((String) value).trim();
            if (s.matches("\\d{9,13}")) {
                try { n = Long.parseLong(s); } catch (Exception ignored) { return 0; }
            } else return 0;
        } else return 0;
        if (n <= 0) return 0;
        return n < 100000000000L ? n * 1000L : n;
    }

    static String fmtDateTime(long ms) {
        return fmt(ms, "EEE, d MMM yyyy · h:mm a", null);
    }

    static String fmtDateTime(long ms, String langCode) {
        return fmt(ms, "EEE, d MMM yyyy · h:mm a", langCode);
    }

    static String fmtDate(long ms) {
        return fmt(ms, "EEE, d MMM yyyy", null);
    }

    static String fmtDate(long ms, String langCode) {
        return fmt(ms, "EEE, d MMM yyyy", langCode);
    }

    /** App-language locale with Western (Latin) digits always. */
    static Locale localeFor(String langCode) {
        String code = langCode == null || langCode.trim().isEmpty()
                ? Locale.getDefault().getLanguage()
                : langCode.trim().toLowerCase(Locale.ROOT);
        int cut = code.length();
        int dash = code.indexOf('-');
        int under = code.indexOf('_');
        if (dash >= 0) cut = Math.min(cut, dash);
        if (under >= 0) cut = Math.min(cut, under);
        code = code.substring(0, cut);
        try {
            return new Locale.Builder().setLanguage(code)
                    .setExtension('u', "nu-latn").build();
        } catch (Exception e) {
            return Locale.US;
        }
    }

    private static String fmt(long ms, String pattern, String langCode) {
        if (ms <= 0) return "";
        SimpleDateFormat f = new SimpleDateFormat(pattern,
                localeFor(langCode));
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(ms));
    }

    /** Human-readable value for any source field. Null = do not show. */
    static String formatValue(String key, Object value) {
        if (value == null) return null;
        if (value instanceof Boolean) return (Boolean) value ? "Yes" : "No";
        if (value instanceof Map || value instanceof List) {
            // Nested appeal object: surface its created time readably.
            if (value instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) value;
                for (String k : new String[]{"createdAt", "created_at", "created", "time", "status"}) {
                    if (m.containsKey(k)) {
                        String v = formatValue(k, m.get(k));
                        if (v != null && !v.isEmpty()) return v;
                    }
                }
            }
            return null;
        }
        long ms = epochMs(value);
        if (ms > 0 && isTimeKey(key)) {
            // Ban date keeps date+time together once, readable.
            return fmtDateTime(ms);
        }
        String s = String.valueOf(value).trim();
        if (s.isEmpty() || "null".equalsIgnoreCase(s)
                || "0".equals(s) || "0.0".equals(s)) return null;
        // ISO timestamps from the source become readable local time.
        if (isTimeKey(key) && s.matches("\\d{4}-\\d{2}-\\d{2}[T ].*")) {
            long parsed = parseIso(s);
            if (parsed > 0) return fmtDateTime(parsed);
        }
        if ("banType".equals(key) || "appealStatus".equals(key)
                || "violationType".equals(key) || "status".equals(key)) {
            return humanize(s);
        }
        return s;
    }

    static long parseIso(String s) {
        String[] patterns = {
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd"};
        for (String pattern : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
                if (pattern.endsWith("'Z'")) f.setTimeZone(TimeZone.getTimeZone("UTC"));
                Date d = f.parse(s);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    static String humanize(String s) {
        String cleaned = s.replaceAll("[_-]+", " ").replaceAll("\\s+", " ").trim();
        if (cleaned.isEmpty()) return cleaned;
        StringBuilder b = new StringBuilder();
        for (String word : cleaned.split(" ")) {
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(word.charAt(0)));
            if (word.length() > 1) b.append(word.substring(1).toLowerCase(Locale.ENGLISH));
        }
        return b.toString();
    }

    /** I18n key for an extra ban-source field, or null. */
    static String extraLabelKey(String key) {
        if (key == null) return null;
        switch (key) {
            case "valid": return "field_valid";
            case "callingCode": return "field_calling_code";
            case "type": return "field_number_type";
            case "carrier": return "field_carrier";
            case "region": return "field_region";
            case "timezone": return "field_timezone";
            case "lineType": return "field_line_type";
            case "isWhatsApp": return "field_is_whatsapp";
            case "registered": return "field_registered";
            case "profileName": return "field_profile_name";
            case "about": return "field_about";
            case "lastSeen": return "field_last_seen";
            case "reviewState": return "field_review_state";
            case "reviewStatus": return "field_review_status";
            case "expiresAt": return "field_expires_at";
            case "until": return "field_until";
            default: return null;
        }
    }

    /** "appealCreatedAt" -> "Appeal Created At", "country_code" -> "Country Code". */
    static String labelFor(String key) {
        for (String[] row : KNOWN) if (row[0].equals(key)) return row[1];
        if ("valid".equals(key)) return "Valid Number";
        if ("callingCode".equals(key)) return "Calling Code";
        if ("type".equals(key)) return "Number Type";
        String spaced = key.replaceAll("([a-z0-9])([A-Z])", "$1 $2")
                .replaceAll("[_-]+", " ").trim();
        return humanize(spaced);
    }

    /**
     * Ordered table rows [key, label, value] for every genuine field in
     * banInfo: known fields first in fixed order, then any extra source
     * fields alphabetically. banDate+banTime merge into one Banned On
     * row (no duplicate times). appealCreated alias folds into
     * appealCreatedAt.
     */
    static List<String[]> rows(Map<String, Object> info) {
        List<String[]> out = new ArrayList<>();
        if (info == null || info.isEmpty()) return out;
        Map<String, Object> work = new LinkedHashMap<>(info);
        if (!work.containsKey("appealCreatedAt")) {
            for (String alias : new String[]{"appealCreated", "appealTime",
                    "appealTokenCreatedAt"}) {
                if (work.containsKey(alias)) {
                    work.put("appealCreatedAt", work.get(alias));
                    break;
                }
            }
        }
        work.remove("appealCreated");
        work.remove("appealTime");
        work.remove("appealTokenCreatedAt");

        java.util.Set<String> shown = new java.util.HashSet<>();
        for (String[] known : KNOWN) {
            String key = known[0];
            if (!work.containsKey(key)) continue;
            String value;
            if ("banDate".equals(key)) {
                value = bannedOn(work);
            } else {
                value = formatValue(key, work.get(key));
            }
            if (value != null && !value.isEmpty()) {
                out.add(new String[]{key, known[1], value});
                shown.add(key);
            }
        }
        shown.add("banTime"); // merged into Banned On, never a second row
        List<String> extra = new ArrayList<>();
        for (String key : work.keySet()) {
            if (!shown.contains(key) && !sensitive(key)
                    && !meaningless(key)
                    && (Checker.EXTRA_ALLOW.contains(key)
                            || Checker.BANINFO_ALLOW.contains(key))) {
                extra.add(key);
            }
        }
        java.util.Collections.sort(extra);
        for (String key : extra) {
            String value = formatValue(key, work.get(key));
            if (value != null && !value.isEmpty()) {
                out.add(new String[]{key, labelFor(key), value});
            }
        }
        return out;
    }

    /** Banned On: one readable date+time, merging banDate and banTime. */
    static String bannedOn(Map<String, Object> info) {
        Object date = info.get("banDate");
        Object time = info.get("banTime");
        long ms = epochMs(date);
        if (ms <= 0 && date instanceof String) ms = parseIso((String) date);
        String dateText = ms > 0 ? fmtDateTime(ms) : formatValue("banDate", date);
        if (dateText == null || dateText.isEmpty()) {
            long tms = epochMs(time);
            return tms > 0 ? fmtDateTime(tms) : formatValue("banTime", time);
        }
        if (time == null) return dateText;
        long tms = epochMs(time);
        if (tms > 0) {
            // Same instant already inside banDate: show once.
            if (ms > 0 && Math.abs(tms - ms) < 60000L) return dateText;
            return dateText + " · " + fmt(tms, "h:mm a", null);
        }
        String timeText = String.valueOf(time).trim();
        if (timeText.isEmpty() || dateText.contains(timeText)) return dateText;
        return dateText + " · " + timeText;
    }
}
