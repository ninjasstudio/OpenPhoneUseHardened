"""Exercise the real history view on the disposable offline AOSP emulator."""
import re
import subprocess
import time
import xml.etree.ElementTree as ET


def adb(*args):
    return subprocess.check_output(["adb", "shell", *args], text=True)


def find(text):
    for _ in range(5):
        time.sleep(1)
        adb("uiautomator", "dump", "/data/local/tmp/phoneuse-ui.xml")
        root = ET.fromstring(adb("cat", "/data/local/tmp/phoneuse-ui.xml"))
        for node in root.iter("node"):
            if node.get("package") == "com.phoneuse.hardened" and node.get("text") == text:
                return node
    raise SystemExit(f"Missing UI element {text!r}")


def tap(text):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", find(text).get("bounds")))
    adb("input", "tap", str((x1+x2)//2), str((y1+y2)//2))


tap("History")
find("No requests yet")
tap("Clear calls and searches")
tap("Clear")
find("No requests yet")
tap("Tasks")
find("Scheduled tasks")
tap("Run")
find("OpenPhoneUse")
print("Android navigation and history checks passed")
