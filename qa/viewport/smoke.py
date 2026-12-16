"""Disposably verify the shared background and library tools on the Debug emulator."""
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET
import zlib

PKG = "com.aqlam.reader"


def adb(*args, bytes_in=None, timeout=28):
    return subprocess.check_output(["adb", *args], input=bytes_in, timeout=timeout, stderr=subprocess.STDOUT)


def chunk(name, body):
    return struct.pack(">I", len(body)) + name + body + struct.pack(">I", zlib.crc32(name + body))


def image_fixture():
    width = height = 128
    pixels = b"".join(
        b"\0" + b"".join(bytes((165 + x // 4, 9 + y // 8, 154)) for x in range(width))
        for y in range(height)
    )
    header = struct.pack(">2I5B", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b"")


def walk():
    path = "/sdcard/aqlam-viewport.xml"
    adb("shell", "uiautomator", "dump", path, timeout=18)
    return list(ET.fromstring(adb("exec-out", "cat", path)).iter("node"))


def find(tree, name):
    return next((n for n in tree if n.get("text") == name or n.get("content-desc") == name), None)


def wait(*names):
    until = time.monotonic() + 45
    seen = []
    while time.monotonic() < until:
        try:
            seen = walk()
            found = [find(seen, name) for name in names]
            if all(n is not None for n in found):
                return found
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        time.sleep(.6)
    raise AssertionError(f"Missing {names}; visible {[n.get('text') for n in seen if n.get('text')][:35]}")


def rect(node):
    return tuple(map(int, re.findall(r"\d+", node.get("bounds", ""))))


def tap(node):
    l, t, r, b = rect(node)
    adb("shell", "input", "tap", str((l + r) // 2), str((t + b) // 2))


def header_pixels():
    raw = adb("exec-out", "screencap")
    width, height, fmt = struct.unpack_from("<3I", raw)
    start = len(raw) - width * height * 4
    assert fmt in (1, 2) and start in (12, 16), (width, height, fmt, start)
    return [
        tuple(raw[start+(y*width+x)*4:start+(y*width+x)*4+3])
        for x, y in ((width//18, height//16), (width//10, height//13), (width*9//10, height//13))
    ]


def fixed_header():
    until = time.monotonic() + 15
    pixels = []
    while time.monotonic() < until:
        pixels = header_pixels()
        if all(red > 135 and green < 55 and blue > 115 for red, green, blue in pixels):
            return pixels
        time.sleep(.4)
    raise AssertionError(f"Background is not visible behind the brand chrome: {pixels}")


assert adb("shell", "getprop", "ro.kernel.qemu").strip() == b"1", "Do not run on a real device."
adb("shell", "am", "force-stop", PKG)
adb("shell", "-T", "run-as", PKG, "sh", "-c", "'mkdir -p files; cat > files/bg7'", bytes_in=image_fixture())
preference_xml = b"""<?xml version="1.0" encoding="utf-8" standalone="yes" ?>
<map>
  <boolean name="arabic" value="false"/>
  <boolean name="dark" value="true"/>
  <boolean name="unified" value="true"/>
  <boolean name="panoramic" value="false"/>
  <boolean name="reduceMotion" value="true"/>
  <boolean name="legacyStorageEnabled" value="false"/>
  <float name="bgDim" value="0.0"/>
  <float name="bgBlur" value="0.0"/>
</map>
"""
adb("shell", "-T", "run-as", PKG, "sh", "-c",
    "'mkdir -p shared_prefs; cat > shared_prefs/mira.xml'", bytes_in=preference_xml)
adb("shell", "am", "start", "-W", "-n", PKG + "/.MainActivity")
library, = wait("Library")
before = fixed_header()
tap(library)
tools = wait("Choose folder", "Rescan", "Scan device")
after = fixed_header()
for a, b in zip(before, after):
    assert all(abs(c - d) <= 5 for c, d in zip(a, b)), (before, after)
bounds = [rect(tool) for tool in tools]
assert max(r[1] for r in bounds) < min(r[3] for r in bounds), bounds
tap(tools[-1])
enable, cancel = wait("Enable device scan", "Cancel")
tap(cancel)
wait("Choose folder", "Rescan", "Scan device")
print("Unified header stays fixed, all three library tools share a row, and device scan requires consent.")
