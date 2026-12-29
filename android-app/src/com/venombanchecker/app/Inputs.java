package com.venombanchecker.app;

/**
 * Pure input-cleaning rules (no Android deps, JVM-tested).
 *
 * Owner rules (2026-12-22): phone fields accept numbers only — letters
 * can never be typed or pasted in; spaces/dashes/parentheses pasted
 * with a number are cleaned away. A single leading "+" is kept so a
 * full international number still auto-detects its country. The
 * name/username is one straight line, 1–75 characters.
 *
 * The filter* methods mirror android.text.InputFilter: given the text
 * being inserted (typed or pasted), the current field content and the
 * range being replaced, they return the text that may be inserted.
 */
final class Inputs {
    private Inputs() {}

    static final int NAME_MAX = 75;
    /** E.164 maximum: 15 digits for a full international number. */
    static final int PHONE_MAX_DIGITS = 15;
    /** Generous cap for bulk paste (20 numbers + separators). */
    static final int BULK_MAX_CHARS = 2000;

    // ---------- phone (single number) ----------

    static String filterPhoneInsert(CharSequence source, CharSequence dest,
                                    int dstart, int dend) {
        if (source == null) return "";
        String before = dest == null ? "" : dest.subSequence(0, clamp(dstart, dest)).toString();
        String after = dest == null ? "" : dest.subSequence(clamp(dend, dest), dest.length()).toString();
        int existingDigits = countDigits(before) + countDigits(after);
        boolean atStart = before.length() == 0;
        boolean destHasPlus = (before + after).indexOf('+') >= 0;

        StringBuilder out = new StringBuilder();
        int digits = existingDigits;
        boolean seenDigitInSource = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c >= '0' && c <= '9') {
                if (digits >= PHONE_MAX_DIGITS) continue;
                out.append(c);
                digits++;
                seenDigitInSource = true;
            } else if (c == '+' && atStart && !destHasPlus && !seenDigitInSource
                    && out.length() == 0) {
                out.append('+');
            }
            // Everything else (letters, spaces, dashes, parentheses,
            // dots, slashes…) is dropped, never inserted.
        }
        String cleaned = out.toString();
        // Pasted "0044…" international prefix becomes "+44…" so the
        // 15-digit cap never eats real digits and country detection
        // in normalizeNumber keeps working.
        if (atStart && !destHasPlus && cleaned.startsWith("00") && cleaned.length() > 2) {
            cleaned = "+" + cleaned.substring(2);
        }
        return cleaned;
    }

    /** Clean a whole clipboard value for the single-number field. */
    static String cleanPhonePaste(String raw) {
        if (raw == null) return "";
        return filterPhoneInsert(raw, "", 0, 0);
    }

    // ---------- digits only (history search etc.) ----------

    static String filterDigitsInsert(CharSequence source, CharSequence dest,
                                     int dstart, int dend) {
        if (source == null) return "";
        String before = dest == null ? "" : dest.subSequence(0, clamp(dstart, dest)).toString();
        String after = dest == null ? "" : dest.subSequence(clamp(dend, dest), dest.length()).toString();
        int digits = countDigits(before) + countDigits(after);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c >= '0' && c <= '9' && digits < PHONE_MAX_DIGITS) {
                out.append(c);
                digits++;
            }
        }
        return out.toString();
    }

    // ---------- bulk numbers ----------

    static String filterBulkInsert(CharSequence source, CharSequence dest,
                                   int dstart, int dend) {
        if (source == null) return "";
        String before = dest == null ? "" : dest.subSequence(0, clamp(dstart, dest)).toString();
        String after = dest == null ? "" : dest.subSequence(clamp(dend, dest), dest.length()).toString();
        int room = BULK_MAX_CHARS - (before.length() + after.length());
        if (room <= 0) return "";
        // A "+" is only kept at the start of a number token: at the
        // very start, or right after a separator.
        char prev = before.length() == 0 ? '\n' : before.charAt(before.length() - 1);
        StringBuilder out = new StringBuilder();
        boolean inExtension = false;
        for (int i = 0; i < source.length() && out.length() < room; i++) {
            char c = source.charAt(i);
            if (c == '\n' || c == ',' || c == ';') inExtension = false;
            if (inExtension) {
                if (c == '\n' || c == ',' || c == ';') { out.append(c); prev = c; }
                continue;
            }
            // "ext 123" / "x123" after digits: extension, never merged.
            if ((c == 'x' || c == 'X') && prev >= '0' && prev <= '9') {
                inExtension = true;
                continue;
            }
            if ((c == 'e' || c == 'E') && i + 2 < source.length()
                    && Character.toLowerCase(source.charAt(i + 1)) == 'x'
                    && Character.toLowerCase(source.charAt(i + 2)) == 't') {
                inExtension = true;
                i += 2;
                continue;
            }
            if (c == '\r') continue; // \r\n becomes \n
            if (c == '\t') c = ' ';
            if ((c >= '0' && c <= '9') || c == '\n' || c == ',' || c == ';' || c == ' ') {
                out.append(c);
                prev = c;
            } else if (c == '+' && (prev == '\n' || prev == ',' || prev == ';' || prev == ' ')) {
                out.append(c);
                prev = c;
            }
            // Letters and every other character are dropped.
        }
        return out.toString();
    }

    /** Clean a whole clipboard value for the bulk field. */
    static String cleanBulkPaste(String raw) {
        if (raw == null) return "";
        return filterBulkInsert(raw, "", 0, 0);
    }

    // ---------- name / username (one line, 1–75) ----------

    static String filterNameInsert(CharSequence source, CharSequence dest,
                                   int dstart, int dend) {
        if (source == null) return "";
        int existing = dest == null ? 0
                : dest.length() - (clamp(dend, dest) - clamp(dstart, dest));
        int room = NAME_MAX - existing;
        if (room <= 0) return "";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < source.length() && out.length() < room; i++) {
            char c = source.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') c = ' '; // one straight line
            if (c < 0x20 || c == 0x7F) continue; // no control characters
            out.append(c);
        }
        return out.toString();
    }

    /** Clean a name for saving: one line, trimmed, max 75. */
    static String cleanName(String raw) {
        if (raw == null) return "";
        String oneLine = filterNameInsert(raw, "", 0, 0);
        // Collapse the spaces left where newlines were, then trim.
        String collapsed = oneLine.replaceAll(" +", " ").trim();
        return collapsed.length() > NAME_MAX
                ? collapsed.substring(0, NAME_MAX).trim() : collapsed;
    }

    /** Display form of a stored name (older names may exceed 75). */
    static String displayName(String stored) {
        return cleanName(stored);
    }

    static boolean isValidName(String raw) {
        String cleaned = cleanName(raw);
        return cleaned.length() >= 1 && cleaned.length() <= NAME_MAX;
    }

    /** Clearing the profile name is allowed (empty = no name). */
    static boolean isValidNameOrClear(String raw) {
        String cleaned = cleanName(raw);
        return cleaned.length() <= NAME_MAX;
    }

    /**
     * Bulk remainder kept in the box when a run stops: tokens from
     * {@code fromIndex} (including invalid ones) plus any text the
     * user already had waiting (the over-limit remainder).
     */
    static String bulkRemainder(java.util.List<String> tokens,
                                int fromIndex, String existing) {
        StringBuilder kept = new StringBuilder();
        if (tokens != null) {
            for (int i = Math.max(0, fromIndex); i < tokens.size(); i++) {
                String tok = tokens.get(i);
                if (tok == null || tok.trim().isEmpty()) continue;
                if (kept.length() > 0) kept.append('\n');
                kept.append(tok.trim());
            }
        }
        String rest = existing == null ? "" : existing.trim();
        if (!rest.isEmpty()) {
            if (kept.length() > 0) kept.append('\n');
            kept.append(rest);
        }
        return kept.toString();
    }

    /** History search filter: digits plus date separators. */
    static String filterHistorySearchInsert(CharSequence source,
            CharSequence dest, int dstart, int dend) {
        if (source == null) return "";
        StringBuilder out = new StringBuilder();
        int existing = dest == null ? 0
                : dest.length() - (clamp(dend, dest) - clamp(dstart, dest));
        for (int i = 0; i < source.length()
                && existing + out.length() < 24; i++) {
            char c = source.charAt(i);
            if ((c >= '0' && c <= '9') || c == '+' || c == '-'
                    || c == '/' || c == '.') out.append(c);
        }
        return out.toString();
    }

    /**
     * Local-date history search: matches yyyy-MM-dd, dd/MM/yyyy,
     * dd-MM-yyyy and partial forms (yyyy-MM, dd/MM) against the
     * entry's local calendar date. Pure digits are a number search,
     * never a date.
     */
    static boolean historyDateMatches(long checkedAtMs, String query,
                                      java.util.TimeZone tz) {
        if (query == null || checkedAtMs <= 0) return false;
        String q = query.trim();
        if (!q.contains("-") && !q.contains("/") && !q.contains(".")) {
            return false;
        }
        java.util.Calendar cal = java.util.Calendar.getInstance(
                tz == null ? java.util.TimeZone.getDefault() : tz);
        cal.setTimeInMillis(checkedAtMs);
        int y = cal.get(java.util.Calendar.YEAR);
        int m = cal.get(java.util.Calendar.MONTH) + 1;
        int d = cal.get(java.util.Calendar.DAY_OF_MONTH);
        String iso = String.format(java.util.Locale.US,
                "%04d-%02d-%02d", y, m, d);
        String dmySlash = String.format(java.util.Locale.US,
                "%02d/%02d/%04d", d, m, y);
        String dmyDash = String.format(java.util.Locale.US,
                "%02d-%02d-%04d", d, m, y);
        String dmyDot = String.format(java.util.Locale.US,
                "%02d.%02d.%04d", d, m, y);
        return iso.startsWith(q) || dmySlash.startsWith(q)
                || dmyDash.startsWith(q) || dmyDot.startsWith(q)
                || iso.equals(q) || dmySlash.equals(q);
    }

    // ---------- truncation / paste safety ----------

    /** True when cleaning would drop digits (explicit error, never silent). */
    static boolean phoneTruncated(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        int digits = countDigits(t);
        if (t.startsWith("00")) digits -= 2;
        return digits > PHONE_MAX_DIGITS;
    }

    static boolean bulkTruncated(String raw) {
        return raw != null && raw.length() > BULK_MAX_CHARS;
    }

    static boolean nameTruncated(String raw) {
        return raw != null && cleanName(raw).length() >= NAME_MAX
                && raw.trim().length() > NAME_MAX;
    }

    /**
     * Split a paste into candidate numbers without ever merging two
     * numbers into one: separators are newlines , ; and also a '+'
     * starting a new token, and extension markers (x123 / ext 123)
     * end a number (the extension is dropped, not merged).
     * Returns raw tokens (may include + and spaces/dashes).
     */
    static java.util.List<String> splitNumbers(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) return out;
        String norm = raw.replaceAll("(?i)(ext\\.?|extension|x)\\s*\\d+\\s*$", " ");
        // extension in middle of a line: cut from marker to separator
        norm = norm.replaceAll("(?i)(ext\\.?|extension)\\s*\\d+", " ");
        for (String part : norm.split("[\\n\\r,;]+")) {
            // A '+' after digits starts a new number.
            String[] toks = part.split("(?<=\\d)\\s*(?=\\+)");
            for (String tok : toks) {
                String cleaned = cleanPhonePaste(tok);
                if (countDigits(cleaned) >= 5) out.add(cleaned);
            }
        }
        return out;
    }

    /** True when a single-field paste actually holds >1 number. */
    static boolean hasMultipleNumbers(String raw) {
        return splitNumbers(raw).size() > 1;
    }

    // ---------- helpers ----------

    private static int clamp(int pos, CharSequence s) {
        return Math.max(0, Math.min(pos, s.length()));
    }

    private static int countDigits(CharSequence s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') n++;
        }
        return n;
    }
}

