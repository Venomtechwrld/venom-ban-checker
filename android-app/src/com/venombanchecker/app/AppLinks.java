package com.venombanchecker.app;

/**
 * Android App Links rules (pure, no Android deps, JVM-tested).
 *
 * The manifest declares one autoVerify VIEW/BROWSABLE filter per
 * host below; each host must serve /.well-known/assetlinks.json
 * naming this package and the release signing certificate for
 * Android to open its links in the app instead of the browser.
 *
 * A link may carry ?number= (or ?phone=) to prefill the checker,
 * e.g. https://check.venomtechwrld.name.ng/?number=%2B14155550123
 * (%2B is the encoded "+"; a bare "+" in a query decodes to a
 * space). The number is only prefilled, never checked
 * automatically: the user still taps Check.
 */
final class AppLinks {
    private AppLinks() {}

    /** Hosts claimed in AndroidManifest.xml — keep the two in sync. */
    static final String[] HOSTS = {
            "venomtechwrld.name.ng",
            "www.venomtechwrld.name.ng",
            "check.venomtechwrld.name.ng",
            "api.venomtechwrld.name.ng",
            "app.venomtechwrld.name.ng",
            "download.venomtechwrld.name.ng",
            "pair.venomtechwrld.name.ng",
            "cdn.venomtechwrld.name.ng",
    };

    /** Longest raw ?number= value accepted (digits + separators). */
    private static final int NUMBER_QUERY_MAX_CHARS = 32;
    /** Shortest prefill accepted; full validation happens on Check. */
    private static final int NUMBER_QUERY_MIN_DIGITS = 5;

    /**
     * True only for an https link to exactly one claimed host.
     * MainActivity is exported, so any app can send it a VIEW
     * intent with arbitrary data — never trust the data URI
     * without this check. Subdomains of a claimed host, lookalike
     * hosts and plain http are all rejected.
     */
    static boolean isAppLink(String scheme, String host) {
        if (scheme == null || host == null) return false;
        if (!"https".equalsIgnoreCase(scheme)) return false;
        for (String claimed : HOSTS) {
            if (claimed.equalsIgnoreCase(host)) return true;
        }
        return false;
    }

    /**
     * Clean a ?number=/?phone= value for prefilling the checker,
     * or "" when it is not safely a single phone number. Unlike a
     * paste, a link value containing letters or other unexpected
     * characters is rejected whole instead of having digits
     * extracted from it, and an over-long or multi-number value
     * is rejected instead of being truncated or merged.
     */
    static String cleanNumberQuery(String raw) {
        if (raw == null) return "";
        String value = raw.trim();
        if (value.isEmpty() || value.length() > NUMBER_QUERY_MAX_CHARS) {
            return "";
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') continue;
            if (c == ' ' || c == '-' || c == '(' || c == ')'
                    || c == '.') continue;
            if (c == '+' && i == 0) continue;
            return "";
        }
        if (Inputs.phoneTruncated(value)
                || Inputs.hasMultipleNumbers(value)) {
            return "";
        }
        String cleaned = Inputs.cleanPhonePaste(value);
        int digits = 0;
        for (int i = 0; i < cleaned.length(); i++) {
            char c = cleaned.charAt(i);
            if (c >= '0' && c <= '9') digits++;
        }
        if (digits < NUMBER_QUERY_MIN_DIGITS
                || digits > Inputs.PHONE_MAX_DIGITS) {
            return "";
        }
        return cleaned;
    }
}
