#!/usr/bin/env bash
set -euo pipefail

# Only call on the disposable GitHub emulator. Both installed packages below are temporary test copies.
old_apk="${1:?baseline Debug APK required}"
new_apk="${2:?current Debug APK required}"
dir="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
tools="$ANDROID_HOME/build-tools/35.0.0"
pkg=com.aqlam.reader
if ! adb devices | grep -Eq '^emulator-[0-9]+[[:space:]]+device$'; then
  echo "Not a disposable emulator" >&2
  exit 1
fi
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
  echo "Not an Android virtual device" >&2
  exit 1
fi
keytool -genkeypair -noprompt -keystore "$tmp/qa.jks" -storepass only-emulator -keypass only-emulator \
  -alias qa -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=AQLAM Disposable Migration Test'
"$tools/apksigner" sign --ks "$tmp/qa.jks" --ks-pass pass:only-emulator --ks-key-alias qa \
  --out "$tmp/old.apk" "$old_apk"
"$tools/apksigner" sign --ks "$tmp/qa.jks" --ks-pass pass:only-emulator --ks-key-alias qa \
  --out "$tmp/new.apk" "$new_apk"
adb uninstall "$pkg" >/dev/null 2>&1 || true
adb install "$tmp/old.apk"
adb shell appops set --uid "$pkg" MANAGE_EXTERNAL_STORAGE allow
adb shell mkdir -p /sdcard/Download
printf '%s\n' 'القُرْآنُ والكِتابُ AQLAMMIGRATIONSYNTHETIC' > "$tmp/AqlamPerformanceMigration.txt"
adb push "$tmp/AqlamPerformanceMigration.txt" /sdcard/Download/AqlamPerformanceMigration.txt
adb shell am start -W -n "$pkg/.MainActivity"
python3 "$dir/assert_db.py" 1
adb shell am force-stop "$pkg"
adb install -r "$tmp/new.apk"
adb shell appops set --uid "$pkg" MANAGE_EXTERNAL_STORAGE allow
adb shell am start -W -n "$pkg/.MainActivity"
python3 "$dir/assert_db.py" 2
