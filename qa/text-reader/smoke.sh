#!/usr/bin/env bash
set -euo pipefail
# Extends the previous Debug emulator test. Never run against a user's installed APK.
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
  echo "Not an Android virtual device" >&2
  exit 1
fi
dir="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"
trap 'adb shell wm size reset; rm -rf "$tmp"' EXIT
pkg=com.aqlam.reader
python3 - "$tmp/AqlamLayoutFixture.txt" <<'PY'
import sys
from pathlib import Path
paragraphs = [f"QA_LAYOUT_PAGE {i:03d} Reading a paragraph in the AQLAM text layout fixture."
              for i in range(230)]
Path(sys.argv[1]).write_text("\n\n".join(paragraphs), encoding="utf-8")
PY
adb shell am force-stop "$pkg"
# Use a private, synthetic book and the same reader entry point as the app widget.
relative_book=files/books/AqlamLayoutFixture.txt
private_root="$(adb shell run-as "$pkg" pwd -P | tr -d '\r')"
test -n "$private_root"
real_book="$private_root/$relative_book"
adb shell -T run-as "$pkg" sh -c "'mkdir -p files/books; cat > $relative_book'" < "$tmp/AqlamLayoutFixture.txt"
adb shell run-as "$pkg" test -s "$relative_book"
cat <<XML | adb shell -T run-as "$pkg" sh -c "'mkdir -p shared_prefs; cat > shared_prefs/reading.xml'"
<?xml version="1.0" encoding="utf-8" standalone="yes" ?>
<map>
    <int name="$real_book" value="1" />
    <int name="total:$real_book" value="11" />
    <boolean name="vertical" value="true" />
    <string name="note:$real_book:1">QA_LEGACY_NOTE</string>
    <string name="marks:$real_book">[&quot;1:0.2:3&quot;]</string>
</map>
XML
adb shell am start -W -n "$pkg/.MainActivity" --es open_book "$real_book"
python3 "$dir/assert_layout.py" "$real_book"
