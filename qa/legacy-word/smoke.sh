#!/usr/bin/env bash
set -euo pipefail
apk="${1:?APK required}"
dir="$(cd "$(dirname "$0")" && pwd)"
pkg=com.aqlam.reader
( cd "$dir"; sha256sum -c sha256.txt )
adb uninstall "$pkg" >/dev/null 2>&1 || true
adb install "$apk"
adb shell appops set --uid "$pkg" MANAGE_EXTERNAL_STORAGE allow
adb shell appops get --uid "$pkg" MANAGE_EXTERNAL_STORAGE | grep -qi 'allow'
adb shell mkdir -p /sdcard/Download
adb push "$dir/LegacyWordFixture.doc" /sdcard/Download/LegacyWordFixture.doc
adb shell input keyevent 82
adb shell am start -W -n "$pkg/.MainActivity"
python3 "$dir/assert_reader.py"
