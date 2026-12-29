package com.venombanchecker.app;

import java.util.Map;

/**
 * JVM fixture tests for Checker + Countries (no Android, no network).
 * Run: tools/run_tests.sh
 * Uses only fictional numbers.
 */
public final class CheckerTest {
    private static int passed = 0;

    private static void ok(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
        System.out.println("ok - " + name);
    }

    private static Checker.CheckException expectError(int http, String json, String name) {
        try {
            Checker.parseResponse(http, json);
        } catch (Checker.CheckException e) {
            passed++;
            System.out.println("ok - " + name + " (code=" + e.code + ", detail=" + e.detail + ")");
            return e;
        }
        throw new AssertionError("FAIL (no exception): " + name);
    }

    public static void main(String[] args) throws Exception {
        // 1. Active result parses.
        Checker.Result active = Checker.parseResponse(200,
                "{\"ok\":true,\"phone\":{\"e164\":\"+12025550123\",\"country\":\"US\"},"
                        + "\"result\":{\"status\":\"active\",\"isBanned\":false,\"isNeedOfficialWa\":false}}");
        ok("active".equals(active.status) && "+12025550123".equals(active.phone), "active parses");

        // 2. Banned result with banInfo parses.
        Checker.Result banned = Checker.parseResponse(200,
                "{\"ok\":true,\"phone\":{\"e164\":\"+12025550124\",\"country\":\"US\"},"
                        + "\"result\":{\"status\":\"banned\",\"isBanned\":true,\"isNeedOfficialWa\":false,"
                        + "\"banInfo\":{\"banType\":\"permanent\",\"canAppeal\":false}}}");
        ok("banned".equals(banned.status) && "permanent".equals(banned.banInfo.get("banType")),
                "banned + banInfo parses");

        // 3. Blocked (official WhatsApp required) parses.
        Checker.Result blocked = Checker.parseResponse(200,
                "{\"ok\":true,\"phone\":{\"e164\":\"+12025550125\",\"country\":\"US\"},"
                        + "\"result\":{\"status\":\"blocked\",\"isBanned\":false,\"isNeedOfficialWa\":true}}");
        ok("blocked".equals(blocked.status) && blocked.needOfficialWa, "blocked parses");

        // 4. Inconsistent isBanned is rejected as unverified.
        Checker.CheckException e4 = expectError(200,
                "{\"ok\":true,\"phone\":{\"e164\":\"+12025550123\"},"
                        + "\"result\":{\"status\":\"active\",\"isBanned\":true,\"isNeedOfficialWa\":false}}",
                "inconsistent isBanned rejected");
        ok(e4.code == Checker.ERR_FAILED && "unverified_result".equals(e4.detail),
                "inconsistent detail is unverified_result");

        // 5. Missing e164 is rejected.
        expectError(200,
                "{\"ok\":true,\"phone\":{},"
                        + "\"result\":{\"status\":\"active\",\"isBanned\":false,\"isNeedOfficialWa\":false}}",
                "missing e164 rejected");

        // 6. Unknown status is honest unknown, never Not Banned.
        Checker.Result unknown = Checker.parseResponse(200,
                "{\"ok\":true,\"phone\":{\"e164\":\"+12025550123\"},"
                        + "\"result\":{\"status\":\"unknown\",\"isBanned\":false,\"isNeedOfficialWa\":false}}");
        ok("unknown".equals(unknown.status), "unknown status honest");

        // 7. Rate limit maps to ERR_RATE_LIMITED and keeps the code as detail.
        Checker.CheckException e7 = expectError(429,
                "{\"ok\":false,\"error\":{\"code\":\"guest_rate_limited\"}}",
                "guest_rate_limited rejected");
        ok(e7.code == Checker.ERR_RATE_LIMITED && "guest_rate_limited".equals(e7.detail),
                "rate limit mapping + detail");

        // 8. Invalid number maps to ERR_INVALID.
        Checker.CheckException e8 = expectError(400,
                "{\"ok\":false,\"error\":{\"code\":\"invalid_number\"}}",
                "invalid_number rejected");
        ok(e8.code == Checker.ERR_INVALID && "invalid_number".equals(e8.detail),
                "invalid mapping + detail");

        // 9. Origin rejection maps to ERR_FAILED with the code preserved for diagnosis.
        Checker.CheckException e9 = expectError(403,
                "{\"ok\":false,\"error\":{\"code\":\"origin_not_allowed\"}}",
                "origin_not_allowed rejected");
        ok(e9.code == Checker.ERR_FAILED && "origin_not_allowed".equals(e9.detail) && e9.httpStatus == 403,
                "origin mapping + detail + http status");

        // 10. Forbidden with no API code falls back to http_<status> detail.
        Checker.CheckException e10 = expectError(403, "Forbidden", "bare 403 rejected");
        ok(e10.code == Checker.ERR_FAILED && "http_403".equals(e10.detail),
                "bare 403 detail is http_403");

        // 11. Any code containing "rate" is a rate limit; 5xx is transient.
        ok(Checker.mapErrorCode("rate_limit_exceeded", 400) == Checker.ERR_RATE_LIMITED,
                "rate substring mapping");
        Checker.CheckException e11 = expectError(503,
                "{\"ok\":false,\"error\":{\"code\":\"upstream_unavailable\"}}",
                "503 rejected");
        ok(e11.isTransient() && !e9.isTransient(), "5xx transient, 403 not transient");

        // 12. Request body sends "+" + digits exactly like browser/server.
        String body = Checker.requestBody("12025550123");
        ok(body.contains("\"number\":\"+12025550123\""), "request body number is +digits: " + body);
        ok(Checker.requestBody("+12025550123").equals(body), "request body normalises leading +");

        // 13. Headers match the owner's site integration.
        Map<String, String> h = Checker.requestHeaders();
        ok("https://app8814155035.tgcloud.ai".equals(h.get("Origin")), "Origin header");
        ok("https://app8814155035.tgcloud.ai/".equals(h.get("Referer")), "Referer header");
        ok("application/json".equals(h.get("Content-Type")), "Content-Type header");
        ok("application/json".equals(h.get("Accept")), "Accept header");
        ok(h.get("User-Agent") != null && h.get("User-Agent").contains("5.5.2"), "User-Agent identifies app");

        // 14. Country data: 230 entries, NANP longest-prefix detection.
        ok(Countries.ALL.length == 232, "232 countries");
        String[] ng = Countries.detect("2348012345678");
        ok(ng != null && "NG".equals(ng[0]), "detect Nigeria by dial code");
        String[] bs = Countries.detect("12425550123");
        ok(bs != null && "1242".equals(bs[2]), "NANP longest-prefix detection");

        // 15. Detail sanitisation drops unsafe server text.
        Checker.CheckException dirty = new Checker.CheckException(
                Checker.ERR_FAILED, "bad code with spaces!", 500);
        ok(dirty.detail == null, "unsafe detail sanitised away");

        System.out.println("ALL TESTS PASSED (" + passed + " checks)");
    }
}
