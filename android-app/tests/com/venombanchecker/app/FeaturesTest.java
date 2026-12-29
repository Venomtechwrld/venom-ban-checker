package com.venombanchecker.app;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * JVM tests: embedded phone validation reasons, online-only
 * gate/pull-refresh, legacy queue migration, copy full result
 * table, watch-all-banned, pinning
 * policy, background battery/scroll math, new strings in 21
 * languages.
 */
public class FeaturesTest {
    private static int passed = 0;

    private static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
    }

    private static void reason(String raw, String iso, int expected,
                               String name) {
        PhoneRules.Result r = PhoneRules.validate(raw, iso);
        check(r.reason == expected,
                name + " (got reason " + r.reason + ")");
        check(r.ok == (expected == PhoneRules.OK), name + " ok flag");
    }

    public static void main(String[] args) {
        // ---- phone validation: exact reasons, offline ----
        reason("", "NG", PhoneRules.EMPTY, "empty");
        reason(null, "NG", PhoneRules.EMPTY, "null empty");
        reason("123", "NG", PhoneRules.TOO_SHORT, "NG too short national");
        reason("+123456789090123", "NG", PhoneRules.TOO_LONG, "too long");
        reason("+9998012345678", "NG",
                PhoneRules.INVALID_COUNTRY_CODE, "bad country code");
        reason("+234", "NG", PhoneRules.TOO_SHORT, "intl too short");
        // Nigeria: 10 digits starting 7/8/9
        PhoneRules.Result ng = PhoneRules.validate("08012345678", "NG");
        check(ng.ok && "2348012345678".equals(ng.digits),
                "NG national with trunk zero");
        reason("0801234567", "NG", PhoneRules.INVALID_LENGTH,
                "NG 9-digit national wrong length");
        reason("06012345678", "NG", PhoneRules.INVALID_PREFIX,
                "NG wrong prefix");
        check(PhoneRules.validate("+234 801 234 5678", "GH").ok,
                "intl paste overrides picked country");
        check("NG".equals(PhoneRules.validate(
                "+1234567890", "GH").iso), "intl iso detected");
        check(PhoneRules.validate("002348012345678", "NG").ok,
                "00 international prefix");
        // Ghana / Kenya / South Africa
        check(PhoneRules.validate("0241234567", "GH").ok, "GH valid");
        reason("024123456", "GH", PhoneRules.INVALID_LENGTH, "GH short");
        check(PhoneRules.validate("0712345678", "KE").ok, "KE valid");
        check(PhoneRules.validate("0821234567", "ZA").ok, "ZA valid");
        // US NANP exact rules
        check(PhoneRules.validate("+1 415 555 2671", "US").ok, "US valid");
        check(PhoneRules.validate("4155552671", "US").ok, "US national");
        reason("1155552671", "US", PhoneRules.INVALID_AREA_CODE,
                "US area code starts 1");
        reason("2115552671", "US", PhoneRules.INVALID_AREA_CODE,
                "US N11 area code");
        reason("4151552671", "US", PhoneRules.INVALID_EXCHANGE,
                "US exchange starts 1");
        reason("415555267", "US", PhoneRules.INVALID_LENGTH, "US short");
        // UK / India / Pakistan / Indonesia
        check(PhoneRules.validate("07123456789", "GB").ok, "GB valid");
        check(PhoneRules.validate("9876543210", "IN").ok, "IN valid");
        reason("5876543210", "IN", PhoneRules.INVALID_PREFIX,
                "IN wrong prefix");
        check(PhoneRules.validate("03001234567", "PK").ok, "PK valid");
        check(PhoneRules.validate("081234567890", "ID").ok, "ID valid");
        // Generic country (no embedded rule): E.164 possible check
        check(!PhoneRules.hasEmbeddedRule("IS"), "IS generic scope");
        check(PhoneRules.validate("+3546123456", "IS").ok,
                "generic country valid");
        check(PhoneRules.supportedCountryCount() >= 60,
                "embedded rules cover 60+ countries");
        // Reason keys exist in i18n
        for (int r = PhoneRules.EMPTY; r <= PhoneRules.INVALID_EXCHANGE;
                r++) {
            String key = PhoneRules.reasonKey(r);
            check(!key.equals(I18n.t("en", key)),
                    "reason key translated en: " + key);
        }

        // ---- online-only gate decisions ----
        check(OnlineGate.validated(true, true), "validated internet");
        check(!OnlineGate.validated(true, false),
                "no-internet wifi is offline");
        check(!OnlineGate.validated(false, true), "no network offline");
        check(OnlineGate.showOverlay(false, OnlineGate.PAGE_TABS,
                OnlineGate.TAB_HOME, false, false), "gate on home");
        check(OnlineGate.showOverlay(false, OnlineGate.PAGE_OVERVIEW,
                OnlineGate.TAB_HOME, false, false), "gate on overview");
        check(OnlineGate.showOverlay(false, OnlineGate.PAGE_BULK,
                OnlineGate.TAB_HOME, false, false), "gate on bulk");
        check(!OnlineGate.showOverlay(false, OnlineGate.PAGE_TABS,
                OnlineGate.TAB_HISTORY, false, false),
                "history viewable offline");
        check(!OnlineGate.showOverlay(false, OnlineGate.PAGE_TABS,
                OnlineGate.TAB_SETTINGS, false, false),
                "settings viewable offline");
        check(!OnlineGate.showOverlay(false, OnlineGate.PAGE_LANGUAGE,
                OnlineGate.TAB_SETTINGS, false, false),
                "language viewable offline");
        check(!OnlineGate.showOverlay(false, OnlineGate.PAGE_WATCH,
                OnlineGate.TAB_HOME, false, false),
                "watchlist viewable offline");
        check(!OnlineGate.showOverlay(false, OnlineGate.PAGE_RESULT,
                OnlineGate.TAB_HISTORY, false, false),
                "shown result viewable offline");
        check(!OnlineGate.showOverlay(false, OnlineGate.PAGE_TABS,
                OnlineGate.TAB_HOME, true, false),
                "in-progress check not yanked by gate");
        check(OnlineGate.showNote(false, OnlineGate.PAGE_TABS,
                OnlineGate.TAB_HOME, true, false),
                "gate note during check");
        check(!OnlineGate.showOverlay(true, OnlineGate.PAGE_TABS,
                OnlineGate.TAB_HOME, false, false), "online no gate");
        check(!OnlineGate.showNote(true, OnlineGate.PAGE_TABS,
                OnlineGate.TAB_HISTORY, false, false), "online no note");

        // ---- pull-to-refresh math ----
        check(OnlineGate.dampedPull(0) == 0f, "pull zero");
        check(OnlineGate.dampedPull(100) == 52f, "pull damped");
        check(OnlineGate.dampedPull(10000)
                == OnlineGate.PULL_MAX_DP, "pull capped");
        check(!OnlineGate.pullTriggers(71f), "pull below trigger");
        check(OnlineGate.pullTriggers(72f), "pull at trigger");
        check(OnlineGate.pullProgress(36f) == 0.5f, "pull progress half");
        check(OnlineGate.pullProgress(200f) == 1f, "pull progress capped");

        // ---- legacy queued checks migration (never lost) ----
        List<String> legacy = OfflineCache.legacyQueue(Arrays.asList(
                "+1234567890", "2348012345678", "233241234567",
                "", null, "abc"));
        check(legacy.size() == 2
                && legacy.get(0).equals("2348012345678"),
                "legacy queue sanitized deduped");
        check(OfflineCache.legacyDequeue(legacy, "+1234567890")
                .size() == 1, "legacy dequeue done");
        check(OfflineCache.legacyQueue(null).isEmpty(),
                "legacy null safe");
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 80; i++) many.add("2348000000" + i);
        check(OfflineCache.legacyQueue(many).size() == 50,
                "legacy queue capped");
        check(OnlineGate.runLegacyQueue(true, 2),
                "legacy runs when online");
        check(!OnlineGate.runLegacyQueue(false, 2),
                "legacy waits offline");
        check(OnlineGate.surfaceLegacyQueue(false, 2),
                "legacy surfaced offline");
        check(!OnlineGate.surfaceLegacyQueue(true, 2),
                "legacy not surfaced online");

        // ---- history search normalization +44 / 0044 ----
        check("442071234567".equals(
                OnlineGate.normalizeSearchDigits("+44 20 7123 4567")),
                "search +44 normalized");
        check("442071234567".equals(
                OnlineGate.normalizeSearchDigits("00442071234567")),
                "search 0044 normalized");
        check(OnlineGate.searchMatches("+442071234567", "00442071"),
                "search 0044 matches stored");
        check(OnlineGate.searchMatches("+442071234567", "+44 20"),
                "search +44 matches stored");
        check(!OnlineGate.searchMatches("+442071234567", "+33"),
                "search other country no match");
        check(OnlineGate.searchMatches("+442071234567", ""),
                "empty search matches");

        // ---- CSV formula guard / BOM / ISO ----
        check(Csv.guardFormula("=2+2").startsWith("'="),
                "csv formula guarded");
        check(Csv.guardFormula("@SUM(A1)").startsWith("'@"),
                "csv at-formula guarded");
        check(Csv.guardFormula("+1234567890")
                .equals("+1234567890"), "csv phone untouched");
        check(Csv.guardFormula("-cmd").startsWith("'-"),
                "csv sign formula guarded");
        String csv = Csv.build(new String[]{"Phone", "Source"},
                Arrays.asList(new String[]{"+1234567890", "App"},
                        new String[]{"=evil", "Bot"}));
        check(csv.charAt(0) == '\uFEFF', "csv BOM first");
        check(csv.contains("'=evil"), "csv cell guarded in build");
        check("2025-12-22T00:00:00Z".equals(
                Csv.isoUtc(1766361600000L)), "csv ISO UTC");
        check(Csv.isoUtc(0).isEmpty(), "csv ISO empty for zero");

        // ---- watch all banned ----
        List<String[]> bulk = Arrays.asList(
                new String[]{"+2348011111111", "banned"},
                new String[]{"+2348022222222", "active"},
                new String[]{"+2348033333333", "banned"},
                new String[]{"+2348011111111", "banned"},
                new String[]{"+2348044444444", "blocked"},
                new String[]{"+2348055555555", "banned"});
        Set<String> watched = new HashSet<>(
                Arrays.asList("2348033333333"));
        List<String> sel = OfflineCache.watchAllSelection(bulk, watched, 20);
        check(sel.size() == 2, "watch-all skips active/blocked/watched/dupe");
        check(sel.get(0).equals("2348011111111")
                && sel.get(1).equals("2348055555555"),
                "watch-all order preserved");
        check(OfflineCache.watchAllCount(bulk, watched, 1) == 1,
                "watch-all respects slots");
        check(OfflineCache.watchAllSelection(bulk, watched, 0).isEmpty(),
                "watch-all no slots");
        check(OfflineCache.watchAllSelection(null, null, 5).isEmpty(),
                "watch-all null safe");

        // ---- copy full result table ----
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("banType", "permanent");
        info.put("canAppeal", Boolean.TRUE);
        info.put("appealStatus", "under_review");
        String table = ResultTable.build("BRAND", "Phone Number",
                "+1234567890", "Country", "Nigeria",
                "Ban Status", "banned", "Official WhatsApp", false,
                info, "Checked At", 1766448000000L);
        check(table.startsWith("BRAND"), "table brand first");
        check(table.contains("Phone Number: +1234567890"),
                "table phone row");
        check(table.contains("Country: Nigeria"), "table country row");
        check(table.contains("Ban Status: Banned"), "table status row");
        check(table.contains("Official WhatsApp: Not required"),
                "table official row");
        check(table.contains("Ban Type: Permanent"), "table ban type row");
        check(table.contains("Can Appeal: Yes"), "table appeal row");
        check(table.contains("Appeal Status: Under Review"),
                "table appeal status humanized");
        check(!table.contains("Checked At"), "table has no checked-at row");
        check(table.trim().endsWith("@venom_mod_bot"), "table bot footer");
        check(!table.contains("1766448000000"),
                "table never shows raw epoch");
        String clean = ResultTable.build("BRAND", "Phone Number",
                "+14155552671", "Country", "",
                "Ban Status", "active", "Official WhatsApp", false,
                null, "Checked At", 1766448000000L);
        check(clean.contains("Ban Status: Not Banned"),
                "table not-banned label");
        check(!clean.contains("Country:"), "table skips empty country");

        // ---- pinning policy (real pins, expiry soft-allow) ----
        long pinNow = 1798000000000L; // before pin expiry
        // Issuer-backup expiry: both pin sets run to 2028-01-01,
        // well past the short-lived leaves and before the issuer
        // backups expire (checker 2029, site intermediate 2040).
        check(Pinning.pinsExpireAt(Pinning.tgcloudHost())
                == 1830297600000L, "site pin expiry 2028-01-01");
        check(Pinning.pinsExpireAt(Pinning.checkerHost())
                == 1830297600000L, "checker pin expiry 2028-01-01");
        check(Pinning.pinsConfigured(Pinning.tgcloudHost()),
                "tgcloud pins configured");
        check(Pinning.pinsConfigured(Pinning.checkerHost()),
                "checker pins configured");
        check(Pinning.decision(Pinning.tgcloudHost(),
                Pinning.PURPOSE_UPDATE, false, pinNow)
                == Pinning.ALLOW_SOFT_FAIL,
                "update pin mismatch soft-fails (never brick)");
        check(Pinning.decision(Pinning.checkerHost(),
                Pinning.PURPOSE_CHECK, false, pinNow)
                == Pinning.BLOCK,
                "checker pin mismatch blocks");
        check(Pinning.decision(Pinning.checkerHost(),
                Pinning.PURPOSE_CHECK, true, pinNow)
                == Pinning.ALLOW, "checker pin match allows");
        check(Pinning.decision(Pinning.checkerHost(),
                Pinning.PURPOSE_CHECK, false,
                Pinning.pinsExpireAt(Pinning.checkerHost()) + 1)
                == Pinning.ALLOW_SOFT_FAIL,
                "expired pins soft-allow (rotation never bricks)");
        check(Pinning.decision("example.org", Pinning.PURPOSE_CHECK,
                false, pinNow) == Pinning.ALLOW_UNCONFIGURED,
                "unknown host not pinned");
        // ---- encoded secrets decode to live endpoints ----
        check(Secrets.checkerUrl().startsWith("https://")
                && Secrets.checkerUrl().endsWith("/v1/guest-status"),
                "checker endpoint decodes");
        check(Secrets.manifestUrl().endsWith("/app-version.json"),
                "manifest endpoint decodes");
        check(Secrets.relayKey().length() == 44, "relay key decodes");
        check(Secrets.siteHost().equals(Pinning.tgcloudHost()),
                "site host consistent");
        check(Secrets.checkLoginUrl().equals(
                        "https://" + Secrets.checkLoginHost() + "/")
                && SyncCore.trustedHttpsUrl(Secrets.checkLoginUrl(),
                        Secrets.checkLoginHost()),
                "login page base is the trusted check origin");
        check(Secrets.telegramLoginClientId().matches("[0-9]+")
                && SyncCore.trustedHttpsUrl(
                        Secrets.telegramLoginScriptUrl(),
                        Secrets.telegramOauthHost()),
                "widget script/client id decode like the website");
        check(Guard.certMatches(Secrets.signingCert()),
                "signing cert self-check vector");
        check(!Guard.certMatches("00"), "tampered cert rejected");
        check(Guard.risk(false, false, false, false) == 0,
                "clean device risk zero");
        check(Guard.risk(true, false, false, false) >= 2,
                "tamper risk high");
        // SPKI pin: base64 sha256, known vector for empty input
        check(Pinning.spkiPin(new byte[0]).equals(
                "47DEQpj8HBSa+/TImW+5JCeuQeRkm5NMpJWZG3hSuFU="),
                "spki pin sha256 base64 vector");
        check(Pinning.spkiPin("abc".getBytes(StandardCharsets.UTF_8))
                .length() == 44, "spki pin length");

        // ---- background battery / scroll math ----
        check(BgMath.pauseForBattery(15, false), "low battery pauses");
        check(BgMath.pauseForBattery(5, false), "very low pauses");
        check(!BgMath.pauseForBattery(15, true), "charging keeps motion");
        check(!BgMath.pauseForBattery(50, false), "healthy battery motion");
        check(!BgMath.pauseForBattery(-1, false), "unknown battery motion");
        check(BgMath.scrollTintAlpha(0) == 0, "scroll tint top zero");
        check(BgMath.scrollTintAlpha(240) == 10, "scroll tint grows");
        check(BgMath.scrollTintAlpha(100000) == 36, "scroll tint capped");

        // ---- new strings: all 21 languages, non-empty ----
        String[] newKeys = {"copy_full_result",
                "result_copied", "watch_all_banned", "watching_count",
                "stats_updated", "no_connection_desc", "retry",
                "view_history", "gate_note", "back_online",
                "pull_refresh", "earlier_checks_pending",
                "earlier_checks_done", "reset_settings",
                "whats_new_540_1", "whats_new_540_2",
                "podium_range_note",
                "stats_data_updated", "source_label_csv",
                "checked_at_iso", "notif_unbanned_title",
                "reason_empty", "reason_too_short", "reason_too_long",
                "reason_bad_country_code", "reason_bad_length",
                "reason_bad_prefix", "reason_bad_area_code",
                "reason_bad_exchange", "expand", "collapse",
                "source_app", "source_miniapp", "source_bot",
                "source_website", "source_group", "source_guest",
                "source_inline", "source_other", "recent_languages",
                "search_language", "auto_theme", "auto_theme_desc",
                "live_now"};
        check(I18n.CODES.length == 21, "21 languages");
        for (String key : newKeys) {
            for (String code : I18n.CODES) {
                String v = I18n.t(code, key);
                check(v != null && !v.isEmpty() && !v.equals(key),
                        "i18n " + key + " in " + code);
            }
        }
        check(I18n.isRtl("ar") && I18n.isRtl("fa") && I18n.isRtl("ur"),
                "RTL languages");
        check(!I18n.isRtl("en"), "LTR english");

        System.out.println("FeaturesTest: " + passed + " passed");
    }
}
