"""ADB UI smoke test for the disposable CI emulator."""
import shlex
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
    try:
        root = dump()
        print("Visible UI:", [(n.get("text"), n.get("content-desc"), n.get("resource-id"), n.get("enabled")) for n in root.iter("node") if n.get("text") or n.get("content-desc") or n.get("resource-id")], flush=True)
    except Exception as exc:
        print("UI dump failed:", exc, flush=True)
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
    # Android 11+ disallows selecting the storage root or Downloads root.
    # Create a dedicated selectable folder before launching DocumentsUI.
    adb("shell", "mkdir", "-p", "/sdcard/Documents/KomoraCI")
    tap(["Select a folder"])
    snapshot("00-picker-initial")
    try:
        tap(["Use this folder", "USE THIS FOLDER"], 5)
    except AssertionError:
        # Navigate to a dedicated folder; the picker may start in Downloads.
        try:
            tap(["Documents"], 5)
        except AssertionError:
            tap(["Show roots", "Open navigation drawer"], 10)
            try:
                tap(["Internal storage", "Pixel 6", "sdk_gphone64_x86_64"], 10)
            except AssertionError:
                tap(["Documents"], 5)
            try:
                tap(["Documents"], 5)
            except AssertionError:
                pass
        tap(["KomoraCI"], 15)
        snapshot("00-picker-folder")
        tap(["Use this folder", "USE THIS FOLDER"], 20)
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
    # Live import through the unchanged UI, followed by on-device file assertions.
    tap(["취소"])
    tap(["URL로 만화 가져오기"])
    tap(["DC인사이드 게시글 URL"])
    url = "https://m.dcinside.com/board/comic_new6/7195099"
    adb("shell", "input", "text", url)
    tap(["가져오기"])
    deadline = time.monotonic() + 420
    while time.monotonic() < deadline:
        paths = adb("shell", "find", "/sdcard", "-name", ".komora-source.txt", check=False).decode(errors="replace").splitlines()
        matching = []
        for path in paths:
            if not path.startswith("/sdcard/"):
                continue
            # Quote remote paths because imported titles may contain spaces.
            if adb("shell", "cat " + shlex.quote(path), check=False).decode(errors="replace").strip() == url:
                matching.append(path)
        if matching:
            manga = matching[0].rsplit("/", 1)[0]
            chapter = manga + "/Chapter 1"
            listing = adb("shell", "ls -1 " + shlex.quote(chapter)).decode().splitlines()
            pages = [name for name in listing if re.fullmatch(r"\d{4}\.(jpg|png|gif|webp)", name)]
            assert pages, "No saved comic pages"
            assert [int(name[:4]) for name in pages] == list(range(1, len(pages) + 1)), "Non-contiguous page order"
            for name in pages:
                size = adb("shell", "wc -c < " + shlex.quote(chapter + "/" + name)).decode().strip()
                assert int(size) > 0, "Empty saved page: " + name
            print("PASS: live DC import, saved pages:", len(pages))
            snapshot("04-live-import")
            break
        time.sleep(5)
    else:
        raise AssertionError("Live DC import did not create source metadata within 420 seconds")
    print("PASS: launch, onboarding, More menu, URL dialog, unsupported URL rejection, live import")
finally:
    try:
        snapshot("final")
    finally:
        (OUT / "logcat.txt").write_bytes(adb("logcat", "-d", check=False))
        (OUT / "activity.txt").write_bytes(adb("shell", "dumpsys", "activity", "activities", check=False))
