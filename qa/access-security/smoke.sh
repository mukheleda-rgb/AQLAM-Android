#!/usr/bin/env bash
set -euo pipefail
# Run after the disposable Stage 5 relink fixture; never against a phone that holds user data.
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" ]]; then
  echo "Not an Android virtual device" >&2
  exit 1
fi
python3 - <<'PY'
import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.aqlam.reader"
COMPONENT = PACKAGE + "/.MainActivity"
KNOWN = "/storage/emulated/0/Download/AqlamPerformanceMoved.txt"
UNKNOWN = "/storage/emulated/0/Download/AqlamUnknownSecurityFixture.txt"
READER_MARKER = "QA_LAYOUT_PAGE"


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, errors="replace", timeout=45)


def wait_for(expected):
    texts = []
    for _ in range(20):
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/aqlam-access-security-ui.xml")
            tree = ET.fromstring(adb("shell", "cat", "/sdcard/aqlam-access-security-ui.xml"))
            texts = [node.get("text", "") for node in tree.iter("node")]
            in_reader = any(READER_MARKER in label for label in texts)
            home = any("by MOKHALAD" in label for label in texts)
            if (in_reader if expected == "reader" else home and not in_reader):
                return
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        time.sleep(0.5)
    raise AssertionError(f"Expected {expected} in the Stage 7 app, but found: {texts[:16]}")


def request(path):
    adb("shell", "am", "start", "-W", "--activity-single-top", "-n", COMPONENT, "--es", "open_book", path)


# The preceding test opened the known long TXT through its relocated library entry.
wait_for("reader")
adb("shell", "input", "keyevent", "4")
wait_for("home")
request(UNKNOWN)
wait_for("home")
request(KNOWN)
wait_for("reader")
adb("shell", "cmd", "uimode", "night", "yes")
try:
    wait_for("reader")
finally:
    adb("shell", "cmd", "uimode", "night", "auto")
print("The open activity ignored a path outside the library, opened its known book, and kept it on uiMode change.")
PY
