#!/bin/bash
# Manual APK build for Nviime Walls v1.78 (no Gradle).
# Same proven pipeline as Zplit: kotlinc + aapt2 + d8 + zipalign + apksigner,
# local tools only.
set -e
export JAVA_HOME=~/workspace/tools/jdk
export PATH=$JAVA_HOME/bin:$PATH
BT=~/workspace/tools/android-sdk/build-tools/34.0.0
AJ=~/workspace/tools/android-sdk/platforms/android-34/android.jar
cd ~/workspace/wallpaper-app
mkdir -p manual-build/dex

# 1. Compile Kotlin (no app R class is referenced; only android.R)
export JAVA_OPTS="-Xmx1536M -Xms256M"
~/workspace/tools/kotlinc/bin/kotlinc -classpath $AJ -jvm-target 17 \
  -d manual-build/classes.jar app/src/main/java/com/nviime/walls/*.kt

# 2. Resources + manifest (build copy of the manifest carries the package attr)
sed 's|<manifest xmlns:android="http://schemas.android.com/apk/res/android">|<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.nviime.walls">|' \
  app/src/main/AndroidManifest.xml > manual-build/AndroidManifest.xml
$BT/aapt2 compile --dir app/src/main/res -o manual-build/res.zip
$BT/aapt2 link -o manual-build/app-unsigned.apk -I $AJ \
  --manifest manual-build/AndroidManifest.xml manual-build/res.zip -A app/src/main/assets \
  --min-sdk-version 26 --target-sdk-version 34 --version-code 79 --version-name 1.78

# 3. Dex (app classes + Kotlin stdlib) and package
$BT/d8 --min-api 26 --lib $AJ --output manual-build/dex \
  manual-build/classes.jar ~/workspace/tools/kotlinc/lib/kotlin-stdlib.jar
(cd manual-build/dex && zip -q -j ../app-unsigned.apk classes.dex)

# 4. Align + sign with the walls release key (password in .keystore-pass.txt)
$BT/zipalign -f 4 manual-build/app-unsigned.apk manual-build/app-aligned.apk
KS_PASS="$(cat .keystore-pass.txt)" $BT/apksigner sign --ks walls-release.keystore \
  --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --out NviimeWalls-v1.78.apk manual-build/app-aligned.apk

$BT/apksigner verify NviimeWalls-v1.78.apk
$BT/aapt dump badging NviimeWalls-v1.78.apk | head -8
echo "DONE: ~/workspace/wallpaper-app/NviimeWalls-v1.78.apk"
