package com.venombanchecker.app;

import java.util.Map;

public class StatsTest {
    static int passed = 0;
    static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        // Old aggregate shape still parses
        Map<String, Object> old = (Map<String, Object>) Json.parse(
                "{\"totalUsers\":8402,\"totalChecks\":50000,\"apkDevices\":120,"
                + "\"apkChecks\":900,\"banned\":100,\"notBanned\":200}");
        Stats.Model m0 = Stats.parse(old);
        check(m0.totalUsers == 8402 && m0.totalChecks == 50000, "old totals");
        check(m0.appDevices == 120 && m0.appChecks == 900, "old app counts");
        check(!m0.hasAnalytics(), "old shape no analytics");

        // Full analytics shape
        Map<String, Object> full = (Map<String, Object>) Json.parse(
                "{\"totalUsers\":8402,\"totalChecks\":50000,\"savedChecks\":48000,"
                + "\"savedBanned\":100,\"savedNotBanned\":200,\"savedBlocked\":5,"
                + "\"savedFailed\":3,\"apkDevices\":120,\"apkChecks\":900,"
                + "\"ranges\":{\"7\":{\"dailyAverageChecks\":321,"
                + "\"dailyChecks\":[10,20,30,40,50,60,70],"
                + "\"mostCheckedCountry\":{\"code\":\"NG\",\"count\":999},"
                + "\"topCountries\":[[\"NG\",999],[\"GH\",500]],"
                + "\"topLanguages\":[[\"en\",700],[\"ar\",300]],"
                + "\"topCheckers\":[[\"Alice\",1234],[\"Bob\",1000],[\"Cid\",900]]},"
                + "\"30\":{\"dailyAverageChecks\":300,\"dailyChecks\":[5,6],"
                + "\"topCountries\":[{\"code\":\"NG\",\"count\":2000}],"
                + "\"topLanguages\":[{\"code\":\"en\",\"count\":1500}],"
                + "\"topChecker\":[{\"name\":\"Alice\",\"checks\":2000}]}}}");
        Stats.Model m = Stats.parse(full);
        check(m.savedChecks == 48000 && m.savedBlocked == 5
                && m.savedFailed == 3, "saved breakdown");
        // Saved-only figures are never presented as the combined
        // classification (that undercounts by every app check).
        check(m.banned == -1 && m.notBanned == -1
                && m.blocked == -1 && m.failed == -1,
                "saved-only is not combined classification");
        check(m.checksToday == 70, "checks today from daily");
        Stats.Range r7 = m.ranges.get(7);
        check(r7 != null && r7.dailyAverage == 321, "daily average");
        check("NG".equals(r7.mostCountryCode) && r7.mostCountryCount == 999,
                "most checked country");
        check(r7.topCountries.size() == 2
                && "GH".equals(r7.topCountries.get(1)[0]), "top countries pairs");
        check(r7.topLanguages.size() == 2, "top languages");
        check(r7.topCheckers.size() == 3
                && "Alice".equals(r7.topCheckers.get(0)[0])
                && "1234".equals(r7.topCheckers.get(0)[1]), "podium exact");
        Stats.Range r30 = m.ranges.get(30);
        check(r30 != null && r30.topCheckers.size() == 1
                && "2000".equals(r30.topCheckers.get(0)[1]),
                "object-shape pairs");

        // Compact relay shape actually published by the server
        Map<String, Object> compact = (Map<String, Object>) Json.parse(
                "{\"totalUsers\":8402,\"totalChecks\":50005,\"av\":2,"
                + "\"topChecker\":[[\"Alice\",123]],"
                + "\"analytics\":{\"7\":{\"avg\":10,\"daily\":[1,2,3,4,5,6,7],"
                + "\"mc\":[\"NG\",99],\"countries\":[[\"NG\",99]],"
                + "\"langs\":[[\"en\",50]]}}}");
        Stats.Model cm = Stats.parse(compact);
        Stats.Range cr = cm.ranges.get(7);
        check(cr != null && cr.dailyAverage == 10, "compact avg");
        check("NG".equals(cr.mostCountryCode) && cr.mostCountryCount == 99,
                "compact mc");
        check(cr.topCountries.size() == 1 && cr.topLanguages.size() == 1,
                "compact countries/langs");
        check(cr.topCheckers.size() == 1
                && "Alice".equals(cr.topCheckers.get(0)[0]),
                "compact topChecker global");
        check(cm.checksToday == 7, "compact checks today");

        // Stats correctness: local today, decimal average, donut
        // centre total, data updated time, podium overall honesty
        Map<String, Object> dated = (Map<String, Object>) Json.parse(
                "{\"totalChecks\":1000,\"checksToday\":999,"
                + "\"updatedAt\":1766361600,"
                + "\"topChecker\":[[\"Alice\",123]],"
                + "\"ranges\":{\"7\":{\"dailyAverageChecks\":12.34,"
                + "\"dailyChecks\":[{\"date\":\"2025-12-21\",\"count\":40},"
                + "{\"date\":\"2025-12-22\",\"count\":55}],"
                + "\"topLanguages\":[[\"en\",700],[\"ar\",300],[\"ru\",50]]}}}");
        Stats.Model dm = Stats.parse(dated);
        check(Stats.checksTodayLocal(dm, "2025-12-22") == 55,
                "checks today local dated entry");
        check(Stats.checksTodayLocal(dm, "2025-12-23") == 0,
                "checks today honest zero after series end");
        check(dm.updatedAt == 1766361600000L,
                "updatedAt epoch seconds to ms");
        Stats.Range dr = dm.ranges.get(7);
        check(Math.abs(dr.dailyAverageExact - 12.34) < 0.001,
                "daily average exact decimal");
        check("12.3".equals(Stats.fmtDailyAverage(12.34)),
                "daily average one decimal");
        check("12".equals(Stats.fmtDailyAverage(12.0)),
                "daily average whole");
        check(Stats.donutTotal(dr.topLanguages) == 1050,
                "donut centre total all languages");
        check(dr.topCheckersOverall,
                "global podium marked overall for range");
        check(!r7.topCheckersOverall,
                "range podium not marked overall");

        // Published relay shape: combined = saved + app, overall
        // = telegram + app, compact daily carries its start date.
        Map<String, Object> relay = (Map<String, Object>) Json.parse(
                "{\"totalUsers\":8402,\"totalChecks\":50005,"
                + "\"totalChecksOverall\":50005,\"telegramChecks\":49105,"
                + "\"apkChecks\":900,\"apkDevices\":120,"
                + "\"banned\":110,\"notBanned\":260,\"blocked\":6,"
                + "\"failed\":4,\"apkBanned\":10,\"apkNotBanned\":60,"
                + "\"apkBlocked\":1,\"apkFailed\":1,"
                + "\"savedChecks\":308,\"savedBanned\":100,"
                + "\"savedNotBanned\":200,\"savedBlocked\":5,"
                + "\"savedFailed\":3,"
                + "\"sources\":{\"overall\":50005,\"app\":900,"
                + "\"other_bot\":7,\"otherBot\":999,"
                + "\"trackedSince\":1766361600},"
                + "\"analytics\":{\"7\":{\"avg\":10.5,\"start\":\"2025-12-20\","
                + "\"daily\":[1,2,3,4,5,6,7],\"mc\":[\"UK\",99],"
                + "\"countries\":[[\"NG\",50],[\"ng\",49],[\"UK\",10]],"
                + "\"langs\":[[\"en\",40],[\"EN\",10],[\"ar\",5]]}}}");
        Stats.Model rm = Stats.parse(relay);
        check(rm.totalChecks == 50005 && rm.telegramChecks == 49105
                && rm.appChecks == 900, "relay overall/telegram/app");
        check(rm.banned == 110 && rm.notBanned == 260
                && rm.blocked == 6 && rm.failed == 4,
                "relay combined classification");
        check(rm.savedBanned == 100 && rm.appBanned == 10
                && rm.savedBlocked == 5 && rm.appBlocked == 1,
                "relay saved and app parts kept apart");
        check(rm.sources.get("other_bot") == 7L,
                "source alias never overwrites published figure");
        check(rm.sourcesSince == 1766361600000L,
                "trackedSince seconds normalized to ms");
        Stats.Range rr = rm.ranges.get(7);
        check(rr != null && "2025-12-20".equals(rr.dailyDates.get(0))
                && "2025-12-26".equals(rr.dailyDates.get(6)),
                "compact daily dates from start");
        check(Stats.checksTodayLocal(rm, "2025-12-26") == 7
                && Stats.checksTodayLocal(rm, "2025-12-27") == 0,
                "compact checks today by local date, not last entry");
        check("GB".equals(rr.mostCountryCode)
                && rr.mostCountryCount == 99,
                "most country UK canonicalized to GB");
        check(rr.topCountries.size() == 2
                && "NG".equals(rr.topCountries.get(0)[0])
                && "99".equals(rr.topCountries.get(0)[1])
                && "GB".equals(rr.topCountries.get(1)[0]),
                "duplicate country rows merged exactly");
        check(rr.topLanguages.size() == 2
                && Stats.donutTotal(rr.topLanguages) == 55,
                "duplicate language rows merged, donut total exact");
        check(Math.abs(rr.dailyAverageExact - 10.5) < 0.001
                && rr.dailyAverage == 11,
                "daily average exact and rounded, not truncated");

        // Exact reconstruction only when every part is known.
        Map<String, Object> parts = (Map<String, Object>) Json.parse(
                "{\"telegramChecks\":100,\"apkChecks\":20,"
                + "\"savedBanned\":3,\"apkBanned\":2,"
                + "\"savedNotBanned\":4,\"savedBlocked\":1,"
                + "\"savedFailed\":0}");
        Stats.Model pm = Stats.parse(parts);
        check(pm.totalChecks == 120, "overall from both parts");
        check(pm.banned == 5, "combined from saved + app");
        check(pm.notBanned == -1 && pm.blocked == -1,
                "one part alone is not combined");
        check(pm.savedChecks == 8, "saved total from all saved parts");
        Map<String, Object> onePart = (Map<String, Object>) Json.parse(
                "{\"telegramChecks\":100}");
        check(Stats.parse(onePart).totalChecks == -1,
                "telegram part alone is not overall");

        // Malformed counts are absent, never truncated or zeroed.
        Map<String, Object> bad = (Map<String, Object>) Json.parse(
                "{\"totalChecks\":-5,\"totalUsers\":12.9,"
                + "\"ranges\":{\"7\":{\"daily\":[3,-2,4],"
                + "\"countries\":[[\"NG\",-1],[\"GH\",\"x\"],[\"\",5],"
                + "[\"KE\",9]],\"langs\":[[\"en\",null]]}}}");
        Stats.Model bm = Stats.parse(bad);
        check(bm.totalChecks == -1 && bm.totalUsers == -1,
                "negative/fractional totals absent");
        Stats.Range br = bm.ranges.get(7);
        check(br.daily.size() == 2 && br.daily.get(0) == 3
                && br.daily.get(1) == 4,
                "negative daily entry dropped");
        check(br.topCountries.size() == 1
                && "KE".equals(br.topCountries.get(0)[0])
                && br.topLanguages.isEmpty(),
                "bad pair rows dropped, no invented zeros");
        check(br.dailyAverageExact == -1,
                "short series does not establish range average");

        // I18n: new keys in all 21 languages, no APK wording
        String[] keys = {"live_stats", "top_checkers", "top_countries",
                "language_stats",
                "full_details", "banned_on", "checked_at", "violation_type",
                "violation_reason", "daily_average", "daily_activity"};
        for (String code : I18n.CODES) {
            for (String key : keys) {
                String v = I18n.t(code, key);
                check(v != null && !v.isEmpty() && !v.equals(key),
                        "i18n " + code + "/" + key);
            }
        }
        System.out.println("StatsTest: " + passed + " passed");
    }
}
