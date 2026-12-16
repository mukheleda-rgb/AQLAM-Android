"""Assert the real Compose reader shows document text, never its filename alone."""
import subprocess
import time
import xml.etree.ElementTree as ET
import re

def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, errors="replace", timeout=45)

def locate(needles, *, tap=False, exact=False, scroll=False):
    last = ""
    root = None
    for attempt in range(12):
        try:
            adb("shell", "uiautomator", "dump", "/sdcard/word-ui.xml")
            last = adb("shell", "cat", "/sdcard/word-ui.xml")
            root = ET.fromstring(last)
            for n in root.iter("node"):
                fields = (n.get("text", ""), n.get("content-desc", ""))
                if not any(w == field if exact else w in field for w in needles for field in fields):
                    continue
                if tap:
                    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds", "")))
                    if x1 == x2 or y1 == y2:
                        continue
                    adb("shell", "input", "tap", str((x1 + x2)//2), str((y1 + y2)//2))
                return n.get("text", "")
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        if scroll and root is not None and len(root) and attempt in (3, 6, 9):
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", root[0].get("bounds", "")))
            adb("shell", "input", "swipe", str((x1+x2)//2), str(y1+(y2-y1)*3//4),
                str((x1+x2)//2), str(y1+(y2-y1)//3), "450")
        time.sleep(1)
    if last:
        print(last)
    raise RuntimeError(f"Expected UI text not found: {needles}")

def hierarchy():
    adb("shell", "uiautomator", "dump", "/sdcard/epub-ui.xml")
    return ET.fromstring(adb("shell", "cat", "/sdcard/epub-ui.xml"))

def bounds(n):
    return tuple(map(int, re.findall(r"\d+", n.get("bounds", ""))))

locate(("المكتبة", "Library"), tap=True, exact=True)
locate(("EpubSpineFixture",), tap=True, scroll=True)
locate(("AQLAMSPINEFIRST41",))
root = hierarchy()
x1, y1, x2, y2 = bounds(root[0])
adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
for labels in (("التنقّل", "Navigation"), ("المظهر", "Appearance"),
               ("البحث", "Search"), ("المزيد", "More")):
    locate(labels, exact=True)
locate(("التنقّل", "Navigation"), tap=True, exact=True)
locate(("عرض EPUB الأصلي والفهرس", "EPUB layout and contents"), tap=True, exact=True)
print("Four labelled reader toolbar groups and EPUB navigation menu verified.")

locate(("الفهرس", "Contents"), tap=True, exact=True)
locate(("Spine Second Chapter",), tap=True, exact=True)
locate(("AQLAMSPINESECOND52",))
locate(("نصي", "Text"), tap=True, exact=True)
locate(("AQLAMSPINESECOND52",))
print("EPUB spine order and original → Text chapter handoff verified.")
