#!/bin/bash
# Manual APK build for Nviime Walls v1.26 (no Gradle).
# Pipeline: kotlinc + aapt2 + d8 + zipalign + apksigner, local tools only.
#
# Required environment (point these at your own installs):
#   JAVA_HOME        JDK 17+
#   ANDROID_BT       Android build-tools dir (aapt2, d8, zipalign, apksigner)
#   ANDROID_JAR      android.jar for API 34
#   KOTLINC          kotlinc binary
#   KOTLIN_STDLIB    kotlin-stdlib.jar
#   KEYSTORE         your release keystore (never commit it)
#   KS_PASS          keystore/key password (never commit it)
# Optional:
#   VERSION_CODE (default 27), VERSION_NAME (default 1.26), OUT (default NviimeWalls-v1.26.apk)
set -e
cd "$(dirname "$0")"

: "${JAVA_HOME:?set JAVA_HOME}"
: "${ANDROID_BT:?set ANDROID_BT}"
: "${ANDROID_JAR:?set ANDROID_JAR}"
: "${KOTLINC:?set KOTLINC}"
: "${KOTLIN_STDLIB:?set KOTLIN_STDLIB}"
: "${KEYSTORE:?set KEYSTORE}"
: "${KS_PASS:?set KS_PASS}"
VERSION_CODE="${VERSION_CODE:-27}"
VERSION_NAME="${VERSION_NAME:-1.26}"
OUT="${OUT:-NviimeWalls-v${VERSION_NAME}.apk}"
export PATH="$JAVA_HOME/bin:$PATH"

mkdir -p manual-build/dex

# 1. Compile Kotlin (no app R class is referenced; only android.R)
export JAVA_OPTS="-Xmx1536M -Xms256M"
"$KOTLINC" -classpath "$ANDROID_JAR" -jvm-target 17 \
  -d manual-build/classes.jar app/src/main/java/com/nviime/walls/*.kt

# 2. Resources + manifest (build copy of the manifest carries the package attr)
sed 's|<manifest xmlns:android="http://schemas.android.com/apk/res/android">|<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.nviime.walls">|' \
  app/src/main/AndroidManifest.xml > manual-build/AndroidManifest.xml
"$ANDROID_BT/aapt2" compile --dir app/src/main/res -o manual-build/res.zip
"$ANDROID_BT/aapt2" link -o manual-build/app-unsigned.apk -I "$ANDROID_JAR" \
  --manifest manual-build/AndroidManifest.xml manual-build/res.zip -A app/src/main/assets \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VERSION_CODE" --version-name "$VERSION_NAME"

# 3. Dex (app classes + Kotlin stdlib) and package
"$ANDROID_BT/d8" --min-api 26 --lib "$ANDROID_JAR" --output manual-build/dex \
  manual-build/classes.jar "$KOTLIN_STDLIB"
(cd manual-build/dex && zip -q -j ../app-unsigned.apk classes.dex)

# 4. Align + sign with your release key
"$ANDROID_BT/zipalign" -f 4 manual-build/app-unsigned.apk manual-build/app-aligned.apk
"$ANDROID_BT/apksigner" sign --ks "$KEYSTORE" \
  --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --out "$OUT" manual-build/app-aligned.apk

"$ANDROID_BT/apksigner" verify "$OUT"
"$ANDROID_BT/aapt" dump badging "$OUT" | head -8
echo "DONE: $OUT"
