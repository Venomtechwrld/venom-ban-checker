package com.venombanchecker.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** JVM tests for core fixes. Fictional numbers only. */
public final class CoreFixTest {
    private static int passed = 0;
    private static void ok(boolean c, String name) {
        if (!c) throw new AssertionError("FAIL: " + name);
        passed++;
    }
    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static java.util.Set<String> placeholders(String v) {
        java.util.Set<String> out = new java.util.HashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\\{[^}]+\\}").matcher(v == null ? "" : v);
        while (m.find()) out.add(m.group());
        return out;
    }

    public static void main(String[] args) throws Exception {
        // --- Checker integrity ---
        String active = "{\"ok\":true,\"phone\":{\"e164\":\"+12025550123\","
                + "\"country\":\"US\",\"apiKey\":\"x\",\"sessionId\":\"y\"},"
                + "\"result\":{\"status\":\"active\",\"isBanned\":false,"
                + "\"isNeedOfficialWa\":false,\"authCode\":\"123\","
                + "\"cookie\":\"c\",\"credential\":\"z\",\"valid\":true}}";
        Checker.Result r = Checker.parseResponse(200, active, "12025550123");
        ok("active".equals(r.status), "matching e164 accepted");
        ok(!r.extra.containsKey("apiKey") && !r.extra.containsKey("authCode")
                && !r.extra.containsKey("cookie")
                && !r.extra.containsKey("credential")
                && !r.extra.containsKey("sessionId"), "sensitive extras dropped");
        ok(!r.extra.containsKey("valid"), "meaningless extra dropped");
        try {
            Checker.parseResponse(200, active, "12025550124");
            ok(false, "mismatched e164 rejected");
        } catch (Checker.CheckException e) {
            ok("unverified_result".equals(e.detail), "mismatched e164 rejected");
        }
        // Unknown honest, BOM, string bools, numeric e164, Turkish locale
        Locale prev = Locale.getDefault();
        Locale.setDefault(new Locale("tr", "TR"));
        try {
            Checker.Result u = Checker.parseResponse(200,
                    "\uFEFF{\"ok\":\"true\",\"phone\":{\"e164\":12025550123},"
                    + "\"result\":{\"status\":\"UNKNOWN\",\"isBanned\":\"false\","
                    + "\"isNeedOfficialWa\":0}}", "12025550123");
            ok("unknown".equals(u.status), "unknown status honest (tr locale)");
            ok("Unknown".equals(ResultTable.statusLabel("unknown")),
                    "unknown label not Not Banned");
            ok(ResultTable.build("B", "Phone", "+1", "Country", "US",
                    "Ban Status", "unknown", "Official", false, null,
                    "Checked", 1000L).contains("Unknown"),
                    "share table unknown");
        } finally { Locale.setDefault(prev); }
        ok(Checker.parseRetryAfter("120", 0) == 120000L, "Retry-After seconds");
        ok(Checker.parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT",
                1445412400000L) > 0, "Retry-After date");
        try {
            Checker.parseResponse(200, "{\"ok\":true,\"x\":\""
                    + new String(new char[300000]) + "\"}");
            ok(false, "oversize response rejected");
        } catch (Checker.CheckException e) {
            ok("response_too_large".equals(e.detail), "byte cap");
        }
        // Json depth + Infinity guard
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100; i++) deep.append('[');
        try { Json.parse(deep.toString()); ok(false, "depth cap"); }
        catch (IllegalArgumentException e) { ok(true, "depth cap"); }
        ok("null".equals(Json.write(Double.POSITIVE_INFINITY)),
                "Infinity writes null");
        ok(Json.sensitiveKey("api_key") && Json.sensitiveKey("auth-code")
                && Json.sensitiveKey("SESSION_ID")
                && Json.sensitiveKey("setCookie")
                && Json.sensitiveKey("credentials"), "sensitive variants");

        // --- Input ---
        ok(Inputs.phoneTruncated("+1202555012345678"), "truncation explicit");
        ok(Inputs.hasMultipleNumbers("+12025550123 +442071234567"),
                "multiple numbers detected");
        ok(Inputs.splitNumbers("+12025550123 ext 45").size() == 1
                && Inputs.splitNumbers("+12025550123 ext 45").get(0)
                        .contains("2025550123"), "extension not merged");
        ok(PhoneRules.validate("+44 (0)20 7123 4567", "GB").ok,
                "trunk (0) accepted");
        ok(PhoneRules.validate("0044 20 7123 4567", "NG").ok,
                "typed 00 accepted");
        ok(Countries.matchesSearch(Countries.byIso("US"), "USA"),
                "USA search");
        ok(Countries.matchesSearch(Countries.byIso("GB"), "UK"),
                "UK search");
        ok(Countries.matchesSearch(Countries.byIso("AE"), "UAE"),
                "UAE search");
        ok(Countries.matchesSearch(Countries.byIso("CI"), "cote"),
                "unaccented search");
        // A manual +93 pick sticks because the pick itself sets
        // the saved default; a foreign current country alone
        // never overrides the default on launch.
        ok("AF".equals(Countries.initialIso("AF", "AF")),
                "manual +93 pick sticks as saved default");
        ok("NG".equals(Countries.initialIso("AF", "NG")),
                "foreign current country does not change default");
        ok("KZ".equals(Countries.detect("77011234567", "KZ")[0]),
                "shared +7 respects pick");

        // --- Watch/notify/updater ---
        ok(Watch.isTerminal("banned", "blocked"), "banned->blocked terminal");
        ok(Watch.isTerminal("blocked", "active"), "blocked->active terminal");
        ok(!Watch.canConsumeAlert(true, false, true),
                "alert not consumed without permission");
        ok(Watch.notificationId("+12025550123", 1)
                != Watch.notificationId("+12025550124", 1),
                "notification ids distinct");
        ok(Updater.verifyPackage("com.x", 18, "AA", "com.x", 18, "aa"),
                "package verify ok");
        ok(!Updater.verifyPackage("com.y", 18, "AA", "com.x", 18, "AA"),
                "package verify rejects other app");
        ok(Updater.readyIsStale(17, 18, true), "rollback ready stale");
        // I18n new keys all languages
        for (String key : new String[]{"status_unknown",
                "number_too_long_paste", "multiple_numbers_paste",
                "bulk_too_long_paste", "bulk_limit_remainder",
                "pending_alerts"}) {
            for (String code : I18n.CODES) {
                ok(!key.equals(I18n.t(code, key)),
                        key + " translated " + code);
            }
        }

        // --- 5.3.1 audit fixes ---
        // I18n: no duplicate keys, every key in all 21 languages,
        // placeholders identical to English.
        java.util.Set<String> seenKeys = new java.util.HashSet<>();
        for (String key : I18n.allKeys()) {
            ok(seenKeys.add(key), "no duplicate i18n key " + key);
            String en = I18n.t("en", key);
            ok(en != null && !en.isEmpty() && !en.equals(key),
                    "i18n en " + key);
            java.util.Set<String> enPh = placeholders(en);
            for (String code : I18n.CODES) {
                String v = I18n.t(code, key);
                ok(v != null && !v.isEmpty() && !v.equals(key),
                        "i18n " + key + " in " + code);
                ok(placeholders(v).equals(enPh),
                        "i18n placeholders " + key + " in " + code);
            }
        }
        // Corrupt guard: corrupt stored data is never valid/overwritten.
        ok(Json.isValidStoredList("[{\"phone\":\"+1\"}]"), "valid list");
        ok(Json.isValidStoredList("[]"), "empty list valid");
        ok(!Json.isValidStoredList("[{broken"), "corrupt list detected");
        ok(!Json.isValidStoredList("{\"a\":1}"), "object is not a list");
        ok(!Json.isValidStoredObject("[1,2]"), "list is not an object");
        ok(Json.isValidStoredObject("{\"a\":1}"), "valid object");
        // Pending alert kind/time + terminal scheduling.
        ok(Watch.pendingKind(Watch.NOTIFY_CHANGED, "banned")
                == Watch.NOTIFY_CHANGED, "stored pending kind wins");
        ok(Watch.pendingKind(0, "active") == Watch.NOTIFY_UNBANNED,
                "legacy pending kind inferred unbanned");
        ok(Watch.earliestAlarm(1000L, 0L, true, Long.MAX_VALUE)
                == 1000L + 15L * 60L * 1000L,
                "terminal pending alert gets retry alarm");
        ok(Watch.earliestAlarm(1000L, 5000L, false, Long.MAX_VALUE)
                == 5000L, "next check alarm kept");
        // Bulk stop remainder includes invalid + waiting remainder.
        ok("+12025550123\nbad-token\n+442071234567".equals(
                Inputs.bulkRemainder(Arrays.asList(
                        "+12025550123", "bad-token"),
                        0, "+442071234567")),
                "bulk remainder keeps invalid and waiting");
        ok("bad-token".equals(Inputs.bulkRemainder(
                Arrays.asList("+12025550123", "bad-token"), 1, "")),
                "bulk remainder from stop index");
        ok("".equals(Inputs.bulkRemainder(
                Arrays.asList("+12025550123"), 1, "")),
                "bulk full success remainder empty");
        // History local-date search.
        java.util.Calendar cal = java.util.Calendar.getInstance(
                java.util.TimeZone.getTimeZone("America/New_York"));
        cal.set(2026, 11, 23, 23, 30, 0);
        long at = cal.getTimeInMillis();
        ok(Inputs.historyDateMatches(at, "2026-12-23",
                java.util.TimeZone.getTimeZone("America/New_York")),
                "history ISO local date");
        ok(Inputs.historyDateMatches(at, "23/12/2026",
                java.util.TimeZone.getTimeZone("America/New_York")),
                "history DMY local date");
        ok(!Inputs.historyDateMatches(at, "2026-12-24",
                java.util.TimeZone.getTimeZone("America/New_York")),
                "history wrong date no match");
        ok(!Inputs.historyDateMatches(at, "20261223", null),
                "pure digits are number search");
        // Profile name clear + updater active cleanup + extra labels.
        ok(Inputs.isValidNameOrClear(""), "profile name clear allowed");
        ok(Inputs.isValidNameOrClear("Venom"), "profile name kept");
        ok(!Updater.isStaleUpdateFile(
                "venom-ban-checker-20.apk", 19, 0, 20),
                "cleanup keeps active update");
        ok(Updater.isStaleUpdateFile(
                "venom-ban-checker-18.apk", 19, 0, 20),
                "cleanup removes old update");
        for (String k : new String[]{"valid", "callingCode", "type",
                "carrier", "region", "timezone", "lineType",
                "isWhatsApp", "registered", "profileName", "about",
                "lastSeen", "reviewState", "reviewStatus",
                "expiresAt", "until"}) {
            String labelKey = BanData.extraLabelKey(k);
            ok(labelKey != null && I18n.has(labelKey),
                    "extra ban label " + k);
        }
        // Locale dates keep Western digits.
        String arDate = BanData.fmtDateTime(at, "ar");
        boolean western = true;
        for (int i = 0; i < arDate.length(); i++) {
            char c = arDate.charAt(i);
            if (c >= '\u0660' && c <= '\u0669') western = false;
        }
        ok(western && arDate.contains("2026"),
                "arabic date western digits");
        System.out.println("CoreFixTest: " + passed + " passed");
    }
}
