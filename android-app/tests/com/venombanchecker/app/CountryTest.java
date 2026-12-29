package com.venombanchecker.app;

/**
 * JVM tests: country behavior mirrors the Mini App exactly.
 * The country the user picked himself is always respected
 * (including +93); pasting/typing a complete international
 * number reads its country code first and switches to it.
 */
public class CountryTest {
    private static int passed = 0;

    private static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    public static void main(String[] args) {
        // The saved default is the launch country. Only an
        // explicit manual pick / default setting changes it;
        // checking or pasting a foreign number never does.
        check("AF".equals(Countries.initialIso("AF", null)),
                "legacy manual pick +93 respected with no default");
        check("NG".equals(Countries.initialIso("GH", "NG")),
                "foreign check/paste never overrides saved default");
        check("AF".equals(Countries.initialIso("GH", "AF")),
                "explicit default +93 respected over foreign check");
        check("GH".equals(Countries.initialIso(null, "GH")),
                "explicit default respected");
        check("AF".equals(Countries.initialIso("af", null)),
                "picked iso case-normalized");
        check("GB".equals(Countries.initialIso(null, "UK")),
                "UK alias canonicalizes to GB default");
        check("GB".equals(Countries.normalizeIso(" uk ")),
                "normalize trims, cases and aliases");
        check(Countries.normalizeIso("XX") == null
                && Countries.normalizeIso(null) == null
                && Countries.normalizeIso("") == null,
                "unknown iso stays unknown, never substituted");
        // Fresh install, no pick yet: Mini App initial (Nigeria),
        // never locale or first-in-list (+93 is first in the list).
        check("NG".equals(Countries.initialIso(null, null)),
                "fresh install starts Nigeria like Mini App");
        check("NG".equals(Countries.initialIso("XX", "")),
                "unknown stored values fall back to initial");

        // Complete-number paste/type reads country code first.
        String[] ng = Countries.detectInput("2348012345678");
        check(ng != null && "NG".equals(ng[0]), "paste +234 switches Nigeria");
        String[] af = Countries.detectInput("93701234567");
        check(af != null && "AF".equals(af[0]), "paste +93 switches Afghanistan");
        String[] us = Countries.detectInput("12025550123");
        check(us != null && "1".equals(us[2]), "paste +1 switches NANP");
        String[] bs = Countries.detectInput("12425550123");
        check(bs != null && "1242".equals(bs[2]),
                "longest code wins over +1");
        String[] gb = Countries.detectInput("447911123456");
        check(gb != null && "GB".equals(gb[0]), "paste +44 switches UK");
        // Mini App switch point: only from 7 digits.
        check(Countries.detectInput("234801") == null,
                "no switch before 7 digits");
        check(Countries.detectInput("2348012") != null,
                "switch from 7 digits like Mini App");
        check(Countries.detectInput("") == null, "empty no switch");
        check(Countries.detectInput(null) == null, "null no switch");

        // Paste cleaning feeding detection: 00 and spaced forms.
        check("+1234567890".equals(
                Inputs.cleanPhonePaste("00234 801 234 5678")),
                "00 paste becomes +234 complete");
        check("+1234567890".equals(
                Inputs.cleanPhonePaste("+234 801 234 5678")),
                "spaced paste keeps every digit");
        check("+93701234567".equals(
                Inputs.cleanPhonePaste("+93 70 123 4567")),
                "spaced +93 paste keeps every digit");

        System.out.println("CountryTest: " + passed + " passed");
    }
}
