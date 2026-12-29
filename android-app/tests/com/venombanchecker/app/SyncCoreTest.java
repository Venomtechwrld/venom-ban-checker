package com.venombanchecker.app;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JVM tests for Telegram sync helpers. Fictional data only. */
public final class SyncCoreTest {
    private static int passed = 0;

    private static void ok(boolean condition, String name) {
        if (!condition) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> chunk(String responseId, int seq,
                                             int total, String part) {
        return map("type", "app_response_chunk", "responseId", responseId,
                "seq", seq, "total", total, "part", part);
    }

    public static void main(String[] args) throws Exception {
        // Hashes and topic derivation.
        ok("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
                .equals(SyncCore.sha256Hex("abc")), "sha256 known vector");
        String tokenA = SyncCore.randomUrlToken(new SecureRandom(), 32);
        String tokenB = SyncCore.randomUrlToken(new SecureRandom(), 32);
        ok(tokenA.length() == 43 && SyncCore.validSessionToken(tokenA),
                "session token shape");
        ok(SyncCore.topicForSessionToken(tokenA).startsWith("venom-app-")
                && SyncCore.topicForSessionToken(tokenA).length()
                        == "venom-app-".length() + 32,
                "topic shape");
        ok(SyncCore.topicForSessionToken(tokenA)
                .equals(SyncCore.topicForSessionToken(tokenA))
                && !SyncCore.topicForSessionToken(tokenA)
                        .equals(SyncCore.topicForSessionToken(tokenB)),
                "topic stable and per-session");
        String code = SyncCore.randomUrlToken(new SecureRandom(), 24);
        ok(code.length() == 32 && SyncCore.validCode(code), "code shape");
        ok(SyncCore.validEventId(
                SyncCore.randomEventId(new SecureRandom())),
                "event id shape");
        ok(!SyncCore.validCode("short")
                && !SyncCore.validSessionToken("bad token with spaces!!"),
                "invalid code/token rejected");

        // Base64 round trips, url-safe and invalid input.
        byte[] raw = new byte[]{0, 1, 2, (byte) 250, (byte) 251,
                (byte) 252, 62, 63, 64};
        ok(Arrays.equals(raw,
                SyncCore.base64Decode(SyncCore.base64Encode(raw))),
                "base64 round trip");
        String url = SyncCore.base64UrlEncode(raw);
        ok(!url.contains("+") && !url.contains("/") && !url.contains("=")
                && Arrays.equals(raw, SyncCore.base64Decode(url)),
                "base64url round trip");
        ok(SyncCore.base64Decode("not base64!") == null
                && SyncCore.base64Decode("a") == null,
                "invalid base64 rejected");

        // Encrypted envelope round trip, tamper and wrong key.
        byte[] key = new byte[32];
        byte[] otherKey = new byte[32];
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(key);
        new SecureRandom().nextBytes(otherKey);
        new SecureRandom().nextBytes(iv);
        String envelope = SyncCore.encryptEnvelope(
                "{\"kind\":\"sync_ack\"}", key, iv);
        ok(envelope.startsWith("v1."), "envelope prefix");
        ok("{\"kind\":\"sync_ack\"}".equals(
                SyncCore.decryptEnvelope(envelope, key)),
                "envelope round trip");
        ok(SyncCore.decryptEnvelope(envelope, otherKey) == null,
                "wrong key rejected");
        String tampered = envelope.substring(0, envelope.length() - 4)
                + "AAAA";
        ok(SyncCore.decryptEnvelope(tampered, key) == null,
                "tampered envelope rejected");
        ok(SyncCore.decryptEnvelope("plain", key) == null
                && SyncCore.decryptEnvelope(null, key) == null,
                "non-envelope rejected");

        // Chunk assembly: out of order, duplicates, incomplete.
        Map<String, Object> response = map("v", 1, "kind", "sync_ack",
                "ok", true, "inReplyTo", "evt-1");
        String encoded = SyncCore.base64Encode(
                Json.write(response).getBytes(StandardCharsets.UTF_8));
        int third = encoded.length() / 3;
        String part0 = encoded.substring(0, third);
        String part1 = encoded.substring(third, third * 2);
        String part2 = encoded.substring(third * 2);
        SyncCore.ChunkAssembler assembler = new SyncCore.ChunkAssembler();
        ok(assembler.add(chunk("r1", 2, 3, part2)) == null,
                "chunk incomplete last first");
        ok(assembler.add(chunk("r1", 0, 3, part0)) == null,
                "chunk incomplete");
        ok(assembler.add(chunk("r1", 0, 3, part0)) == null,
                "duplicate chunk ignored");
        Map<String, Object> assembled =
                assembler.add(chunk("r1", 1, 3, part1));
        ok(assembled != null
                && "sync_ack".equals(Json.str(assembled, "kind"))
                && "evt-1".equals(Json.str(assembled, "inReplyTo"))
                && "r1".equals(Json.str(assembled, "responseId")),
                "chunks assemble with response id");
        ok(assembler.add(chunk("r1", 1, 3, part1)) == null,
                "completed response not repeated");
        ok(assembler.add(map("type", "other")) == null
                && assembler.add(chunk("r2", 5, 3, "x")) == null
                && assembler.add(chunk("r2", 0, 0, "x")) == null,
                "malformed chunks rejected");
        SyncCore.ChunkAssembler conflict = new SyncCore.ChunkAssembler();
        conflict.add(chunk("r3", 0, 2, part0));
        ok(conflict.add(chunk("r3", 1, 3, part1)) == null
                && conflict.pendingGroups() == 1,
                "conflicting total restarts group, never mixes");
        // Regression: a 1-chunk response and a multi-chunk response
        // sharing one responseId (old server login_pending +
        // login_result) must both assemble.
        SyncCore.ChunkAssembler reuse = new SyncCore.ChunkAssembler();
        String pendingEncoded = SyncCore.base64Encode(Json.write(map(
                "kind", "login_pending", "ok", true))
                .getBytes(StandardCharsets.UTF_8));
        Map<String, Object> pendingDone =
                reuse.add(chunk("evt-x", 0, 1, pendingEncoded));
        ok(pendingDone != null
                && "login_pending".equals(Json.str(pendingDone, "kind")),
                "pending assembles under shared id");
        reuse.add(chunk("evt-x", 0, 3, part0));
        reuse.add(chunk("evt-x", 1, 3, part1));
        Map<String, Object> resultDone =
                reuse.add(chunk("evt-x", 2, 3, part2));
        ok(resultDone != null
                && "sync_ack".equals(Json.str(resultDone, "kind")),
                "result assembles after pending under shared id");

        // Record merge: last writer wins, tombstone tie wins.
        List<Map<String, Object>> local = Arrays.asList(
                map("number", "+12025550101", "addedAt", 100L,
                        "updatedAt", 100L, "deleted", false),
                map("number", "12025550102", "addedAt", 100L,
                        "updatedAt", 500L, "deleted", false),
                map("number", "12025550103", "addedAt", 100L,
                        "updatedAt", 300L, "deleted", false));
        List<Map<String, Object>> remote = Arrays.asList(
                map("number", "12025550101", "addedAt", 50L,
                        "updatedAt", 200L, "deleted", true),
                map("number", "12025550102", "addedAt", 50L,
                        "updatedAt", 400L, "deleted", true),
                map("number", "12025550103", "addedAt", 50L,
                        "updatedAt", 300L, "deleted", true),
                map("number", "12025550104", "addedAt", 600L,
                        "updatedAt", 600L, "deleted", false));
        Map<String, Map<String, Object>> merged =
                SyncCore.mergeRecords(local, remote);
        ok(merged.size() == 4, "merge keeps every number");
        ok(Boolean.TRUE.equals(Json.bool(
                merged.get("12025550101"), "deleted")),
                "newer tombstone wins");
        ok(!Boolean.TRUE.equals(Json.bool(
                merged.get("12025550102"), "deleted")),
                "newer local active wins over older tombstone");
        ok(Boolean.TRUE.equals(Json.bool(
                merged.get("12025550103"), "deleted")),
                "tombstone wins a tie");
        ok(!Boolean.TRUE.equals(Json.bool(
                merged.get("12025550104"), "deleted")),
                "remote-only favorite merges in");

        // Settings winner and status/theme mapping.
        ok(SyncCore.remoteSettingWins(100L, 100L)
                && SyncCore.remoteSettingWins(100L, 200L)
                && !SyncCore.remoteSettingWins(200L, 100L),
                "settings last writer wins");
        ok("active".equals(SyncCore.toServerStatus("active"))
                && "failed".equals(SyncCore.toServerStatus("unknown"))
                && "active".equals(SyncCore.toAppStatus("not_banned"))
                && "unknown".equals(SyncCore.toAppStatus("failed")),
                "status mapping honest");
        ok("auto".equals(SyncCore.themeToServer(SyncCore.THEME_AUTO))
                && "light".equals(SyncCore.themeToServer(
                        SyncCore.THEME_LIGHT))
                && "dark".equals(SyncCore.themeToServer(99))
                && SyncCore.themeFromServer("auto")
                        == SyncCore.THEME_AUTO
                && SyncCore.themeFromServer("gold") == -1,
                "theme mapping auto/light/dark only");

        // History merge dedupes by number+time+verdict, newest first.
        List<Map<String, Object>> localHistory = Arrays.asList(
                map("number", "+12025550101", "status", "active",
                        "checkedAt", 2000L),
                map("number", "12025550102", "status", "banned",
                        "checkedAt", 1000L));
        List<Map<String, Object>> remoteHistory = Arrays.asList(
                map("number", "12025550101", "status", "not_banned",
                        "checkedAt", 2000L),
                map("number", "12025550103", "status", "blocked",
                        "checkedAt", 3000L));
        List<Map<String, Object>> history =
                SyncCore.mergeHistory(localHistory, remoteHistory);
        ok(history.size() == 3
                && SyncCore.num(history.get(0).get("checkedAt")) == 3000L
                && SyncCore.num(history.get(2).get("checkedAt")) == 1000L,
                "history merge dedupe and order");
        ok(SyncCore.localEntryId("+12025550101", 2000L, "active")
                .equals(SyncCore.localEntryId(
                        "12025550101", 2000L, "active"))
                && !SyncCore.localEntryId("12025550101", 2000L, "active")
                        .equals(SyncCore.localEntryId(
                                "12025550101", 2001L, "active")),
                "legacy entry id stable");

        // Batching bounds count and bytes.
        List<Map<String, Object>> records = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            records.add(map("number", "120255501" + (10 + i),
                    "addedAt", 1000L, "updatedAt", 1000L,
                    "deleted", false));
        }
        List<List<Map<String, Object>>> batches =
                SyncCore.batch(records, 25, SyncCore.MAX_EVENT_BYTES, 320);
        int batched = 0;
        for (List<Map<String, Object>> batch : batches) {
            ok(batch.size() <= 25, "batch count bound");
            int bytes = 320;
            for (Map<String, Object> record : batch) {
                bytes += Json.write(record)
                        .getBytes(StandardCharsets.UTF_8).length + 1;
            }
            ok(bytes <= SyncCore.MAX_EVENT_BYTES, "batch byte bound");
            batched += batch.size();
        }
        ok(batched == 60 && batches.size() >= 3, "batch covers all");

        // Bounded backoff and poll spacing.
        ok(SyncCore.backoffMs(0) == 0L
                && SyncCore.backoffMs(1) == 60_000L
                && SyncCore.backoffMs(99) == 900_000L,
                "backoff bounded");
        ok(SyncCore.pollDelayMs(0L) == 4_000L
                && SyncCore.pollDelayMs(600_000L) == 15_000L,
                "poll spacing bounded");

        // Photo data URI validation.
        byte[] jpeg = new byte[]{(byte) 0xff, (byte) 0xd8, (byte) 0xff,
                0, 1, 2, 3};
        String photo = "data:image/jpeg;base64,"
                + SyncCore.base64Encode(jpeg);
        ok(Arrays.equals(jpeg,
                SyncCore.decodePhotoDataUri(photo, 16 * 1024)),
                "photo data uri accepted");
        ok(SyncCore.decodePhotoDataUri(
                "data:image/png;base64," + SyncCore.base64Encode(jpeg),
                16 * 1024) == null
                && SyncCore.decodePhotoDataUri(photo, 4) == null
                && SyncCore.decodePhotoDataUri(null, 16) == null,
                "photo type and size capped");

        // Widget login id_token shape: JWT only, bounded for the
        // relay event cap; claims are never trusted client-side.
        StringBuilder jwt = new StringBuilder();
        jwt.append("eyJhbGciOiJSUzI1NiJ9.");
        for (int i = 0; i < 80; i++) jwt.append('a');
        jwt.append('.');
        for (int i = 0; i < 40; i++) jwt.append('b');
        ok(SyncCore.validIdToken(jwt.toString()), "jwt shape accepted");
        ok(SyncCore.validIdToken(jwt.toString() + "="),
                "padded jwt shape accepted");
        ok(!SyncCore.validIdToken(null)
                && !SyncCore.validIdToken("not-a-jwt")
                && !SyncCore.validIdToken("a.b.c")
                && !SyncCore.validIdToken(jwt + ".extra")
                && !SyncCore.validIdToken(
                        jwt.toString().replace('a', '+')),
                "malformed id_token rejected");
        StringBuilder huge = new StringBuilder(jwt);
        while (huge.length() <= 3072) huge.append('c');
        ok(!SyncCore.validIdToken(huge.toString()),
                "oversize id_token rejected for relay cap");

        // Trusted-origin gate for the login WebView.
        ok(SyncCore.trustedHttpsUrl(
                        "https://check.example.ng/", "check.example.ng")
                && SyncCore.trustedHttpsUrl(
                        "https://check.example.ng/path?q=1#x",
                        "check.example.ng")
                && SyncCore.trustedHttpsUrl(
                        "https://check.example.ng:443/",
                        "check.example.ng"),
                "trusted https origin accepted");
        ok(!SyncCore.trustedHttpsUrl(
                        "http://check.example.ng/", "check.example.ng")
                && !SyncCore.trustedHttpsUrl(
                        "https://check.example.ng.evil.example/",
                        "check.example.ng")
                && !SyncCore.trustedHttpsUrl(
                        "https://user@check.example.ng/",
                        "check.example.ng")
                && !SyncCore.trustedHttpsUrl(
                        "https://check.example.ng:8443/",
                        "check.example.ng")
                && !SyncCore.trustedHttpsUrl(
                        "https://oauth.example.org/",
                        "check.example.ng")
                && !SyncCore.trustedHttpsUrl(null, "check.example.ng")
                && !SyncCore.trustedHttpsUrl(
                        "tg://resolve?domain=x", "check.example.ng"),
                "untrusted origins and deep links rejected");

        // "Open Telegram" deep links leave the WebView for the
        // Telegram app; everything else stays refused.
        ok(SyncCore.telegramDeepLink(
                        "tg://resolve?domain=venom_mod_bot")
                && SyncCore.telegramDeepLink(
                        "tg://login?token=abc123")
                && SyncCore.telegramDeepLink(
                        "intent://resolve?domain=venom_mod_bot"
                        + "#Intent;scheme=tg;"
                        + "package=org.telegram.messenger;end")
                && SyncCore.telegramDeepLink(
                        "intent://t.me/venom_mod_bot"
                        + "#Intent;scheme=https;"
                        + "package=org.telegram.messenger.web;end")
                && SyncCore.telegramDeepLink(
                        "https://t.me/venom_mod_bot")
                && SyncCore.telegramDeepLink(
                        "https://telegram.me/venom_mod_bot"),
                "telegram deep links open the app");
        ok(!SyncCore.telegramDeepLink(null)
                && !SyncCore.telegramDeepLink(
                        "https://t.me.evil.example/x")
                && !SyncCore.telegramDeepLink(
                        "https://user@t.me/x")
                && !SyncCore.telegramDeepLink(
                        "javascript:alert(1)")
                && !SyncCore.telegramDeepLink(
                        "intent://resolve?domain=x#Intent;scheme=tg;"
                        + "package=com.evil.app;end")
                && !SyncCore.telegramDeepLink(
                        "intent://evil.example/x#Intent;scheme=https;"
                        + "package=org.telegram.messenger;end")
                && !SyncCore.telegramDeepLink(
                        "intent://resolve?domain=x#Intent;scheme=tg;"
                        + "component=org.telegram.messenger/.Main;end")
                && !SyncCore.telegramDeepLink("tg://")
                && !SyncCore.telegramDeepLink(
                        "https://oauth.example.org/auth"),
                "non-telegram links never leave the WebView");

        // Injection script: website widget, profile scope, bridge
        // receives id_token only (never the user object).
        String script = SyncCore.widgetInjectionScript(
                "1234567890", "https://oauth.example.org/js/login.js",
                "en");
        ok(script != null
                && script.contains("client_id:1234567890")
                && script.contains("scope:['profile']")
                && script.contains("window.Telegram.Login.init")
                && script.contains("window.Telegram.Login.open()")
                && script.contains("window.onTelegramAuth=cb")
                && script.contains("onIdToken(data.id_token)")
                && !script.contains("data.user"),
                "widget injection captures id_token only");
        ok(SyncCore.widgetInjectionScript(
                        "1);evil();//", "https://oauth.example.org/x.js",
                        "en") == null
                && SyncCore.widgetInjectionScript(
                        "1234567890", "http://oauth.example.org/x.js",
                        "en") == null
                && SyncCore.widgetInjectionScript(
                        "1234567890",
                        "https://oauth.example.org/x.js');evil();//",
                        "en") == null,
                "widget injection refuses unsafe interpolation");
        String fallbackLang = SyncCore.widgetInjectionScript(
                "1234567890", "https://oauth.example.org/js/login.js",
                "en');evil();//");
        ok(fallbackLang != null
                && fallbackLang.contains("lang:'en'")
                && !fallbackLang.contains("evil"),
                "widget injection language falls back safely");
        // Own auth_result listener: origin-checked, no reliance on
        // event.source (Android child WebView popup), plus retry.
        ok(script.contains("addEventListener('message'")
                && script.contains("event.origin!=='https://oauth.example.org'")
                && script.contains("data.event!=='auth_result'")
                && script.contains("cb({id_token:data.result})")
                && script.contains("__venomAppLoginRetry")
                && !script.contains("event.source"),
                "widget injection catches auth_result by origin");
        // Blank login page: no website content or resources.
        String loginPage = SyncCore.loginPageHtml();
        ok(loginPage.startsWith("<!doctype html>")
                && !loginPage.contains("http")
                && !loginPage.contains("<script"),
                "login page is blank, website never loads");
        // Callback redirect interception: id_token taken from the
        // check-host URL (query/fragment/tgAuthResult) so the
        // website never has to load to deliver it.
        String jwtText = jwt.toString();
        ok(jwtText.equals(SyncCore.callbackIdToken(
                        "https://check.example.ng/?id_token=" + jwtText,
                        "check.example.ng"))
                && jwtText.equals(SyncCore.callbackIdToken(
                        "https://check.example.ng/#id_token=" + jwtText,
                        "check.example.ng"))
                && jwtText.equals(SyncCore.callbackIdToken(
                        "https://check.example.ng/#" + jwtText,
                        "check.example.ng")),
                "callback id_token extracted from redirect URL");
        String tgAuth = SyncCore.base64Encode(
                ("{\"id_token\":\"" + jwtText + "\"}")
                        .getBytes(StandardCharsets.UTF_8));
        ok(jwtText.equals(SyncCore.callbackIdToken(
                        "https://check.example.ng/#tgAuthResult="
                                + tgAuth,
                        "check.example.ng")),
                "callback id_token extracted from tgAuthResult");
        ok(SyncCore.callbackIdToken(
                        "https://check.example.ng.evil.example/?id_token="
                                + jwtText,
                        "check.example.ng") == null
                && SyncCore.callbackIdToken(
                        "https://check.example.ng/?id_token=not-a-jwt",
                        "check.example.ng") == null
                && SyncCore.callbackIdToken(
                        "https://check.example.ng/",
                        "check.example.ng") == null
                && SyncCore.callbackIdToken(null,
                        "check.example.ng") == null,
                "callback extraction refuses other hosts/shapes");

        // Sync status never sticks on syncing.
        ok(SyncCore.syncStatus(true, "finished", 100L, 0L)
                == SyncCore.SYNC_SYNCING, "live cycle is syncing");
        ok(SyncCore.syncStatus(false, "syncing", 100L, 200L)
                == SyncCore.SYNC_FAILED,
                "interrupted cycle resolves to failed");
        ok(SyncCore.syncStatus(false, "syncing", 100L, 0L)
                == SyncCore.SYNC_FINISHED,
                "dead syncing with last success resolves finished");
        ok(SyncCore.syncStatus(false, "syncing", 0L, 0L)
                == SyncCore.SYNC_IDLE,
                "dead syncing with no record resolves idle");
        ok(SyncCore.syncStatus(false, "finished", 100L, 200L)
                == SyncCore.SYNC_FAILED,
                "newer failure stays failed until a finish");
        ok(SyncCore.syncStatus(false, "failed", 300L, 200L)
                == SyncCore.SYNC_FAILED,
                "recorded failure shown until next finish");
        ok(SyncCore.syncStatus(false, "", 300L, 200L)
                == SyncCore.SYNC_FINISHED,
                "last synced shown when no failure recorded");

        ok(SyncCore.syncStatus(false, "done", 300L, 200L)
                == SyncCore.SYNC_FINISHED,
                "persisted done state shown finished");
        ok(SyncCore.syncStatus(false, "syncing", 300L, 200L)
                == SyncCore.SYNC_FINISHED,
                "interrupted cycle after success resolves done");

        // Automatic sync only when changed: unchanged open/
        // resume/check is not pending, dirty/first/changed is.
        ok(!SyncCore.syncPending(false, "fp1", "fp1", 100L),
                "unchanged fingerprint does not sync again");
        ok(SyncCore.syncPending(true, "fp1", "fp1", 100L),
                "dirty domain syncs");
        ok(SyncCore.syncPending(false, "fp2", "fp1", 100L),
                "changed fingerprint syncs once");
        ok(SyncCore.syncPending(false, "fp1", "", 100L),
                "no finished fingerprint yet syncs");
        ok(SyncCore.syncPending(false, "fp1", null, 100L),
                "missing fingerprint syncs");
        ok(SyncCore.syncPending(false, "fp1", "fp1", 0L),
                "first sync always runs");
        ok(!SyncCore.syncPending(false, "fp1", "fp1", 100L)
                && SyncCore.syncPending(false, "fp2", "fp1", 100L),
                "after check syncs once, then unchanged stops");

        // Snapshot/ack must not shrink the displayed total:
        // 802 shown, ack confirms already-counted pushes and
        // the computed total drops to 501, display holds 802,
        // the next genuine check makes it 803, repeats hold.
        long[] stable = SyncCore.stableTotal(802L, 0L, 0L);
        ok(stable[0] == 802L && stable[1] == 802L,
                "stable total establishes floor");
        stable = SyncCore.stableTotal(501L, stable[1], stable[2]);
        ok(stable[0] == 802L, "snapshot does not shrink 802 to 501");
        stable = SyncCore.stableTotal(501L, stable[1], stable[2]);
        ok(stable[0] == 802L, "repeated snapshot holds total");
        stable = SyncCore.stableTotal(502L, stable[1], stable[2]);
        ok(stable[0] == 803L, "new check grows held total by one");
        stable = SyncCore.stableTotal(502L, stable[1], stable[2]);
        ok(stable[0] == 803L, "held total stable on repeat reads");
        stable = SyncCore.stableTotal(900L, stable[1], stable[2]);
        ok(stable[0] == 900L && stable[1] == 900L,
                "computed total exact again past floor");
        ok(SyncCore.stableTotal(0L, 0L, 0L)[0] == 0L,
                "stable total zero-safe");

        // Synced-history cache cap never shrinks existing cache.
        ok(SyncCore.syncedHistoryCap(0) == 500
                && SyncCore.syncedHistoryCap(500) == 500
                && SyncCore.syncedHistoryCap(501) == 501
                && SyncCore.syncedHistoryCap(9000) == 5000,
                "snapshot history cap holds cache, hard bound only");

        // Exact personal counts: classification sums to total,
        // unknown never counts as not banned, lifetime remainder
        // beyond the visible cache lands in unknown.
        long day = 1_700_000_000_000L;
        long week = day - 6L * 24L * 60L * 60L * 1000L;
        long[] counts = SyncCore.classifyCounts(
                Arrays.asList("banned", "active", "blocked",
                        "unknown", "failed"),
                Arrays.asList(day + 1, day + 2, week + 1,
                        week - 1, 0L),
                day, week, 0L);
        ok(counts[0] == 5 && counts[1] == 1 && counts[2] == 1
                && counts[3] == 1 && counts[4] == 2
                && counts[5] == 3 && counts[6] == 2,
                "classification exact, unknown not not-banned");
        long[] lifetime = SyncCore.classifyCounts(
                Arrays.asList("banned", "active"),
                Arrays.asList(day, day), day, week, 1000L);
        ok(lifetime[0] == 1000 && lifetime[1] == 1
                && lifetime[2] == 1 && lifetime[6] == 998
                && lifetime[1] + lifetime[2] + lifetime[3]
                        + lifetime[6] == lifetime[0],
                "lifetime remainder in unknown, sums to total");
        long[] shrunk = SyncCore.classifyCounts(
                Arrays.asList("banned", "active", "active"),
                Arrays.asList(day, day, day), day, week, 2L);
        ok(shrunk[0] == 3 && shrunk[6] == 0,
                "stale lifetime never shrinks visible total");

        // Unsynced local checks: one-for-one synced matching,
        // acked pushes excluded, duplicates count twice.
        ok(SyncCore.unsyncedLocalCount(
                Arrays.asList("a", "b", "b", "c", "d"),
                Arrays.asList("id-a", "id-b1", "id-b2", "id-c",
                        "id-d"),
                Arrays.asList("a", "b"),
                new java.util.HashSet<>(Arrays.asList("id-c")))
                == 2,
                "unsynced local count exact with duplicates");
        ok(SyncCore.unsyncedLocalCount(null, null, null, null) == 0
                && SyncCore.unsyncedLocalCount(
                        Arrays.asList("x"), null, null, null) == 1,
                "unsynced local count null-safe");

        // New Telegram strings exist in every language.
        String[] keys = {"continue_telegram", "telegram_sync_sub",
                "telegram_waiting", "telegram_waiting_sub",
                "open_telegram", "telegram_connected", "telegram_id",
                "sync_now", "syncing", "last_synced", "disconnect",
                "disconnect_confirm", "telegram_disconnected",
                "telegram_connect_failed", "telegram_login_expired",
                "telegram_session_expired", "sync_failed",
                "save_results", "save_results_sub"};
        for (String i18nKey : keys) {
            ok(I18n.has(i18nKey), "i18n key " + i18nKey);
            for (String language : I18n.CODES) {
                String value = I18n.t(language, i18nKey);
                ok(value != null && !value.isEmpty()
                        && !value.equals(i18nKey),
                        "i18n " + i18nKey + " in " + language);
                if ("telegram_waiting_sub".equals(i18nKey)) {
                    ok(!value.contains("Start")
                            && !value.contains("Старт")
                            && !value.contains("Iniciar")
                            && !value.contains("Avvia")
                            && !value.contains("Démarrer"),
                            "pending UI has no bot Start step in "
                                    + language);
                }
                if ("last_synced".equals(i18nKey)) {
                    ok(value.contains("{time}"),
                            "last_synced placeholder in " + language);
                }
            }
        }

        System.out.println("SyncCoreTest: " + passed + " checks passed");
    }
}
