package com.venombanchecker.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** JVM tests for Updater: manifest, decision, throttling, hashing. */
public class UpdaterTest {
    static int passed = 0, failed = 0;

    static void ok(boolean cond, String label) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL: " + label); }
    }

    static void eq(Object expected, Object actual, String label) {
        boolean same = expected == null ? actual == null : expected.equals(actual);
        if (same) { passed++; }
        else {
            failed++;
            System.out.println("FAIL: " + label + " expected=<" + expected
                    + "> actual=<" + actual + ">");
        }
    }

    static String manifestJson(int latest, String name, int min, boolean mandatory,
                               long size, String sha) {
        return "{\"latestVersionCode\":" + latest
                + ",\"latestVersionName\":\"" + name + "\""
                + ",\"minSupportedVersionCode\":" + min
                + ",\"apkUrl\":\"https://app8814155035.tgcloud.ai/venom-ban-checker.bin\""
                + ",\"apkSize\":" + size
                + ",\"apkSha256\":\"" + sha + "\""
                + ",\"releaseNotes\":\"In-app updates are here.\""
                + ",\"mandatory\":" + mandatory + "}";
    }

    public static void main(String[] args) throws Exception {
        String sha = Updater.sha256Hex("venom".getBytes(StandardCharsets.UTF_8));
        eq(64, sha.length(), "sha256 hex length");
        eq("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                Updater.sha256Hex("abc".getBytes(StandardCharsets.UTF_8)),
                "sha256 known vector");
        ok(Updater.isSha256(sha), "valid sha accepted");
        ok(!Updater.isSha256("xyz"), "short sha rejected");
        ok(!Updater.isSha256(null), "null sha rejected");

        // ---- manifest parsing ----
        Updater.Manifest m = Updater.parseManifest(
                manifestJson(6, "3.2", 5, false, 123456, sha));
        ok(m != null, "valid manifest parses");
        eq(6, m.latestVersionCode, "latest code");
        eq("3.2", m.latestVersionName, "latest name");
        eq(5, m.minSupportedVersionCode, "min supported");
        eq(123456L, m.apkSize, "apk size");
        eq(sha, m.apkSha256, "apk sha");
        eq("In-app updates are here.", m.releaseNotes, "release notes");
        ok(!m.mandatory, "mandatory false");
        ok(Updater.parseManifest(null) == null, "null manifest rejected");
        ok(Updater.parseManifest("not json") == null, "garbage rejected");
        ok(Updater.parseManifest("{}") == null, "empty object rejected");
        ok(Updater.parseManifest(manifestJson(0, "3.2", 5, false, 10, sha)) == null,
                "zero latest rejected");
        ok(Updater.parseManifest(manifestJson(6, "3.2", 5, false, 0, sha)) == null,
                "zero size rejected");
        ok(Updater.parseManifest(manifestJson(6, "3.2", 5, false, 10, "bad")) == null,
                "bad sha rejected");
        String http = manifestJson(6, "3.2", 5, false, 10, sha)
                .replace("https://", "http://");
        ok(Updater.parseManifest(http) == null, "non-https apk url rejected");
        String upperSha = manifestJson(6, "3.2", 5, false, 10, sha.toUpperCase());
        eq(sha, Updater.parseManifest(upperSha).apkSha256, "sha normalised lowercase");
        String noNotes = "{\"latestVersionCode\":7,\"latestVersionName\":\"3.3\","
                + "\"apkUrl\":\"https://example.com/a.bin\",\"apkSize\":10,"
                + "\"apkSha256\":\"" + sha + "\"}";
        Updater.Manifest bare = Updater.parseManifest(noNotes);
        ok(bare != null && bare.minSupportedVersionCode == 0
                && !bare.mandatory && bare.releaseNotes.isEmpty(),
                "optional fields default safely");

        // ---- decisions ----
        eq(Updater.DECISION_NONE, Updater.decision(6, m), "already latest");
        eq(Updater.DECISION_NONE, Updater.decision(7, m), "newer than manifest");
        eq(Updater.DECISION_OPTIONAL, Updater.decision(5, m),
                "v3.1 to v3.2 is optional (min supported 5)");
        eq(Updater.DECISION_FORCED, Updater.decision(4, m),
                "below min supported is forced");
        Updater.Manifest forced = Updater.parseManifest(
                manifestJson(6, "3.2", 5, true, 10, sha));
        eq(Updater.DECISION_FORCED, Updater.decision(5, forced),
                "mandatory flag forces");
        eq(Updater.DECISION_NONE, Updater.decision(5, null), "null manifest none");

        // ---- immediacy (v5.2.0): every launch, session Later ----
        long now = 1_000_000_000_000L;
        ok(Updater.launchCheckDue(now, 0), "launch check first time");
        ok(Updater.launchCheckDue(now, now - 60_000),
                "launch check even 1 minute after last (no 6h throttle)");
        ok(Updater.launchCheckDue(now, now),
                "launch check even same instant (every open)");
        ok(!Updater.hourlyRecheckDue(now, now - 60_000),
                "hourly recheck not due after 1 minute");
        ok(Updater.hourlyRecheckDue(now, now - Updater.HOURLY_RECHECK_MS),
                "hourly recheck due after 1 hour open");
        ok(Updater.hourlyRecheckDue(now, 0),
                "hourly recheck due when never checked");
        // Popup / session Later
        ok(Updater.shouldPopup(Updater.DECISION_OPTIONAL, false, 0, 16),
                "optional update popups on open");
        ok(!Updater.shouldPopup(Updater.DECISION_OPTIONAL, false, 16, 16),
                "Later hides same version this session only");
        ok(Updater.shouldPopup(Updater.DECISION_OPTIONAL, false, 16, 17),
                "even newer version popups same session");
        ok(Updater.shouldPopup(Updater.DECISION_OPTIONAL, true, 16, 16),
                "manual check always popups");
        ok(Updater.shouldPopup(Updater.DECISION_FORCED, false, 16, 16),
                "forced always popups, Later cannot hide it");
        ok(!Updater.shouldPopup(Updater.DECISION_NONE, true, 0, 16),
                "no update, no popup");
        // Next open = fresh session dismissal (0) popups again,
        // however soon after the last Later.
        ok(Updater.shouldPopup(Updater.DECISION_OPTIONAL, false, 0, 16),
                "next open popups again (no 24h dismissal)");

        // ---- verification ----
        ok(Updater.verify(123456, sha, m), "size+sha match verifies");
        ok(!Updater.verify(123455, sha, m), "wrong size rejected");
        ok(!Updater.verify(123456, Updater.sha256Hex(new byte[]{1}), m),
                "wrong sha rejected");
        ok(!Updater.verify(123456, null, m), "null sha rejected");
        ok(!Updater.verify(123456, sha, null), "null manifest rejected");

        // ---- download verification against a local file:// style check
        // is not possible (https only), so verify the .part cleanup
        // contract via a bad URL: nothing installable is left behind.
        File dir = Files.createTempDirectory("updater-test").toFile();
        File dest = new File(dir, "venom-ban-checker-6.apk");
        Updater.Manifest bad = Updater.parseManifest(
                manifestJson(6, "3.2", 5, false, 10, sha));
        bad.apkUrl = "https://127.0.0.1:9/nope.bin";
        boolean threw = false;
        try {
            Updater.downloadApk(bad, dest, null);
        } catch (Exception e) {
            threw = true;
        }
        ok(threw, "unreachable download throws");
        ok(!dest.exists(), "no installable file after failed download");
        ok(!new File(dir, dest.getName() + ".part").exists(),
                "no .part left after failed download");

        // ---- size formatting ----
        eq("512 B", Updater.fmtSize(512), "bytes format");
        eq("637 KB", Updater.fmtSize(652288), "kb format");
        eq("1.5 MB", Updater.fmtSize(1572864), "mb format");

        // ---- whatsNew manifest field (v3.4, backward compatible) ----
        String withWhatsNew = manifestJson(8, "3.4", 5, false, 123456, sha)
                .replace("\"mandatory\":false}",
                        "\"mandatory\":false,\"whatsNew\":[\"One\",\"Two\",3,\"\",\"Three\"]}");
        Updater.Manifest wn = Updater.parseManifest(withWhatsNew);
        ok(wn != null, "manifest with whatsNew parses");
        eq(3, wn.whatsNew.size(), "whatsNew keeps only non-empty strings");
        eq("One", wn.whatsNew.get(0), "whatsNew first item");
        eq(3, Updater.highlightsFor(wn).size(), "highlights prefer whatsNew");
        Updater.Manifest noWn = Updater.parseManifest(
                manifestJson(8, "3.4", 5, false, 123456, sha));
        ok(noWn.whatsNew.isEmpty(), "absent whatsNew is empty, manifest still valid");
        eq(1, Updater.highlightsFor(noWn).size(),
                "highlights fall back to release notes");
        String badWhatsNew = manifestJson(8, "3.4", 5, false, 123456, sha)
                .replace("\"mandatory\":false}",
                        "\"mandatory\":false,\"whatsNew\":\"nope\",\"futureField\":123}");
        Updater.Manifest badWn = Updater.parseManifest(badWhatsNew);
        ok(badWn != null && badWn.whatsNew.isEmpty(),
                "wrong-type whatsNew + unknown fields ignored");
        String manyWhatsNew = manifestJson(8, "3.4", 5, false, 123456, sha)
                .replace("\"mandatory\":false}",
                        "\"mandatory\":false,\"whatsNew\":[\"a\",\"b\",\"c\",\"d\",\"e\",\"f\",\"g\"]}");
        eq(6, Updater.parseManifest(manyWhatsNew).whatsNew.size(),
                "whatsNew capped at 6");

        // ---- What's New once-per-version logic ----
        eq(Updater.WHATS_NEW_SHOW, Updater.whatsNewAction(7, 8, true),
                "updated user sees What's New");
        eq(Updater.WHATS_NEW_SHOW, Updater.whatsNewAction(0, 8, true),
                "pre-3.4 existing user sees What's New");
        eq(Updater.WHATS_NEW_SKIP_MARK, Updater.whatsNewAction(0, 8, false),
                "fresh install skips What's New");
        eq(Updater.WHATS_NEW_NONE, Updater.whatsNewAction(8, 8, true),
                "already seen this version");
        eq(Updater.WHATS_NEW_NONE, Updater.whatsNewAction(9, 8, true),
                "seen newer version stays quiet");
        eq(3, Updater.builtInWhatsNew(22).size(),
                "5.5.x built-in highlights");
        ok("whats_new_550_1".equals(
                Updater.builtInWhatsNew(22).get(0)),
                "5.5.x highlights are i18n keys");
        eq(3, Updater.resolveWhatsNew(null, 22).size(),
                "resolve falls back to built-in");
        eq(2, Updater.resolveWhatsNew(null, 8).size(),
                "resolve generic keys for old versions");
        eq(1, Updater.resolveWhatsNew(
                java.util.Collections.singletonList("Stored"), 8).size(),
                "resolve prefers stored manifest notes");
        ok(!Updater.resolveWhatsNew(null, 99).isEmpty(),
                "resolve never returns empty screen");

        // ---- auto-download: Wi-Fi or mobile data alike ----
        eq(Updater.ACTION_AUTO_DOWNLOAD, Updater.autoAction(
                Updater.DECISION_OPTIONAL, false),
                "optional auto-downloads");
        eq(Updater.ACTION_AUTO_DOWNLOAD, Updater.autoAction(
                Updater.DECISION_FORCED, false),
                "forced auto-downloads");
        eq(Updater.ACTION_READY, Updater.autoAction(
                Updater.DECISION_OPTIONAL, true),
                "already downloaded goes straight to install");
        eq(Updater.ACTION_READY, Updater.autoAction(
                Updater.DECISION_FORCED, true),
                "forced already downloaded ready, no re-download");
        eq(Updater.ACTION_MANUAL_POPUP, Updater.autoAction(
                Updater.DECISION_NONE, true),
                "no update, no action");
        ok(!Updater.builtInWhatsNew(15).isEmpty(),
                "5.2.0 built-in What's New highlights");

        // ---- stale update file cleanup ----
        eq(8, Updater.updateFileVersionCode("venom-ban-checker-8.apk"),
                "update file version parsed");
        eq(8, Updater.updateFileVersionCode("venom-ban-checker-8.apk.part"),
                "partial update file version parsed");
        eq(-1, Updater.updateFileVersionCode("other.apk"), "foreign file ignored");
        eq(-1, Updater.updateFileVersionCode("venom-ban-checker-x.apk"),
                "non-numeric version ignored");
        ok(Updater.isStaleUpdateFile("venom-ban-checker-7.apk", 8, 0),
                "installed version file is stale");
        ok(!Updater.isStaleUpdateFile("venom-ban-checker-9.apk", 8, 0),
                "future download kept when keeping all");
        ok(!Updater.isStaleUpdateFile("venom-ban-checker-9.apk", 8, 9),
                "kept version not stale");
        ok(Updater.isStaleUpdateFile("venom-ban-checker-9.apk", 8, 10),
                "superseded download is stale");
        ok(!Updater.isStaleUpdateFile("history.csv", 8, 9),
                "unrelated files never stale");

        // ---- already-downloaded verification ----
        File readyFile = new File(dir, "venom-ban-checker-8.apk");
        Files.write(readyFile.toPath(), "venom".getBytes(StandardCharsets.UTF_8));
        Updater.Manifest readyManifest = Updater.parseManifest(
                manifestJson(8, "3.4", 5, false, 5, sha));
        ok(Updater.isDownloadedVerified(readyFile, readyManifest),
                "intact downloaded file verified");
        Files.write(readyFile.toPath(), "venox".getBytes(StandardCharsets.UTF_8));
        ok(!Updater.isDownloadedVerified(readyFile, readyManifest),
                "corrupted downloaded file rejected");
        ok(!Updater.isDownloadedVerified(
                new File(dir, "missing.apk"), readyManifest),
                "missing file not verified");

        // ---- package verification reasons (v5.3.2) ----
        java.util.Set<String> signerA =
                new java.util.HashSet<>(java.util.Arrays.asList("AA", "BB"));
        java.util.Set<String> signerB =
                new java.util.HashSet<>(java.util.Arrays.asList("bb"));
        java.util.Set<String> signerC =
                new java.util.HashSet<>(java.util.Arrays.asList("CC"));
        java.util.Set<String> noSigner = new java.util.HashSet<>();
        eq(Updater.PKG_OK, Updater.verifyPackageReason(
                "com.x", 20, signerA, "com.x", 20, signerB, false),
                "signer set intersection ok regardless of order");
        eq(Updater.PKG_WRONG_SIGNER, Updater.verifyPackageReason(
                "com.x", 20, signerC, "com.x", 20, signerB, true),
                "reported different signer always refused");
        eq(Updater.PKG_OK, Updater.verifyPackageReason(
                "com.x", 20, noSigner, "com.x", 20, signerB, true),
                "archive signer unavailable + hash verified ok");
        eq(Updater.PKG_WRONG_SIGNER, Updater.verifyPackageReason(
                "com.x", 20, noSigner, "com.x", 20, signerB, false),
                "archive signer unavailable without hash refused");
        eq(Updater.PKG_WRONG_APP, Updater.verifyPackageReason(
                "com.y", 20, signerA, "com.x", 20, signerB, true),
                "wrong package refused");
        eq(Updater.PKG_WRONG_VERSION, Updater.verifyPackageReason(
                "com.x", 19, signerA, "com.x", 20, signerB, true),
                "wrong version refused");
        eq(Updater.PKG_UNREADABLE, Updater.verifyPackageReason(
                null, 20, signerA, "com.x", 20, signerB, true),
                "unreadable archive refused");

        System.out.println("UpdaterTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }
}
