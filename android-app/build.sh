#!/usr/bin/env bash
# Manual lightweight Android build (no Gradle): aapt2 -> javac -> d8 -> zipalign -> apksigner
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLS_DIR="$HOME/workspace/tools"
# Pick the installed JDK 17 under ~/workspace/tools (override with JAVA_HOME).
if [ -z "${JAVA_HOME:-}" ]; then
  JAVA_HOME="$(ls -d "$TOOLS_DIR"/jdk-17* 2>/dev/null | head -1)"
fi
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
# Keep Java memory modest on this machine.
export JAVA_OPTS="${JAVA_OPTS:--Xmx512m}"

SDK_DIR="${ANDROID_SDK_ROOT:-$TOOLS_DIR/android-sdk}"
BUILD_TOOLS="$SDK_DIR/build-tools/34.0.0"
ANDROID_JAR="$SDK_DIR/platforms/android-35/android.jar"
BUILD_DIR="$PROJECT_DIR/build"
# HELD release: v5.6.1, Live Stats latest-snapshot fix.
# Certificate pins recaptured live 2026-12-27; expiry 2028-01-01.
# Do not push until user says. Output is the held file only;
# live-served files are never touched here.
OUT_APK="${OUT_APK:-$PROJECT_DIR/dist/venom-ban-checker-v5.6.1-held.apk}"
KEYSTORE="$PROJECT_DIR/signing/venombanchecker-release.jks"
KEYSTORE_PASS_FILE="$PROJECT_DIR/signing/keystore-password.txt"
KEY_ALIAS="venombanchecker"

for required in "$BUILD_TOOLS/aapt2" "$BUILD_TOOLS/d8" "$BUILD_TOOLS/zipalign" \
                "$BUILD_TOOLS/apksigner" "$ANDROID_JAR" "$KEYSTORE" "$KEYSTORE_PASS_FILE"; do
  if [ ! -e "$required" ]; then
    echo "Missing required file: $required" >&2
    echo "See README.md for toolchain setup." >&2
    exit 1
  fi
done

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$PROJECT_DIR/dist"

echo "==> Generating launcher icons from the existing bot logo"
python3 "$PROJECT_DIR/tools/make_icons.py"

echo "==> Compiling resources"
"$BUILD_TOOLS/aapt2" compile --dir "$PROJECT_DIR/res" -o "$BUILD_DIR/res.zip"

echo "==> Linking APK resources + manifest"
"$BUILD_TOOLS/aapt2" link \
  -o "$BUILD_DIR/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$PROJECT_DIR/AndroidManifest.xml" \
  --enable-sparse-encoding \
  "$BUILD_DIR/res.zip" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 24 \
  --target-sdk-version 35 \
  --version-code 34 \
  --version-name 5.6.1

echo "==> Compiling Java"
find "$PROJECT_DIR/src" "$BUILD_DIR/gen" -name '*.java' > "$BUILD_DIR/sources.txt"
javac -J-Xmx384m --release 8 -encoding UTF-8 \
  -cp "$ANDROID_JAR" \
  -d "$BUILD_DIR/classes" \
  @"$BUILD_DIR/sources.txt"

echo "==> Obfuscating + dexing (R8 release: rename/minify)"
# R8 renames/minifies app classes; manifest components and R are
# kept by proguard-rules.pro. No reflection is used in the app.
R8_JAR="$SDK_DIR/cmdline-tools/latest/lib/r8.jar"
if [ -e "$R8_JAR" ]; then
  (cd "$BUILD_DIR/classes" && zip -qr "$BUILD_DIR/classes.jar" .)
  "$JAVA_HOME/bin/java" -Xmx512m -cp "$R8_JAR" com.android.tools.r8.R8 --release \
    --min-api 24 --lib "$ANDROID_JAR" \
    --pg-conf "$PROJECT_DIR/proguard-rules.pro" \
    --pg-map-output "$BUILD_DIR/mapping.txt" \
    --output "$BUILD_DIR/dex" \
    "$BUILD_DIR/classes.jar"
else
  echo "R8 not found, falling back to d8 (no obfuscation)" >&2
  # shellcheck disable=SC2046
  "$BUILD_TOOLS/d8" --release --min-api 24 --lib "$ANDROID_JAR" \
    --output "$BUILD_DIR/dex" \
    $(find "$BUILD_DIR/classes" -name '*.class')
fi

echo "==> Packaging classes.dex"
(cd "$BUILD_DIR/dex" && zip -q "$BUILD_DIR/unsigned.apk" classes.dex)

echo "==> Aligning"
"$BUILD_TOOLS/zipalign" -f -p 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

echo "==> Signing"
"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "file:$KEYSTORE_PASS_FILE" \
  --out "$OUT_APK" \
  "$BUILD_DIR/aligned.apk"

echo "==> Verifying signature"
"$BUILD_TOOLS/apksigner" verify --verbose "$OUT_APK"

echo "==> Badging"
"$BUILD_TOOLS/aapt2" dump badging "$OUT_APK" > "$BUILD_DIR/badging.txt"
head -8 "$BUILD_DIR/badging.txt"

if [ -e "$BUILD_DIR/mapping.txt" ]; then
  echo "R8 mapping: $BUILD_DIR/mapping.txt ($(wc -c < "$BUILD_DIR/mapping.txt") bytes)"
fi
ls -lh "$OUT_APK"
echo "Done: $OUT_APK"
