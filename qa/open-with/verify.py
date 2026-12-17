import subprocess
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.aqlam.reader"
FIXTURE = "com.aqlam.openwithfixture/.FilesActivity"
ORIGIN = "Open-with fixture origin"


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, errors="replace", timeout=45)


def handlers(mime):
    return adb("shell", "cmd", "package", "query-activities", "--components", "-a",
               "android.intent.action.VIEW", "-d", "content://qa.file/document/1", "-t", mime)


for kind in ("application/pdf", "application/epub+zip", "text/plain", "application/msword"):
    assert PACKAGE + "/.ExternalReadingActivity" in handlers(kind), (kind, handlers(kind))
assert PACKAGE not in handlers("application/octet-stream")
assert PACKAGE not in handlers("image/png")


def wait_for(text):
    last = []
    for _ in range(24):
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/aqlam-open-with-test.xml")
            tree = ET.fromstring(adb("shell", "cat", "/sdcard/aqlam-open-with-test.xml"))
            last = [f"{node.get('text', '')}:{node.get('content-desc', '')}" for node in tree.iter("node")]
            if any(text in label for label in last):
                return
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        time.sleep(.35)
    raise AssertionError((text, last))


def request(which):
    adb("shell", "am", "force-stop", "com.aqlam.openwithfixture")
    started = adb("shell", "am", "start", "-W", "-n", FIXTURE, "--es", "mode", which)
    assert "Error" not in started, started


adb("shell", "am", "force-stop", PACKAGE)
request("pdf")
# This content description only exists after PdfRenderer returns a real page bitmap.
wait_for("Open With PDF.pdf")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
wait_for(ORIGIN)

request("text")
wait_for("AQLAM_OPEN_WITH_TEXT")
adb("shell", "input", "keyevent", "KEYCODE_BACK")
wait_for(ORIGIN)
for rejected in ("fake", "nogrant"):
    request(rejected)
    wait_for(ORIGIN)
    resumed = adb("shell", "dumpsys", "activity", "activities")
    assert "topResumedActivity" in resumed and "FilesActivity" in resumed, resumed[-800:]
print("PDF and plain text opened through real temporary read grants; Back, bogus PDF, and missing grant checked.")
