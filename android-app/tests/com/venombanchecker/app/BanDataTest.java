package com.venombanchecker.app;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class BanDataTest {
    static int passed = 0;
    static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    public static void main(String[] args) throws Exception {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("banType", "permanent_ban");
        info.put("violationType", "spam");
        info.put("violationReason", "Bulk messaging");
        info.put("banDate", 1760000000L);
        info.put("banTime", 1760000000L);
        info.put("canAppeal", true);
        info.put("appealStatus", "in_review");
        info.put("appealCreatedAt", 1760003600000L);
        info.put("appealToken", "secret-value");
        info.put("someExtraField", "extra");
        List<String[]> rows = BanData.rows(info);
        Map<String, String> byKey = new LinkedHashMap<>();
        for (String[] r : rows) byKey.put(r[0], r[2]);
        check("Permanent Ban".equals(byKey.get("banType")), "ban type humanized");
        check("Spam".equals(byKey.get("violationType")), "violation type shown");
        check("Bulk messaging".equals(byKey.get("violationReason")), "violation reason shown");
        check(byKey.get("banDate") != null && !byKey.get("banDate").contains("1760000000"),
                "ban date readable, not raw epoch");
        check(byKey.get("banDate").contains("2025"), "ban date has year");
        check(!byKey.containsKey("banTime"), "ban time merged, no duplicate");
        check("Yes".equals(byKey.get("canAppeal")), "can appeal yes");
        check("In Review".equals(byKey.get("appealStatus")), "appeal status humanized");
        check(byKey.get("appealCreatedAt") != null
                && !byKey.get("appealCreatedAt").contains("1760003600000"),
                "appeal created readable");
        check(!byKey.containsKey("appealToken"), "token withheld");
        check(!byKey.containsKey("someExtraField"), "non-allowlisted extra dropped");
        check(rows.get(0)[0].equals("banType"), "known order first");

        // ISO time + alias folding
        Map<String, Object> iso = new LinkedHashMap<>();
        iso.put("appealCreated", "2025-10-09T12:00:00Z");
        List<String[]> isoRows = BanData.rows(iso);
        check(isoRows.size() == 1 && isoRows.get(0)[0].equals("appealCreatedAt"),
                "appeal alias folds");
        check(!isoRows.get(0)[2].contains("T12"), "ISO converted readable");

        // Checker keeps extra genuine fields end-to-end
        String json = "{\"ok\":true,\"phone\":{\"e164\":\"+10000000000\","
                + "\"country\":\"NG\",\"callingCode\":\"234\"},"
                + "\"result\":{\"status\":\"banned\",\"isBanned\":true,"
                + "\"isNeedOfficialWa\":false,\"reviewState\":\"pending\","
                + "\"banInfo\":{\"banType\":\"temporary\","
                + "\"violationType\":\"spam\"}}}";
        Checker.Result r = Checker.parseResponse(200, json);
        check(!r.extra.containsKey("callingCode"), "meaningless calling code dropped");
        check(r.extra.containsKey("reviewState"), "result extra kept");
        check(r.banInfo.containsKey("violationType"), "banInfo kept");

        Map<String, Object> junk = new LinkedHashMap<>();
        junk.put("valid", true); junk.put("type", "mobile");
        junk.put("callingCode", "234"); junk.put("checkedAt", 1760000000000L);
        junk.put("carrier", "0"); junk.put("banType", "temporary");
        List<String[]> junkRows = BanData.rows(junk);
        check(junkRows.size() == 1 && junkRows.get(0)[0].equals("banType"),
                "meaningless/zero fields never shown");
        System.out.println("BanDataTest: " + passed + " passed");
    }
}
