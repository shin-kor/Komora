"""ADB UI smoke test for the disposable CI emulator."""
import os
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

OUT = Path("komora-test-results")
OUT.mkdir(exist_ok=True)
PKG = "app.komora.dev"

def adb(*args, check=True):
    return subprocess.run(["adb", *args], check=check, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=45).stdout

def dump():
    adb("shell", "uiautomator", "dump", "/sdcard/komora-ui.xml")
    raw = adb("shell", "cat", "/sdcard/komora-ui.xml")
    (OUT / "last-ui.xml").write_bytes(raw)
    return ET.fromstring(raw)

def wait_node(labels, timeout=35):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            root = dump()
            for node in root.iter("node"):
                if node.get("enabled") == "true" and any(label == node.get(key) for label in labels for key in ("text", "content-desc")):
                    return node
        except (subprocess.SubprocessError, ET.ParseError):
            pass
        time.sleep(2)
    raise AssertionError("UI not found: " + repr(labels))

def tap(labels, timeout=35):
    node = wait_node(labels, timeout)
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.attrib["bounds"]))
    adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
    time.sleep(2)

def snapshot(name):
    (OUT / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))
    try:
        dump()
        (OUT / (name + ".xml")).write_bytes((OUT / "last-ui.xml").read_bytes())
    except Exception:
        pass

try:
    adb("install", "-r", "-g", "app/build/outputs/apk/debug/app-x86_64-debug.apk")
    adb("shell", "input", "keyevent", "82")
    adb("logcat", "-c")
    adb("shell", "am", "start", "-W", "-n", PKG + "/eu.kanade.tachiyomi.ui.main.MainActivity")
    tap(["Next"], 60)
    # Onboarding storage selection via Android DocumentsUI.
    tap(["Select a folder"])
    tap(["Use this folder", "USE THIS FOLDER"])
    tap(["Allow", "ALLOW"])
    tap(["Next"])
    tap(["Next"])
    tap(["Get started"])
    snapshot("01-home")
    tap(["More"], 60)
    tap(["URL로 만화 가져오기"])
    wait_node(["DC인사이드 게시글 URL"])
    snapshot("02-import-dialog")
    tap(["DC인사이드 게시글 URL"])
    adb("shell", "input", "text", "https://example.com/test")
    tap(["가져오기"])
    wait_node(["현재 DC인사이드 게시글만 지원합니다."])
    snapshot("03-invalid-source")
    print("PASS: launch, onboarding, More menu, URL dialog, unsupported URL rejection")
finally:
    try:
        snapshot("final")
    finally:
        (OUT / "logcat.txt").write_bytes(adb("logcat", "-d", check=False))
        (OUT / "activity.txt").write_bytes(adb("shell", "dumpsys", "activity", "activities", check=False))
