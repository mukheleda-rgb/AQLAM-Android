#!/usr/bin/env bash
set -euo pipefail
apk="${1:?APK required (disposable device only)}"
dir="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
python3 "$dir/generate.py" "$tmp/EpubSpineFixture.epub"
adb uninstall com.aqlam.reader >/dev/null 2>&1 || true
adb install "$apk"
adb shell appops set --uid com.aqlam.reader MANAGE_EXTERNAL_STORAGE allow
adb shell mkdir -p /sdcard/Download
adb push "$tmp/EpubSpineFixture.epub" /sdcard/Download/
adb shell input keyevent 82
adb shell am start -W -n com.aqlam.reader/.MainActivity
python3 "$dir/assert_modes.py"
