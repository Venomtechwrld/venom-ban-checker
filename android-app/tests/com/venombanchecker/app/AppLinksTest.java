package com.venombanchecker.app;

/** JVM tests for AppLinks: claimed hosts + safe ?number= prefill. */
public class AppLinksTest {
    static int passed = 0, failed = 0;

    static void eq(String expected, String actual, String label) {
        if (expected.equals(actual)) { passed++; }
        else {
            failed++;
            System.out.println("FAIL: " + label + " expected=<" + expected
                    + "> actual=<" + actual + ">");
        }
    }

    static void ok(boolean cond, String label) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL: " + label); }
    }

    public static void main(String[] args) {
        // ---- claimed hosts: exactly the eight manifest hosts ----
        ok(AppLinks.HOSTS.length == 8, "eight claimed hosts");
        for (String host : AppLinks.HOSTS) {
            ok(AppLinks.isAppLink("https", host),
                    "https claimed: " + host);
            ok(!AppLinks.isAppLink("http", host),
                    "http rejected: " + host);
        }
        ok(AppLinks.isAppLink("HTTPS", "CHECK.VENOMTECHWRLD.NAME.NG"),
                "scheme/host case-insensitive");
        ok(!AppLinks.isAppLink("https", "evil.venomtechwrld.name.ng"),
                "unclaimed subdomain rejected");
        ok(!AppLinks.isAppLink("https",
                "check.venomtechwrld.name.ng.evil.example"),
                "lookalike suffix host rejected");
        ok(!AppLinks.isAppLink("https", "venomtechwrld.name.ng.evil.example"),
                "root lookalike rejected");
        ok(!AppLinks.isAppLink("https", null), "null host rejected");
        ok(!AppLinks.isAppLink(null, "check.venomtechwrld.name.ng"),
                "null scheme rejected");
        ok(!AppLinks.isAppLink("tg", "check.venomtechwrld.name.ng"),
                "non-https scheme rejected");

        // ---- ?number= prefill cleaning ----
        eq("+14155550123", AppLinks.cleanNumberQuery("+14155550123"),
                "full international number kept");
        eq("+14155550123", AppLinks.cleanNumberQuery("+1 (415) 555-0123"),
                "separators cleaned");
        eq("+442071234567", AppLinks.cleanNumberQuery("0044 20 7123 4567"),
                "00 prefix becomes +");
        eq("4155550123", AppLinks.cleanNumberQuery("415.555.0123"),
                "national number kept as typed");
        eq("+14155550123", AppLinks.cleanNumberQuery("  +14155550123  "),
                "surrounding spaces trimmed");

        // ---- unsafe values rejected whole, never extracted/truncated ----
        eq("", AppLinks.cleanNumberQuery(null), "null rejected");
        eq("", AppLinks.cleanNumberQuery(""), "empty rejected");
        eq("", AppLinks.cleanNumberQuery("   "), "blank rejected");
        eq("", AppLinks.cleanNumberQuery("call14155550123"),
                "letters rejected whole");
        eq("", AppLinks.cleanNumberQuery("+14155550123;drop"),
                "punctuation payload rejected");
        eq("", AppLinks.cleanNumberQuery("+14155550123x9"),
                "extension marker rejected");
        eq("", AppLinks.cleanNumberQuery("415+5550123"),
                "plus not at start rejected");
        eq("", AppLinks.cleanNumberQuery("++14155550123"),
                "double plus rejected");
        eq("", AppLinks.cleanNumberQuery("+1234567890123456"),
                "over 15 digits rejected, not truncated");
        eq("", AppLinks.cleanNumberQuery("+14155550123 +442071234567"),
                "two numbers rejected, not merged");
        eq("", AppLinks.cleanNumberQuery("1234"),
                "too short to prefill");
        eq("", AppLinks.cleanNumberQuery(
                "+1 415 555 0123 4567 8901 2345 6789"),
                "over-long raw value rejected");

        System.out.println("AppLinksTest: " + passed + " passed, "
                + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
