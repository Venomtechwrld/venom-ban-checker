package com.venombanchecker.app;

import java.util.List;

/** Pure CSV generation for history export (JVM-testable). */
final class Csv {
    private Csv() {}

    /**
     * Spreadsheet formula-injection guard: a cell starting with
     * =, @, or a sign followed by formula text is prefixed with an
     * apostrophe so Excel/Sheets show it as text. Plain phone
     * numbers (+234...) stay untouched.
     */
    static String guardFormula(String value) {
        if (value == null || value.isEmpty()) {
            return value == null ? "" : value;
        }
        String t = value;
        int i = 0;
        while (i < t.length() && (t.charAt(i) == ' ' || t.charAt(i) == '\t'
                || t.charAt(i) == '\r' || t.charAt(i) == '\n')) i++;
        if (i >= t.length()) return value;
        char c = t.charAt(i);
        boolean dangerous = c == '=' || c == '@' || c == '|';
        if ((c == '+' || c == '-') && i + 1 < t.length()) {
            char next = t.charAt(i + 1);
            boolean phoneLike = Character.isDigit(next)
                    && t.substring(i + 1).replaceAll("[^0-9]", "")
                            .length() >= 7
                    && t.substring(i + 1).matches("[0-9 ()\\-]+");
            dangerous = !phoneLike
                    && (Character.isLetter(next) || next == '='
                            || next == '(' || next == '@');
        }
        return dangerous ? "'" + value : value;
    }

    static String escape(String value) {
        if (value == null) return "";
        String guarded = guardFormula(value);
        boolean quote = guarded.contains(",") || guarded.contains("\"")
                || guarded.contains("\n") || guarded.contains("\r");
        String v = guarded.replace("\"", "\"\"");
        return quote ? "\"" + v + "\"" : v;
    }

    /**
     * Full CSV text with a UTF-8 BOM so spreadsheet apps read
     * non-Latin names and labels correctly.
     */
    static String build(String[] header, List<String[]> rows) {
        StringBuilder b = new StringBuilder();
        b.append('\uFEFF');
        appendRow(b, header);
        if (rows != null) {
            for (String[] row : rows) appendRow(b, row);
        }
        return b.toString();
    }

    private static void appendRow(StringBuilder b, String[] row) {
        if (row == null) return;
        for (int i = 0; i < row.length; i++) {
            if (i > 0) b.append(',');
            b.append(escape(row[i]));
        }
        b.append("\r\n");
    }

    /** ISO-8601 UTC instant for a checked-at time (CSV column). */
    static String isoUtc(long ms) {
        if (ms <= 0) return "";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(ms));
    }
}
