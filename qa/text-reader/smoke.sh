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
# Reuse the synthetic TXT already proven to exist in the real library Room index.
# Its resolved path comes from the app, never from assumptions about Android aliases.
adb shell am force-stop "$pkg"
for suffix in "" "-wal"; do
  adb exec-out run-as "$pkg" cat "databases/aqlam-index.db$suffix" > "$tmp/aqlam-index.db$suffix" || true
done
real_book="$(python3 - "$tmp/aqlam-index.db" <<'PYBOOK'
import sqlite3
import sys

with sqlite3.connect(sys.argv[1]) as database:
    row = database.execute(
        "SELECT path FROM books WHERE title = ?", ("AqlamPerformanceMigration.txt",)
    ).fetchone()
    if row is None:
        raise SystemExit("The verified Room fixture was not available")
    print(row[0])
PYBOOK
)"
test -n "$real_book"
printf 'Opening verified text fixture: %s\n' "$real_book"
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
