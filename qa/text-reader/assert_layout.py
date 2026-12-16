"""Exercise legacy text coordinates, repagination, and the real vertical pager."""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG = "com.aqlam.reader"
BOOK = sys.argv[1]


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, errors="replace", timeout=45)


def prefs():
    return ET.fromstring(adb("shell", "run-as", PKG, "cat", "shared_prefs/reading.xml"))


def value(name):
    entry = next((node for node in prefs() if node.get("name") == name), None)
    return None if entry is None else entry.get("value", entry.text)


def check_until(predicate, failure):
    previous = None
    for _ in range(30):
        try:
            previous = predicate()
            if previous is not None and previous is not False:
                return previous
        except (ET.ParseError, subprocess.SubprocessError):
            pass
        time.sleep(0.5)
    raise AssertionError(failure)


def coords(node):
    return tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))


def find(*labels):
    adb("shell", "uiautomator", "dump", "/sdcard/aqlam-layout-ui.xml")
    tree = ET.fromstring(adb("shell", "cat", "/sdcard/aqlam-layout-ui.xml"))
    for node in tree.iter("node"):
        if any(label in node.get("text", "") or label == node.get("content-desc", "") for label in labels):
            x0, y0, x1, y1 = coords(node)
            if x1 > x0 and y1 > y0:
                return node
    return None


def tap(node):
    x0, y0, x1, y1 = coords(node)
    adb("shell", "input", "tap", str((x0 + x1) // 2), str((y0 + y1) // 2))


tap(check_until(lambda: find("المكتبة", "Library"), "Library tab not found"))
tap(check_until(lambda: find("AqlamLayoutFixture"), "Text fixture not scanned"))
check_until(lambda: find("QA_LAYOUT_PAGE"), "Real reader text missing")
check_until(lambda: value("textOffset:" + BOOK) == "1600", "Old page 1 was not migrated to offset 1600")
assert value("textNote:" + BOOK + ":1600") == "QA_LEGACY_NOTE"
assert ":0.2:3" in value("textPageMarks:" + BOOK)

old_page_count = int(value("total:" + BOOK))
size_line = adb("shell", "wm", "size").strip().splitlines()[-1]
width, height = map(int, re.search(r"(\d+)x(\d+)", size_line).groups())
resized_width = width * 3 // 4
resized_height = height * 3 // 4
adb("shell", "wm", "size", f"{resized_width}x{resized_height}")
check_until(lambda: int(value("total:" + BOOK)) > old_page_count, "Smaller display did not repaginate")
assert value("textOffset:" + BOOK) == "1600"
check_until(lambda: find("QA_LAYOUT_PAGE"), "Real reader text disappeared after resize")

x = str(resized_width // 2)
adb("shell", "input", "swipe", x, str(resized_height * 3 // 4), x, str(resized_height // 4), "400")
check_until(lambda: int(value("textOffset:" + BOOK)) > 1600, "Vertical swipe did not turn a page")
print("Text reader restored old progress and annotations, repaginated, and accepted vertical page turn.")
