#!/usr/bin/env bash
set -euo pipefail
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
dir="$(cd "$(dirname "$0")" && pwd)"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
bt="$ANDROID_HOME/build-tools/35.0.0"
android="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir "$tmp/classes" "$tmp/dex"
javac --release 8 -cp "$android" -d "$tmp/classes" "$dir"/*.java
"$bt/d8" --lib "$android" --min-api 26 --output "$tmp/dex" $(find "$tmp/classes" -name '*.class')
"$bt/aapt2" link -I "$android" --manifest "$dir/AndroidManifest.xml" -o "$tmp/unsigned.apk"
(cd "$tmp/dex" && zip -q "$tmp/unsigned.apk" classes.dex)
"$bt/zipalign" -p -f 4 "$tmp/unsigned.apk" "$tmp/aligned.apk"
keytool -genkeypair -keyalg RSA -keysize 2048 -keystore "$tmp/test.jks" -storepass android \
  -keypass android -alias ephemeral_fixture -dname CN=OpenWithFixture -validity 2 >/dev/null 2>&1
"$bt/apksigner" sign --ks "$tmp/test.jks" --ks-pass pass:android --out "$tmp/fixture.apk" "$tmp/aligned.apk"
adb install "$tmp/fixture.apk"
adb install "$1"
adb logcat -c
if ! python3 "$dir/verify.py"; then
  adb logcat -d -t 350 > "${RUNNER_TEMP:-/tmp}/open-with-logcat.txt"
  adb shell uiautomator dump /sdcard/aqlam-open-with-test.xml || true
  adb pull /sdcard/aqlam-open-with-test.xml "${RUNNER_TEMP:-/tmp}/open-with-hierarchy.xml" || true
  exit 1
fi
adb uninstall com.aqlam.reader
adb uninstall com.aqlam.openwithfixture
