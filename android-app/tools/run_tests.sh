#!/usr/bin/env bash
# JVM fixture tests for Checker/Countries/Json — no Android, no network.
set -euo pipefail
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TOOLS_DIR="$HOME/workspace/tools"
if [ -z "${JAVA_HOME:-}" ]; then
  JAVA_HOME="$(ls -d "$TOOLS_DIR"/jdk-17* 2>/dev/null | head -1)"
fi
export JAVA_HOME
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
"$JAVA_HOME/bin/javac" -encoding UTF-8 -cp "$HOME/workspace/tools/android-sdk/platforms/android-35/android.jar" -d "$OUT" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Json.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Countries.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Checker.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Watch.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Csv.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Inputs.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Updater.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/BanData.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Stats.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/I18n.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/BgMath.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/PhoneRules.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/OfflineCache.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/OnlineGate.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/ResultTable.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Pinning.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Secrets.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/Guard.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/SyncCore.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/AppLinks.java" \
  "$PROJECT_DIR/src/com/venombanchecker/app/LogoTheme.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/CheckerTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/WatchTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/InputsTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/UpdaterTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/BanDataTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/StatsTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/BgMathTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/CountryTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/FeaturesTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/CoreFixTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/SyncCoreTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/AppLinksTest.java" \
  "$PROJECT_DIR/tests/com/venombanchecker/app/LogoThemeTest.java"
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.CheckerTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.WatchTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.InputsTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.UpdaterTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.BanDataTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.StatsTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.BgMathTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.CountryTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.FeaturesTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.CoreFixTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.SyncCoreTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.AppLinksTest
"$JAVA_HOME/bin/java" -cp "$OUT" com.venombanchecker.app.LogoThemeTest
# App Links: manifest autoVerify filters, AppLinks.HOSTS and the
# prepared assetlinks.json files must all name the same hosts,
# package and release signing certificate (public fingerprint).
# Root/www have no frontend folder here, so their assetlinks.json
# is checked only when a folder for them appears.
python3 - "$PROJECT_DIR" <<'PYEOF'
import json, re, sys
import xml.etree.ElementTree as ET
from pathlib import Path

project = Path(sys.argv[1])
ns = "{http://schemas.android.com/apk/res/android}"
expected_hosts = {
    "venomtechwrld.name.ng", "www.venomtechwrld.name.ng",
    "check.venomtechwrld.name.ng", "api.venomtechwrld.name.ng",
    "app.venomtechwrld.name.ng", "download.venomtechwrld.name.ng",
    "pair.venomtechwrld.name.ng", "cdn.venomtechwrld.name.ng",
}
fingerprint = ("9A:59:65:9E:33:4E:0B:D8:2D:D6:EB:76:B4:40:ED:5B:"
               "7F:89:65:0C:5A:58:3E:6E:0D:30:9E:F4:6A:B2:81:4C")
failures = []

root = ET.parse(project / "AndroidManifest.xml").getroot()
if root.get("package") != "com.venombanchecker.app":
    failures.append("manifest package changed")
main = None
for activity in root.iter("activity"):
    if activity.get(ns + "name") == ".MainActivity":
        main = activity
if main is None:
    failures.append("MainActivity missing from manifest")
    main = []
manifest_hosts = []
for f in main.findall("intent-filter"):
    if f.get(ns + "autoVerify") != "true":
        continue
    actions = {a.get(ns + "name") for a in f.findall("action")}
    categories = {c.get(ns + "name") for c in f.findall("category")}
    if actions != {"android.intent.action.VIEW"}:
        failures.append(f"autoVerify filter actions wrong: {actions}")
    if categories != {"android.intent.category.DEFAULT",
                      "android.intent.category.BROWSABLE"}:
        failures.append(f"autoVerify filter categories wrong: {categories}")
    for data in f.findall("data"):
        if data.get(ns + "scheme") != "https":
            failures.append("autoVerify filter scheme is not https")
        manifest_hosts.append(data.get(ns + "host"))
if set(manifest_hosts) != expected_hosts or len(manifest_hosts) != 8:
    failures.append(f"manifest App Link hosts wrong: {manifest_hosts}")

source = (project / "src/com/venombanchecker/app/AppLinks.java").read_text()
block = re.search(r"HOSTS\s*=\s*\{(.*?)\}", source, re.S)
code_hosts = set(re.findall(r'"([^"]+)"', block.group(1))) if block else set()
if code_hosts != expected_hosts:
    failures.append(f"AppLinks.HOSTS out of sync: {sorted(code_hosts)}")

frontends = project.parent.parent / "venomtechwrld-frontends"
checked = []
if frontends.is_dir():
    for folder in sorted(p for p in frontends.iterdir() if p.is_dir()):
        host = folder.name + ".venomtechwrld.name.ng"
        if host not in expected_hosts:
            continue
        path = folder / ".well-known" / "assetlinks.json"
        if not path.is_file():
            failures.append(f"missing {path}")
            continue
        try:
            statements = json.loads(path.read_text())
            stmt = statements[0]
            target = stmt["target"]
            if stmt["relation"] != ["delegate_permission/common.handle_all_urls"]:
                failures.append(f"{path}: relation wrong")
            if target["namespace"] != "android_app":
                failures.append(f"{path}: namespace wrong")
            if target["package_name"] != "com.venombanchecker.app":
                failures.append(f"{path}: package_name wrong")
            if target["sha256_cert_fingerprints"] != [fingerprint]:
                failures.append(f"{path}: fingerprint wrong")
        except Exception as exc:
            failures.append(f"{path}: unreadable ({exc})")
        checked.append(host)
    print(f"App Links assetlinks checked: {', '.join(checked) or 'none'}")
else:
    print("App Links assetlinks check skipped: no frontends folder")

if failures:
    for failure in failures:
        print("FAIL: " + failure, file=sys.stderr)
    sys.exit(1)
print("App Links manifest check: 8 autoVerify https hosts in sync")
PYEOF
# Wording: it is an app, not "APK", in user-facing strings.
if grep -n '"[^"]*APK' "$PROJECT_DIR/src/com/venombanchecker/app/I18n.java" "$PROJECT_DIR/src/com/venombanchecker/app/MainActivity.java"; then
  echo "FAIL: APK wording in UI strings" >&2; exit 1
fi
echo "Wording scan: no APK in UI strings"
# Wording: no profile-photo feature, no "saved on your device" phrasing.
if grep -n 'Change Photo\|Reset to Logo\|Profile Photo\|saved on this device\|on this device\|everything stays' \
    "$PROJECT_DIR/src/com/venombanchecker/app/MainActivity.java" \
    "$PROJECT_DIR/src/com/venombanchecker/app/I18n.java"; then
  echo "FAIL: non-standard wording in UI strings" >&2; exit 1
fi
echo "Wording scan: standard app wording, no profile photo"
# Wording: standard app language for all users — never developer/owner/internal tone.
if grep -nE '"[^"]*(outdated|downloaded and verified|just landed|service info|status service|checker reports|Queued offline|Queued checks|Stats by Source|Breakdown tracked|Saved check records|Bot \(private\)|Error: |owner|developer|relay|backend|your users)' \
    "$PROJECT_DIR/src/com/venombanchecker/app/MainActivity.java" \
    "$PROJECT_DIR/src/com/venombanchecker/app/Updater.java" \
    "$PROJECT_DIR/src/com/venombanchecker/app/Notify.java" \
    "$PROJECT_DIR/src/com/venombanchecker/app/I18n.java"; then
  echo "FAIL: developer/internal wording in UI strings" >&2; exit 1
fi
echo "Wording scan: standard wording for all users"
# Wording: online-only — no offline queue / cached result / cached stats UI.
if grep -nE 'queued_will_run|offline_cached|queueCheck|findInHistory|statsCache|Queued offline|offline_mode\"' \
    "$PROJECT_DIR/src/com/venombanchecker/app/MainActivity.java" \
    "$PROJECT_DIR/src/com/venombanchecker/app/Notify.java" \
    "$PROJECT_DIR/src/com/venombanchecker/app/ShareFiles.java"; then
  echo "FAIL: offline queue/cached wording remains" >&2; exit 1
fi
echo "Wording scan: online-only, no offline queue/cached displays"

# Result sharing + opening animation: Share Result is one
# button opening a standard sheet (Save Image to gallery,
# Share Image with caption to other apps, Copy Number), with
# no separate restored buttons; the intro is one monotonic
# choreographed animation with no skip hint or tap-to-skip.
python3 - "$PROJECT_DIR" <<'PYEOF'
import sys
from pathlib import Path
project = Path(sys.argv[1])
main = (project / "src/com/venombanchecker/app/MainActivity.java").read_text()
ui = (project / "src/com/venombanchecker/app/Ui.java").read_text()
share = (project / "src/com/venombanchecker/app/ShareFiles.java").read_text()
failures = []
result = main[main.index("private View buildResultPage"):main.index("private boolean imageWorkRunning")]
if result.count('t("share_result")') != 1:
    failures.append("result page must have exactly one Share Result button")
for key in ('t("save_image_short")', 't("share_image")', 't("copy_number")'):
    if key in result:
        failures.append(f"separate result button restored: {key}")
sheet = main[main.index("private void shareResult("):main.index("private void appendShareLine")]
for token in ('t("save_image_short")', 't("share_image")',
              't("copy_number")', 'Gravity.BOTTOM',
              'saveResultImageAsync(e)', 'shareResultImageAsync(e)',
              'copyNumber(e)'):
    if token not in sheet:
        failures.append(f"share sheet missing {token}")
if "EXTRA_TEXT, caption" not in share:
    failures.append("shared image carries no caption")
if "resultTableText(e)" not in main[main.index("private void shareResultImageAsync"):main.index("private void saveResultImageAsync")]:
    failures.append("share image caption is not the full result table")
for bad in ("tap_skip", "Tap to skip", "RingsView", "% 1f"):
    if bad in main or bad in ui:
        failures.append(f"opening animation regression: {bad}")
for token in ("class IntroView", "sweep-draw", "easeOutBack",
              "introArt.setProgress(animateIntro ? t : 1f)",
              "if (splash != null) { return; }"):
    if token not in main and token not in ui:
        failures.append(f"opening animation missing {token}")
if failures:
    for failure in failures:
        print("FAIL: " + failure, file=sys.stderr)
    sys.exit(1)
print("Share sheet + opening animation check: one button, three sheet actions, captioned image, no skip")
PYEOF

# Header: Home page only, full brand never truncated. The
# brand header must not repeat on History/Profile/Settings/
# Language, and the brand line auto-fits in dp so a large
# font scale cannot ellipsize it.
python3 - "$PROJECT_DIR" <<'PYEOF'
import sys
from pathlib import Path
project = Path(sys.argv[1])
main = (project / "src/com/venombanchecker/app/MainActivity.java").read_text()
failures = []
if main.count("pageCol.addView(headerRow());") != 1:
    failures.append("headerRow must be added exactly once (Home only)")
home = main[main.index("private View buildHomePage"):main.index("private View buildHistoryPage")]
if "pageCol.addView(headerRow());" not in home:
    failures.append("headerRow is not on the Home page")
for fn in ("buildHistoryPage", "buildProfilePage",
           "buildSettingsPage", "showLanguagePicker"):
    seg = main[main.index(fn):]
    seg = seg[:seg.index("\n    private ", 10)] if "\n    private " in seg[10:] else seg
    if "headerRow()" in seg:
        failures.append(f"repeated header on {fn}")
for token in ("fitBrandLine(text(BRAND", "COMPLEX_UNIT_DIP",
              "dp(44), dp(44)"):
    if token not in main:
        failures.append(f"brand fit missing {token}")
if failures:
    for failure in failures:
        print("FAIL: " + failure, file=sys.stderr)
    sys.exit(1)
print("Header check: Home only, full brand auto-fits, compact controls")
PYEOF

# Logo theme: exact-V silhouette + light/dark resources stay in
# sync with LogoTheme (notification small icon, monochrome
# themed icon, light/dark launcher backgrounds + foregrounds,
# royal notification tint, duotone in-app LogoView).
python3 - "$PROJECT_DIR" <<'PYEOF'
import re, sys
from pathlib import Path

project = Path(sys.argv[1])
failures = []

def read(rel):
    path = project / rel
    if not path.is_file():
        failures.append(f"missing {rel}")
        return ""
    return path.read_text()

notif_path = ("M8.26,3.64 L22.00,3.64 L19.83,6.91 L10.10,6.91 Z "
              "M2.00,3.64 L5.56,3.64 L11.98,14.35 L15.66,8.26 "
              "L19.26,8.26 L11.94,20.36 Z")
mono_path = ("M42.02,27.24 L86.00,27.24 L79.06,37.71 L47.91,37.71 Z "
             "M22.00,27.24 L33.39,27.24 L53.93,61.53 L65.71,42.02 "
             "L77.23,42.02 L53.80,80.76 Z")

stat = read("res/drawable/ic_stat_venom.xml")
if notif_path not in stat:
    failures.append("ic_stat_venom.xml is not the exact-V path")
if 'android:fillColor="#FFFFFF"' not in stat:
    failures.append("ic_stat_venom.xml fill is not white silhouette")

mono = read("res/drawable/ic_launcher_monochrome.xml")
if mono_path not in mono:
    failures.append("ic_launcher_monochrome.xml is not the exact-V path")

for name in ("ic_launcher", "ic_launcher_round"):
    v33 = read(f"res/mipmap-anydpi-v33/{name}.xml")
    if "<monochrome" not in v33 or "ic_launcher_monochrome" not in v33:
        failures.append(f"{name} v33 has no monochrome layer")
    v26 = read(f"res/mipmap-anydpi-v26/{name}.xml")
    if "<monochrome" in v26:
        failures.append(f"{name} v26 must not carry monochrome")

light_bg = read("res/drawable/ic_launcher_background.xml")
dark_bg = read("res/drawable-night/ic_launcher_background.xml")
if "#FFFFFF" not in light_bg:
    failures.append("light launcher background is not white-based")
if "#000000" not in dark_bg:
    failures.append("dark launcher background is not black-based")

for density in ("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"):
    for prefix in ("drawable-", "drawable-night-"):
        rel = f"res/{prefix}{density}/ic_launcher_foreground.png"
        if not (project / rel).is_file():
            failures.append(f"missing {rel}")

notify = read("src/com/venombanchecker/app/Notify.java")
if notify.count("LogoTheme.NOTIFICATION_TINT") != 2:
    failures.append("Notify tint is not LogoTheme.NOTIFICATION_TINT x2")
if "0xFF2563EB" in notify:
    failures.append("Notify still hardcodes the tint colour")
if "LogoTheme.matrix(light)" not in notify:
    failures.append("Notify large icon is not theme-duotone")

ui = read("src/com/venombanchecker/app/Ui.java")
if "LogoTheme.matrix(light)" not in ui:
    failures.append("Ui.LogoView is not theme-duotone")
if "LogoTheme.background(light)" not in ui:
    failures.append("Ui.LogoView disc is not theme background")

make_icons = read("tools/make_icons.py")
for token in ("logo_light", "logo_dark", "drawable-night-"):
    if token not in make_icons:
        failures.append(f"make_icons.py missing {token}")

if failures:
    for failure in failures:
        print("FAIL: " + failure, file=sys.stderr)
    sys.exit(1)
print("Logo theme check: exact V + light/dark icon resources in sync")
PYEOF

# Share Result everywhere, one screen: every entry point
# (fresh check, History/Favorites rows, Watchlist check,
# bulk) opens the same result page. Share Result is the only
# full-width button; Favorite and Notify are icons in the
# result header and there is no Check another number button.
python3 - "$PROJECT_DIR" <<'PYEOF'
import sys
from pathlib import Path
project = Path(sys.argv[1])
main = (project / "src/com/venombanchecker/app/MainActivity.java").read_text()
failures = []
result = main[main.index("private View buildResultPage"):main.index("private boolean imageWorkRunning")]
for token in ('t("share_result")',
              "final boolean compact", "compactActionButton(shareBtn)",
              "addCard(pageCol, shareBtn",
              "shareResult(e)",
              "resultHeaderIcon(Ui.IconView.STAR",
              "resultHeaderIcon(Ui.IconView.BELL"):
    if token not in result:
        failures.append(f"result page missing {token}")
# No side-by-side button rows, no Favorite/Notify buttons and
# no Check another number button (Back is enough): exactly one
# stacked action button (Share Result).
for token in ("row1", "row2", "favoriteButton", "watchBtn",
              "compactActionRow", 't("check_another")', "anotherBtn"):
    if token in result:
        failures.append(f"result page must not contain {token}")
if result.count("actionButton(") != 1:
    failures.append("result page must have exactly one action button")
# Entry points all funnel into showResult -> buildResultPage.
for token in ("showResult(entry, true, true)",   # fresh check
              "showResult(e, true)",             # history/favorite row
              "showResult(o.entry, true)"):      # watchlist check
    if token not in main:
        failures.append(f"entry point missing {token}")
if main.count("buildResultPage(") != 2:
    failures.append("result page must be built in exactly one place")
if failures:
    for failure in failures:
        print("FAIL: " + failure, file=sys.stderr)
    sys.exit(1)
print("Share everywhere check: one result page, one Share Result button, Favorite/Notify header icons, no Check another, one screen")
PYEOF

# Wording: 5.6.0 What's New is standard wording for all users
# in all 21 languages, never developer/owner tone.
python3 - "$PROJECT_DIR" <<'PYEOF2'
import re, sys
from pathlib import Path
project = Path(sys.argv[1])
i18n = (project / "src/com/venombanchecker/app/I18n.java").read_text()
updater = (project / "src/com/venombanchecker/app/Updater.java").read_text()
failures = []
for key in ("whats_new_560_1", "whats_new_560_2", "whats_new_560_3"):
    m = re.search(r'\{"' + key + r'", new String\[\]\{(.*?)\}\}', i18n, re.S)
    if not m:
        failures.append(f"missing {key}")
        continue
    entries = re.findall(r'"((?:[^"\\]|\\.)*)"', m.group(1))
    if len(entries) != 21:
        failures.append(f"{key} has {len(entries)} languages, expected 21")
    for entry in entries:
        if re.search(r'developer|owner|relay|backend|server|APK|debug|internal', entry, re.I):
            failures.append(f"{key} developer wording: {entry}")
    if f'out.add("{key}")' not in updater:
        failures.append(f"Updater does not show {key}")
if "versionCode >= 33" not in updater:
    failures.append("Updater has no 5.6.0 (33) What's New branch")
if failures:
    for failure in failures:
        print("FAIL: " + failure, file=sys.stderr)
    sys.exit(1)
print("Wording scan: 5.6.0 What's New standard in all 21 languages")
PYEOF2
