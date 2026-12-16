#!/usr/bin/env bash
set -euo pipefail
# Run on the disposable GitHub Actions emulator after qa/access-security/smoke.sh.
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
  echo "Not an Android virtual device" >&2
  exit 1
fi
python3 - <<'PY'
import re
import subprocess
import time
import xml.etree.ElementTree as ET

SETTINGS = ("الإعدادات", "Settings")
SEARCH = ("البحث في الإعدادات", "Search settings")
BACKUP = ("النسخ الاحتياطي والاستعادة", "Backup & restore")
APPEARANCE = ("المظهر والثيم والخلفيات", "Appearance, theme & backgrounds")
CLEAR = ("مسح", "Clear")


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, errors="replace", timeout=45)


def snapshot():
    adb("shell", "uiautomator", "dump", "/sdcard/aqlam-settings-test.xml")
    return ET.fromstring(adb("shell", "cat", "/sdcard/aqlam-settings-test.xml"))


def node_for(tree, labels):
    for node in tree.iter("node"):
        if node.get("text") in labels or node.get("content-desc") in labels:
            return node
    return None


def wait_for(labels, forbidden=()):
    last = None
    for _ in range(16):
        try:
            last = snapshot()
            node = node_for(last, labels)
            if node is not None and node_for(last, forbidden) is None:
                return node
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        time.sleep(0.5)
    if last is not None:
        print(ET.tostring(last, encoding="unicode")[:9000])
    raise AssertionError(f"Missing settings target {labels} while excluding {forbidden}")


def tap(node):
    rect = tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))
    if len(rect) != 4 or rect[2] <= rect[0] or rect[3] <= rect[1]:
        raise ValueError(f"Target not clickable: {rect}")
    adb("shell", "input", "tap", str((rect[0] + rect[2]) // 2), str((rect[1] + rect[3]) // 2))


adb("shell", "input", "keyevent", "4")
tap(wait_for(SETTINGS))
tap(wait_for(SEARCH))
adb("shell", "input", "text", "backup")
wait_for(BACKUP, forbidden=APPEARANCE)
tap(wait_for(CLEAR))
wait_for(APPEARANCE)
print("English query matched the correct section in Arabic or English settings, and clearing restored all sections.")
PY
