#!/usr/bin/env bash
set -euo pipefail
# After qa/text-reader/smoke.sh. All records and file paths below are disposable test fixtures.
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
  echo "Not an Android virtual device" >&2
  exit 1
fi
pkg=com.aqlam.reader
source=/storage/emulated/0/Download/AqlamPerformanceMigration.txt
target=/storage/emulated/0/Download/AqlamPerformanceMoved.txt
offset="$(python3 - "$source" <<'PY'
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

def data(name):
    return subprocess.check_output(
        ["adb", "exec-out", "run-as", "com.aqlam.reader", "cat", f"shared_prefs/{name}.xml"],
        stderr=subprocess.STDOUT, timeout=15,
    )

old = sys.argv[1]
for _ in range(18):
    try:
        identities = data("book_identity_v1")
        if old.encode() in identities and b"sha256-v1:" in identities:
            reading = ET.fromstring(data("reading"))
            item = next((row for row in reading if row.get("name") == "textOffset:" + old), None)
            if item is not None:
                print(item.get("value"))
                break
    except (subprocess.SubprocessError, ET.ParseError):
        pass
    time.sleep(1)
else:
    raise SystemExit("No original identity/progress could be verified before moving the fixture")
PY
)"
adb shell am force-stop "$pkg"
adb shell mv "$source" "$target"
adb shell am start -W -n "$pkg/.MainActivity" --es open_book "$target"
python3 - "$source" "$target" "$offset" <<'PY'
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

old, new, expected = sys.argv[1:]

def shared(name):
    out = subprocess.check_output(
        ["adb", "exec-out", "run-as", "com.aqlam.reader", "cat", f"shared_prefs/{name}.xml"],
        stderr=subprocess.STDOUT, timeout=15,
    )
    return {el.get("name"): el.get("value", el.text) for el in ET.fromstring(out)}

for _ in range(30):
    try:
        reading = shared("reading")
        recent = shared("mira").get("recent", "")
        positions = (
            reading.get("textOffset:" + new) == expected
            and reading.get("textNote:" + new + ":1600") == "QA_LEGACY_NOTE"
            and ":0.2:3" in reading.get("textPageMarks:" + new, "")
            and "textOffset:" + old not in reading
            and new in recent
        )
        if positions:
            print("Moved TXT kept progress, old note, mark colour and recent-book entry on Android.")
            break
    except (subprocess.SubprocessError, ET.ParseError):
        pass
    time.sleep(1)
else:
    raise SystemExit("Could not verify real metadata reattachment after moving the TXT")
PY
