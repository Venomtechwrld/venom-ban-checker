package com.venombanchecker.app;

/** JVM tests for Inputs: numbers-only phone/bulk/search, 1–75 one-line name. */
public class InputsTest {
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

    static String repeat(char c, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(c);
        return b.toString();
    }

    public static void main(String[] args) {
        // ---- single phone: letters never enter ----
        eq("", Inputs.filterPhoneInsert("abcXYZ", "", 0, 0), "letters typed are rejected");
        eq("8012345678", Inputs.cleanPhonePaste("call 8012345678 now"),
                "letters stripped from paste");
        eq("+1234567890", Inputs.cleanPhonePaste("+234 801 234 5678"),
                "spaces cleaned, leading + kept");
        eq("+14155550123", Inputs.cleanPhonePaste("+1 (415) 555-0123"),
                "parentheses/dashes cleaned");
        eq("08012345678", Inputs.cleanPhonePaste("0801.234.5678"), "dots cleaned");
        eq("+442071234567", Inputs.cleanPhonePaste("0044 20 7123 4567"),
                "00 prefix becomes +");
        eq("234801", Inputs.filterPhoneInsert("234+801", "", 0, 0),
                "plus in the middle is dropped");
        eq("801", Inputs.filterPhoneInsert("+801", "234", 3, 3),
                "plus not at start is dropped");
        eq("801", Inputs.filterPhoneInsert("801", "+234", 4, 4),
                "digits append after existing +number");
        eq("", Inputs.filterPhoneInsert("+", "+234", 0, 0),
                "second plus is dropped");
        eq("+234", Inputs.cleanPhonePaste("  +234"), "leading spaces before + cleaned");
        eq("123456789012345", Inputs.cleanPhonePaste("12345678901234567890"),
                "capped at 15 digits");
        eq("+123456789012345", Inputs.cleanPhonePaste("+12345678901234567890"),
                "plus plus 15 digits max");
        eq("12", Inputs.filterPhoneInsert("123456789012345", "9999999999999", 13, 13),
                "cap counts existing digits");
        eq("8012345678", Inputs.filterPhoneInsert("8012345678", "abc", 0, 3),
                "replacing a selection works");
        eq("", Inputs.cleanPhonePaste(null), "null paste is empty");
        eq("", Inputs.cleanPhonePaste("no digits here!"), "no-digit paste is empty");

        // ---- history search: digits only ----
        eq("234801", Inputs.filterDigitsInsert("+234 801 abc", "", 0, 0),
                "search keeps digits only");
        eq("123456789012345", Inputs.filterDigitsInsert("1234567890123456", "", 0, 0),
                "search capped at 15 digits");

        // ---- bulk: digits, +, separators only ----
        eq("+1234567890\n+233241234567",
                Inputs.cleanBulkPaste("+1234567890\n+233241234567"),
                "bulk lines kept");
        eq("234801, 233241; 14155550123",
                Inputs.cleanBulkPaste("234801, 233241; 14155550123"),
                "bulk separators kept");
        eq(" 8012345678\n 233241234567",
                Inputs.cleanBulkPaste("John: 8012345678\nMary: 233241234567"),
                "bulk letters stripped");
        eq("+234801\n+233241", Inputs.cleanBulkPaste("+234801\r\n+233241"),
                "bulk CRLF normalized");
        eq("234801", Inputs.cleanBulkPaste("234+801"), "bulk mid-number plus dropped");
        eq("+234801 +233241", Inputs.cleanBulkPaste("+234801 +233241"),
                "bulk plus after separator kept");
        eq("", Inputs.cleanBulkPaste("hello world".replace(" ", "")),
                "bulk pure letters rejected");
        ok(Inputs.cleanBulkPaste(repeat('9', 5000)).length() == Inputs.BULK_MAX_CHARS,
                "bulk length capped");

        // ---- name: one line, 1-75 ----
        eq("Venom King", Inputs.cleanName("Venom King"), "normal name kept");
        eq("John Doe", Inputs.cleanName("John\nDoe"), "newline becomes one line");
        eq("John Doe", Inputs.cleanName("John\r\nDoe"), "CRLF becomes one line");
        eq("John Doe", Inputs.cleanName("  John   Doe  "), "trimmed and collapsed");
        eq(repeat('a', 75), Inputs.cleanName(repeat('a', 200)),
                "name capped at 75");
        eq(repeat('a', 75), Inputs.displayName(repeat('a', 300)),
                "old over-long stored name truncated for display");
        eq("", Inputs.cleanName("   \n  "), "blank name cleans to empty");
        eq("", Inputs.cleanName(null), "null name is empty");
        ok(Inputs.isValidName("A"), "1-char name valid");
        ok(Inputs.isValidName(repeat('a', 75)), "75-char name valid");
        ok(!Inputs.isValidName(""), "empty name invalid");
        ok(!Inputs.isValidName("   "), "spaces-only name invalid");
        eq("abc", Inputs.filterNameInsert("abc", repeat('x', 72), 72, 72),
                "name filter fills to 75");
        eq("", Inputs.filterNameInsert("abc", repeat('x', 75), 75, 75),
                "name filter blocks beyond 75");
        eq("ab cd", Inputs.filterNameInsert("ab\ncd", "", 0, 0),
                "name paste newline cleaned");
        eq(repeat('b', 75), Inputs.filterNameInsert(repeat('b', 100), "", 0, 0),
                "name paste capped at 75");
        eq("Z", Inputs.filterNameInsert("Z", repeat('x', 75), 0, 1),
                "name replacement at cap works");

        // ---- regression: complete international paste never truncated ----
        // (2026-12-22: Mini App maxlength ate the last digits of a
        // spaced +234 paste; the app must never do the same.)
        eq("+1234567890", Inputs.cleanPhonePaste("+234 801 234 5678"),
                "regression +234 13-digit spaced paste complete");
        eq("+1234567890", Inputs.cleanPhonePaste("+234-801-234-5678"),
                "regression +234 dashed paste complete");
        eq("+1234567890", Inputs.cleanPhonePaste("+234 (801) 234 5678"),
                "regression +234 bracket paste complete");
        eq("+1234567890", Inputs.cleanPhonePaste("00234 801 234 5678"),
                "regression 00234 paste complete");
        eq("+971501234567", Inputs.cleanPhonePaste("+971 50 123 4567"),
                "regression +971 paste complete");
        eq("+123456789012345", Inputs.cleanPhonePaste("+123 456 789 012 345"),
                "regression 15-digit max paste complete");
        eq("08012345678", Inputs.cleanPhonePaste("0801 234 5678"),
                "regression trunk-0 national paste complete");
        eq("2348012345678", Inputs.filterDigitsInsert("+234 801 234 5678", "", 0, 0),
                "regression history search paste complete");
        eq("+1234567890\n+14155550123",
                Inputs.cleanBulkPaste("+234 801 234 5678\n+1 415 555 0123")
                        .replace(" ", ""),
                "regression bulk full numbers complete");
        // Typing the full international number digit by digit.
        String typed = "";
        String full = "+1234567890";
        for (int i = 0; i < full.length(); i++) {
            typed += Inputs.filterPhoneInsert(
                    full.substring(i, i + 1), typed, typed.length(), typed.length());
        }
        eq(full, typed, "regression typing full international complete");

        System.out.println("InputsTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
