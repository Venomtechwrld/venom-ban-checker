package com.venombanchecker.app;

import java.util.HashMap;
import java.util.Map;

/**
 * Embedded offline phone validation with exact reasons
 * (libphonenumber-style possible-number rules, no dependencies).
 *
 * Honest scope: length + leading-digit rules are embedded for the
 * countries in RULES below (the app's main user countries plus the
 * major WhatsApp countries); every other country gets generic
 * E.164 checks (known dial code, 7-15 total digits, national part
 * 5-12 digits, no leading zero in the national part except Italy).
 * The status service stays authoritative online — these rules only
 * explain, before any network call, exactly why a number cannot be
 * checked, and they work fully offline.
 *
 * Pure Java, JVM-tested.
 */
final class PhoneRules {
    private PhoneRules() {}

    static final int OK = 0;
    static final int EMPTY = 1;
    static final int TOO_SHORT = 2;
    static final int TOO_LONG = 3;
    static final int INVALID_COUNTRY_CODE = 4;
    static final int INVALID_LENGTH = 5;   // wrong length for its country
    static final int INVALID_PREFIX = 6;   // national part starts wrong
    static final int INVALID_AREA_CODE = 7;    // NANP area code
    static final int INVALID_EXCHANGE = 8;     // NANP exchange

    static final class Result {
        boolean ok;
        int reason = OK;
        /** Full international digits (dial code + national), when known. */
        String digits;
        String iso;
        String national;
        int expectedMin = -1;  // national length range for the country
        int expectedMax = -1;
    }

    /** iso -> {minNational, maxNational, allowedFirstDigits or ""}. */
    private static final Map<String, Object[]> RULES = new HashMap<>();
    static {
        // Africa (main user base first)
        rule("NG", 10, 10, "789"); rule("GH", 9, 9, "235");
        rule("KE", 9, 9, "127");   rule("ZA", 9, 9, "12345678");
        rule("EG", 9, 10, "12");    rule("MA", 9, 9, "56");
        rule("DZ", 8, 9, "234567");   rule("TN", 8, 8, "24579");
        rule("ET", 9, 9, "179");    rule("TZ", 9, 9, "267");
        rule("UG", 9, 9, "347");     rule("CM", 9, 9, "26");
        rule("CI", 10, 10, "0");   rule("SN", 9, 9, "37");
        rule("ML", 8, 8, "67");    rule("BF", 8, 8, "67");
        rule("NE", 8, 8, "89");    rule("AO", 9, 9, "29");
        rule("MZ", 9, 9, "28");     rule("ZM", 9, 9, "279");
        rule("ZW", 9, 9, "");     rule("RW", 9, 9, "27");
        rule("SD", 9, 9, "19");    rule("LY", 9, 9, "29");
        // Middle East
        rule("SA", 9, 9, "15");     rule("AE", 9, 9, "");
        rule("QA", 8, 8, "3567");  rule("KW", 8, 8, "569");
        rule("OM", 8, 8, "79");    rule("BH", 8, 8, "36");
        rule("JO", 9, 9, "");     rule("LB", 7, 8, "");
        rule("IQ", 10, 10, "17");   rule("IR", 10, 10, "29");
        rule("IL", 9, 9, "");     rule("YE", 9, 9, "7");
        rule("AF", 9, 9, "7");     rule("TR", 10, 10, "2345");
        // Asia
        rule("PK", 10, 10, "234");   rule("IN", 10, 10, "6789");
        rule("BD", 10, 10, "12");   rule("LK", 9, 9, "17");
        rule("NP", 10, 10, "19");   rule("ID", 9, 12, "28");
        rule("MY", 9, 10, "13");    rule("SG", 8, 8, "689");
        rule("PH", 9, 10, "29");   rule("VN", 9, 9, "235789");
        rule("TH", 9, 9, "2689");   rule("MM", 7, 10, "9");
        rule("KH", 8, 9, "");      rule("CN", 10, 11, "12");
        rule("JP", 10, 11, "");    rule("KR", 9, 11, "123");
        rule("UZ", 9, 9, "");      rule("KZ", 10, 10, "7");
        // Europe
        rule("GB", 10, 10, "127"); rule("DE", 10, 11, "");
        rule("FR", 9, 9, "123456789"); rule("ES", 9, 9, "6789");
        rule("IT", 9, 10, "03");   rule("PT", 9, 9, "29");
        rule("NL", 9, 9, "");     rule("BE", 8, 9, "");
        rule("CH", 9, 9, "");     rule("AT", 9, 11, "");
        rule("SE", 7, 9, "");     rule("PL", 9, 9, "");
        rule("UA", 9, 9, "");      rule("RU", 10, 10, "3489");
        rule("IE", 9, 9, "18");     rule("NO", 8, 8, "");
        rule("DK", 8, 8, "");      rule("FI", 6, 10, "");
        rule("GR", 10, 10, "26");  rule("CZ", 9, 9, "");
        rule("RO", 9, 9, "237");     rule("HU", 8, 9, "");
        // Americas / Oceania
        rule("US", 10, 10, "");    rule("CA", 10, 10, "");
        rule("MX", 10, 10, "");    rule("BR", 10, 11, "");
        rule("AR", 10, 11, "");    rule("CO", 10, 10, "36");
        rule("PE", 9, 9, "19");     rule("CL", 9, 9, "29");
        rule("VE", 10, 10, "24");   rule("AU", 9, 9, "23478");
        rule("NZ", 8, 10, "");
    }

    private static void rule(String iso, int min, int max, String first) {
        RULES.put(iso, new Object[]{min, max, first});
    }

    static boolean hasEmbeddedRule(String iso) {
        return iso != null && RULES.containsKey(iso.toUpperCase(java.util.Locale.US));
    }

    static int supportedCountryCount() { return RULES.size(); }

    /**
     * Validate raw user input against the picked country, mirroring
     * the Mini App input behaviour: a leading + (or 00) means the
     * number carries its own country code; a long bare number with
     * a known dial-code prefix is read as international; anything
     * else is national for the picked country (leading trunk zeros
     * stripped, except Italy where the zero is part of the number).
     */
    static Result validate(String raw, String pickedIso) {
        Result r = new Result();
        if (raw == null || raw.trim().isEmpty()) {
            r.reason = EMPTY;
            return r;
        }
        String trimmed = raw.trim();
        // Extension suffix is not part of the number.
        trimmed = trimmed.replaceAll("(?i)(ext\\.?|extension|x)\\s*\\d+\\s*$", "").trim();
        boolean international = trimmed.startsWith("+")
                || trimmed.startsWith("00");
        // Trunk "(0)" notation: +44 (0)20... -> +4420...
        String noTrunk = trimmed.replaceAll("\\(0\\)", "");
        String digits = noTrunk.replaceAll("[^0-9]", "");
        if (trimmed.startsWith("00")) digits = digits.substring(2);
        if (digits.isEmpty()) {
            r.reason = EMPTY;
            return r;
        }
        if (digits.length() > 15) {
            r.reason = TOO_LONG;
            r.digits = digits;
            return r;
        }
        String iso;
        String national;
        if (international) {
            String[] match = Countries.detect(digits, pickedIso);
            if (match == null) {
                // Distinguish "too short to even hold a country code"
                // from a country code that does not exist.
                r.reason = digits.length() < 7 ? TOO_SHORT
                        : INVALID_COUNTRY_CODE;
                r.digits = digits;
                return r;
            }
            iso = match[0];
            national = digits.substring(match[2].length());
            if (!"IT".equals(iso) && !"CI".equals(iso)
                    && national.startsWith("0")) {
                national = national.replaceFirst("^0+", "");
            }
        } else if (digits.length() >= 11 && Countries.detect(digits, pickedIso) != null
                && !isNationalLength(digits, pickedIso)) {
            String[] match = Countries.detect(digits, pickedIso);
            iso = match[0];
            national = digits.substring(match[2].length());
        } else {
            iso = Countries.byIso(pickedIso)[0];
            national = digits;
            if (!"IT".equals(iso) && !"CI".equals(iso)) {
                national = national.replaceFirst("^0+", "");
            }
            if (national.isEmpty()) {
                r.reason = EMPTY;
                r.iso = iso;
                return r;
            }
        }
        r.iso = iso;
        r.national = national;
        r.digits = Countries.byIso(iso)[2] + national;
        if (r.digits.length() < 7) {
            r.reason = TOO_SHORT;
            return r;
        }
        if (r.digits.length() > 15) {
            r.reason = TOO_LONG;
            return r;
        }
        Object[] rule = RULES.get(iso);
        if (rule != null) {
            r.expectedMin = (Integer) rule[0];
            r.expectedMax = (Integer) rule[1];
            if (national.length() < r.expectedMin
                    || national.length() > r.expectedMax) {
                r.reason = INVALID_LENGTH;
                return r;
            }
            String first = (String) rule[2];
            if (!first.isEmpty()
                    && first.indexOf(national.charAt(0)) < 0) {
                r.reason = INVALID_PREFIX;
                return r;
            }
        } else {
            // Generic E.164 possible-number check.
            r.expectedMin = 5;
            r.expectedMax = 12;
            if (national.length() < 5) {
                r.reason = TOO_SHORT;
                return r;
            }
            if (national.length() > 12) {
                r.reason = INVALID_LENGTH;
                return r;
            }
            if (national.charAt(0) == '0') {
                r.reason = INVALID_PREFIX;
                return r;
            }
        }
        if ("US".equals(iso) || "CA".equals(iso)) {
            // NANP: area code and exchange cannot start with 0/1,
            // and N11 codes (211, 311, ...) are not area codes.
            char a0 = national.charAt(0);
            if (a0 == '0' || a0 == '1'
                    || (national.charAt(1) == '1'
                            && national.charAt(2) == '1')) {
                r.reason = INVALID_AREA_CODE;
                return r;
            }
            char e0 = national.charAt(3);
            if (e0 == '0' || e0 == '1') {
                r.reason = INVALID_EXCHANGE;
                return r;
            }
        }
        r.ok = true;
        r.reason = OK;
        return r;
    }

    /** True when bare digits already fit the picked country's length. */
    private static boolean isNationalLength(String digits, String pickedIso) {
        if (pickedIso == null) return false;
        Object[] rule = RULES.get(pickedIso.toUpperCase(java.util.Locale.US));
        if (rule == null) return false;
        String national = digits.replaceFirst("^0+", "");
        return national.length() >= (Integer) rule[0]
                && national.length() <= (Integer) rule[1]
                && digits.length() < 11;
    }

    /** I18n key for a reason (exact, user-facing). */
    static String reasonKey(int reason) {
        switch (reason) {
            case EMPTY: return "reason_empty";
            case TOO_SHORT: return "reason_too_short";
            case TOO_LONG: return "reason_too_long";
            case INVALID_COUNTRY_CODE: return "reason_bad_country_code";
            case INVALID_LENGTH: return "reason_bad_length";
            case INVALID_PREFIX: return "reason_bad_prefix";
            case INVALID_AREA_CODE: return "reason_bad_area_code";
            case INVALID_EXCHANGE: return "reason_bad_exchange";
            default: return "invalid_number";
        }
    }
}
