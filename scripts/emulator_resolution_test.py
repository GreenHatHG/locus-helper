#!/usr/bin/env python3
"""Resolution-independence test for the Locus automation flow.

Drives two emulators (any resolution) through the full accessibility flow:
map -> main menu -> 我的库 -> create/reuse folders -> Locus API import ->
folder picker -> stop at Locus's manual 导入 step.

Prerequisites:
- Emulator with Chinese locale (zh-CN), Locus Map installed, signed in past
  the first-run start screen.
- Locus Helper APK installed, accessibility service enabled:
    adb shell settings put secure enabled_accessibility_services \
      com.example.locushelper/com.example.locushelper.LocusAutomationService
    adb shell settings put secure accessibility_enabled 1
- Host python3 only. No extra packages.

Usage:
    python3 scripts/emulator_resolution_test.py <adb-serial> <parent> <route> <case-name>

Example:
    python3 scripts/emulator_resolution_test.py emulator-5554 P1080 R1080 base
"""
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ADB = "/opt/homebrew/bin/adb"


def sh(serial, *args, check=True):
    r = subprocess.run([ADB, "-s", serial, "shell", *args], capture_output=True, text=True)
    if r.returncode != 0 and "daemon not running" in r.stderr:
        time.sleep(3)
        r = subprocess.run([ADB, "-s", serial, "shell", *args], capture_output=True, text=True)
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {serial} {args}: {r.stderr}")
    return r.stdout.replace("\r\n", "\n")


def dump(serial):
    sh(serial, "uiautomator", "dump", "/sdcard/ui.xml")
    return ET.fromstring(sh(serial, "cat", "/sdcard/ui.xml"))


def center(bounds):
    x1, y1, x2, y2 = map(int, re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds).groups())
    return (x1 + x2) // 2, (y1 + y2) // 2


def tap(serial, bounds):
    x, y = center(bounds)
    sh(serial, "input", "tap", str(x), str(y))
    return x, y


def tap_text(serial, text):
    for n in dump(serial).iter("node"):
        if text in (n.get("text"), n.get("content-desc")) and n.get("bounds"):
            print(f"tapped {text!r} at {tap(serial, n.get('bounds'))}")
            return True
    return False


def in_map(serial):
    return any(
        n.get("resource-id") == "menion.android.locus:id/bottom_buttons_bar_menu"
        for n in dump(serial).iter("node")
    )


def back_to_map(serial):
    """Bring Locus to the map screen. Handles the first-run start screen."""
    sh(serial, "am", "start", "-n",
       "menion.android.locus/com.asamm.locus.basic.features.mainActivity.MainActivityMap")
    time.sleep(3)
    # Fresh install / wiped VM shows the start screen with a 开始 button first.
    for _ in range(4):
        if in_map(serial):
            return True
        tap_text(serial, "开始") or sh(serial, "input", "keyevent", "KEYCODE_BACK")
        time.sleep(2)
    return in_map(serial)


def set_edittext(serial, bounds, text):
    tap(serial, bounds)
    time.sleep(0.4)
    sh(serial, "input", "keyevent", "KEYCODE_MOVE_END", *["KEYCODE_DEL"] * 40)
    sh(serial, "input", "text", text)
    time.sleep(0.3)


def run_case(serial, parent, route, name, timeout_s=75):
    result = {"name": name, "serial": serial, "parent": parent, "route": route}
    result["started_from_map"] = back_to_map(serial)
    sh(serial, "am", "start", "-n", "com.example.locushelper/.MainActivity")
    time.sleep(2.5)
    edits = [n for n in dump(serial).iter("node") if n.get("class") == "android.widget.EditText"]
    if len(edits) != 2:
        result["error"] = f"expected 2 EditTexts, got {len(edits)}"
        return result
    edits.sort(key=lambda n: center(n.get("bounds"))[1])
    set_edittext(serial, edits[0].get("bounds"), parent)
    set_edittext(serial, edits[1].get("bounds"), route)
    # On small screens the IME opens fullscreen extract mode and swallows taps
    # aimed at the button. BACK closes the IME; ESC does not.
    sh(serial, "input", "keyevent", "4")
    time.sleep(0.8)
    sh(serial, "logcat", "-c")
    btn = next((n for n in dump(serial).iter("node")
                if (n.get("text") or "").upper() == "CREATE FOLDER AND IMPORT GPX"), None)
    if btn is None:
        result["error"] = "import button not found"
        return result
    tap(serial, btn.get("bounds"))
    deadline, logs, outcome = time.time() + timeout_s, "", None
    while time.time() < deadline:
        time.sleep(2)
        logs = sh(serial, "logcat", "-d", "-s", "LocusAutomation:*")
        toasts = [l for l in logs.splitlines() if "toast:" in l]
        if any("Folder selected" in l for l in toasts):
            outcome = "done"
            break
        if toasts:
            outcome, result["toasts"] = "toast_other", toasts
            break
    result["outcome"] = outcome or "timeout"
    result["elapsed_s"] = round(timeout_s - (deadline - time.time()), 1)
    xml = sh(serial, "cat", "/sdcard/final_ui.xml", check=False)
    try:
        texts = [n.get("text") for n in ET.fromstring(xml).iter("node") if n.get("text")]
        result["final_target_matches"] = route in texts
        result["final_has_import_btn"] = "导入" in texts or "Import" in texts
    except ET.ParseError:
        pass
    result["focus"] = next((l.strip() for l in sh(serial, "dumpsys", "window").splitlines()
                            if "mCurrentFocus=" in l), "")
    return result


if __name__ == "__main__":
    if len(sys.argv) != 5:
        sys.exit(__doc__)
    res = run_case(*sys.argv[1:])
    with open(f"/tmp/{sys.argv[4]}.json", "w") as f:
        json.dump(res, f, ensure_ascii=False, indent=2)
    print(json.dumps(res, ensure_ascii=False, indent=2))
