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

locate(("المكتبة", "Library"), tap=True, exact=True)
locate(("LegacyWordFixture",), tap=True, scroll=True)
print("Reader showed body marker:", locate(("AQLAMWORDMARKER7B43",)))

# Exercise the formatted DOC renderer on the real Android WebView as well.
root = ET.fromstring(adb("shell", "cat", "/sdcard/word-ui.xml"))
x1, y1, x2, y2 = map(int, re.findall(r"\d+", root[0].get("bounds", "")))
adb("shell", "input", "tap", str((x1 + x2)//2), str((y1 + y2)//2))
locate(("التنقّل", "Navigation"), tap=True, exact=True)
locate(("العرض المنسّق والفهرس", "Formatted layout and contents"), tap=True, exact=True)
locate(("عرض منسّق", "Formatted view"), exact=True)
locate(("AQLAMWORDMARKER7B43",))
locate(("نصي", "Text"), tap=True, exact=True)
locate(("AQLAMWORDMARKER7B43",))
print("Legacy DOC formatted layout and return to text verified.")

adb("shell", "input", "keyevent", "4")
locate(("WordFormattedFixture",), tap=True, scroll=True)
locate(("AQLAMFORMATTEDFIRST",))
root = ET.fromstring(adb("shell", "cat", "/sdcard/word-ui.xml"))
x1, y1, x2, y2 = map(int, re.findall(r"\d+", root[0].get("bounds", "")))
adb("shell", "input", "tap", str((x1 + x2)//2), str((y1 + y2)//2))
locate(("التنقّل", "Navigation"), tap=True, exact=True)
locate(("العرض المنسّق والفهرس", "Formatted layout and contents"), tap=True, exact=True)
locate(("AQLAMFORMATTEDFIRST",))
locate(("الفهرس", "Contents"), tap=True, exact=True)
locate(("Second Chapter",), tap=True, exact=True)
locate(("AQLAMFORMATTEDSECOND",))
print("DOCX formatted layout and clickable heading navigation verified.")
