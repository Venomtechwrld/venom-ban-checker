package com.venombanchecker.app;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * WhatsApp ban-status checker. Uses the same guest-status endpoint as the
 * browser mode of the Mini App and validates the response exactly the same
 * way: a result is only ever shown when every field is present and
 * internally consistent.
 *
 * The request mirrors the owner's own site integration exactly: the number
 * is sent in international "+digits" form (as dist/app.js and
 * tgcloud/lib/wa-checker.js both send it), with the site's Origin/Referer
 * headers that a browser would send automatically. v2.0 sent bare digits
 * with no Origin/Referer and checks failed on device; v2.1 fixes that.
 */
final class Checker {
    static String apiUrl() { return Secrets.checkerUrl(); }
    static String siteOrigin() { return Secrets.siteOrigin(); }
    static final String USER_AGENT = "VenomBanChecker-Android/5.5.2";

    static final int ERR_RATE_LIMITED = 1;
    static final int ERR_INVALID = 2;
    static final int ERR_NETWORK = 3;
    static final int ERR_FAILED = 4;

    static final class CheckException extends Exception {
        final int code;
        /** Sanitised diagnostic: API error code, "http_<status>", or exception class name. May be null. */
        final String detail;
        final int httpStatus; // 0 when no HTTP response was received
        long retryAfterMs; // 429 Retry-After, 0 when absent

        CheckException(int code) { this(code, null, 0); }

        CheckException(int code, String detail, int httpStatus) {
            super("check error " + code + (detail == null ? "" : " (" + detail + ")"));
            this.code = code;
            this.detail = sanitizeDetail(detail);
            this.httpStatus = httpStatus;
        }

        /** Safe to retry once: network failure or a 5xx from the service. */
        boolean isTransient() {
            return code == ERR_NETWORK || httpStatus >= 500;
        }

        private static String sanitizeDetail(String detail) {
            if (detail == null) return null;
            String d = detail.trim();
            if (d.isEmpty() || d.length() > 64) return null;
            for (int i = 0; i < d.length(); i++) {
                char c = d.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.';
                if (!ok) return null;
            }
            return d;
        }
    }

    static final class Result {
        String phone;          // e164 as returned, e.g. +1234567890
        String countryIso;     // may be null
        String status;         // active | banned | blocked
        boolean needOfficialWa;
        Map<String, Object> banInfo; // may be empty
        /** Every other genuine scalar field the source returned. */
        Map<String, Object> extra = new LinkedHashMap<>();
    }

    private Checker() {}

    /** Request body exactly like the browser/server: {"number":"+<digits>"}. */
    static String requestBody(String digits) {
        String clean = digits == null ? "" : digits.replaceAll("[^0-9]", "");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("number", "+" + clean);
        return Json.write(body);
    }

    /** Headers matching the owner's own site integration. */
    static Map<String, String> requestHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Content-Type", "application/json");
        h.put("Accept", "application/json");
        h.put("Origin", siteOrigin());
        h.put("Referer", siteOrigin() + "/");
        h.put("User-Agent", USER_AGENT);
        return h;
    }

    /** Blocking call — run off the main thread. digits = country code + number, digits only. */
    static Result check(String digits) throws CheckException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(apiUrl()).openConnection();
            Pinning.apply(conn, Pinning.checkerHost(), Pinning.PURPOSE_CHECK);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setUseCaches(false);
            for (Map.Entry<String, String> e : requestHeaders().entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            byte[] payload = requestBody(digits).getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            OutputStream out = conn.getOutputStream();
            out.write(payload);
            out.close();
            int http = conn.getResponseCode();
            InputStream in = http >= 200 && http < 300 ? conn.getInputStream() : conn.getErrorStream();
            long deadline = System.currentTimeMillis() + 20000L;
            String text = readAll(in, deadline);
            try {
                return parseResponse(http, text, digits);
            } catch (CheckException e) {
                e.retryAfterMs = parseRetryAfter(
                        conn.getHeaderField("Retry-After"),
                        System.currentTimeMillis());
                throw e;
            }
        } catch (CheckException e) {
            throw e;
        } catch (Exception e) {
            throw new CheckException(ERR_NETWORK, e.getClass().getSimpleName(), 0);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Single check with one automatic retry on a transient failure
     * (network error or 5xx). History is only saved after a success by the
     * caller, so a retry can never double-save. Bulk checks use check()
     * directly and do not retry.
     */
    static Result checkWithRetry(String digits) throws CheckException {
        try {
            return check(digits);
        } catch (CheckException e) {
            if (!e.isTransient()) throw e;
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw e;
            }
            return check(digits);
        }
    }

    // Allowlist only: genuine display fields. Anything else the
    // service sends (credentials, session data, internal ids) is
    // dropped, never stored, shown, copied or shared.
    static final java.util.Set<String> EXTRA_ALLOW =
            new java.util.HashSet<>(java.util.Arrays.asList(
                "carrier", "region", "timezone", "lineType",
                "isWhatsApp", "registered", "profileName", "about",
                "lastSeen", "reviewState"));
    static final java.util.Set<String> BANINFO_ALLOW =
            new java.util.HashSet<>(java.util.Arrays.asList(
                "banType", "violationType", "violationReason", "banDate",
                "banTime", "canAppeal", "appealStatus", "appealCreatedAt",
                "appealCreated", "official", "isNeedOfficialWa",
                "appeal", "reviewStatus", "expiresAt", "until"));

    @SuppressWarnings("unchecked")
    static Map<String, Object> sanitizeBanInfo(Map<String, Object> info) {
        if (info == null) return new LinkedHashMap<>();
        Object v = Json.sanitize(info, BANINFO_ALLOW, 0);
        return v instanceof Map ? (Map<String, Object>) v
                : new LinkedHashMap<String, Object>();
    }

    private static void collectExtra(Map<String, Object> into,
                                     Map<String, Object> from, String[] skip) {
        if (from == null) return;
        java.util.Set<String> skipSet = new java.util.HashSet<>(
                java.util.Arrays.asList(skip));
        for (Map.Entry<String, Object> e : from.entrySet()) {
            String k = e.getKey();
            if (k == null || skipSet.contains(k) || into.containsKey(k)) continue;
            if (!EXTRA_ALLOW.contains(k) || Json.sensitiveKey(k)) continue;
            Object v = Json.sanitize(e.getValue(), null, 0);
            if (v instanceof String || v instanceof Number
                    || v instanceof Boolean) into.put(k, v);
        }
    }

    static long parseRetryAfter(String header, long nowMs) {
        if (header == null) return 0L;
        String h = header.trim();
        try {
            long sec = Long.parseLong(h);
            if (sec < 0) return 0L;
            return Math.min(sec, 3600L) * 1000L;
        } catch (NumberFormatException ignored) {}
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(
                    "EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("GMT"));
            long at = f.parse(h).getTime();
            long d = at - nowMs;
            return d <= 0 ? 0L : Math.min(d, 3600_000L);
        } catch (Exception ignored) { return 0L; }
    }

    static final int MAX_RESPONSE_BYTES = 262144;

    private static String readAll(InputStream in, long deadlineMs)
            throws Exception {
        if (in == null) return "";
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (System.currentTimeMillis() > deadlineMs)
                throw new CheckException(ERR_NETWORK, "timeout", 0);
            out.write(buf, 0, n);
            if (out.size() > MAX_RESPONSE_BYTES)
                throw new CheckException(ERR_FAILED, "response_too_large", 0);
        }
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Map an API error code / HTTP status to an internal error kind. */
    static int mapErrorCode(String apiCode, int http) {
        String c = apiCode == null ? "" : apiCode.toLowerCase(java.util.Locale.ROOT);
        if (http == 429 || c.contains("rate")) return ERR_RATE_LIMITED;
        if (c.contains("invalid")) return ERR_INVALID;
        return ERR_FAILED;
    }

    static Result parseResponse(int http, String text) throws CheckException {
        return parseResponse(http, text, null);
    }

    /** Pure validation — unit-testable on a JVM with fixture JSON. */
    static Result parseResponse(int http, String text,
                                String requestedDigits)
            throws CheckException {
        if (text != null && text.length() > MAX_RESPONSE_BYTES) {
            throw new CheckException(ERR_FAILED, "response_too_large", http);
        }
        Map<String, Object> data = null;
        try {
            data = Json.obj(Json.parse(text));
        } catch (Exception ignored) {
            // falls through to error handling below
        }
        Boolean ok = Json.bool(data, "ok");
        if (http < 200 || http >= 300 || !Boolean.TRUE.equals(ok)) {
            String apiCode = "";
            Map<String, Object> err = data == null ? null : Json.obj(data.get("error"));
            String c = Json.str(err, "code");
            if (c != null) apiCode = c;
            String detail = !apiCode.isEmpty() ? apiCode
                    : (http < 200 || http >= 300 ? "http_" + http : "not_ok");
            throw new CheckException(mapErrorCode(apiCode, http), detail, http);
        }
        Map<String, Object> phone = Json.obj(data.get("phone"));
        Map<String, Object> result = Json.obj(data.get("result"));
        String e164 = Json.str(phone, "e164");
        String statusRaw = Json.str(result, "status");
        String status = statusRaw == null ? "" : statusRaw.trim().toLowerCase(java.util.Locale.ROOT);
        if ("not_banned".equals(status) || "notbanned".equals(status)) status = "active";
        boolean isBanned = "banned".equals(status);
        boolean needsOfficial = "blocked".equals(status);
        boolean unknown = "unknown".equals(status)
                || "undetermined".equals(status);
        if (unknown) status = "unknown";
        Boolean rBanned = Json.bool(result, "isBanned");
        Boolean rOfficial = Json.bool(result, "isNeedOfficialWa");
        String e164Digits = e164 == null ? ""
                : e164.replaceAll("[^0-9]", "");
        String reqDigits = requestedDigits == null ? ""
                : requestedDigits.replaceAll("[^0-9]", "");
        boolean consistent = unknown
                ? !Boolean.TRUE.equals(rBanned)
                        && !Boolean.TRUE.equals(rOfficial)
                : rBanned != null && rBanned == isBanned
                        && rOfficial != null && rOfficial == needsOfficial;
        if (e164Digits.length() < 7 || e164Digits.length() > 15
                || (!reqDigits.isEmpty() && !reqDigits.equals(e164Digits))
                || !("active".equals(status) || isBanned || needsOfficial
                        || unknown)
                || !consistent) {
            throw new CheckException(ERR_FAILED, "unverified_result", http);
        }
        e164 = "+" + e164Digits;
        Result r = new Result();
        r.phone = e164;
        r.countryIso = Json.str(phone, "country");
        r.status = status;
        r.needOfficialWa = needsOfficial;
        Map<String, Object> info = Json.obj(result.get("banInfo"));
        r.banInfo = sanitizeBanInfo(info);
        // Full data: keep every other genuine scalar the source sent
        // (phone + result level), so nothing real is dropped.
        collectExtra(r.extra, phone, new String[]{"e164", "country", "input", "nationalNumber"});
        collectExtra(r.extra, result, new String[]{"status", "isBanned",
                "isNeedOfficialWa", "banInfo", "number"});
        collectExtra(r.extra, data, new String[]{"ok", "phone", "result",
                "error", "requestId"});
        return r;
    }
}
