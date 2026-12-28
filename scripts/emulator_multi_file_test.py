#!/usr/bin/env python3
"""Multi-file end-to-end regression: SAF selection (gpx+kml+kmz) -> parse -> accessibility import.

Full chain, fully automated:
1. Locus map (handles first-run 开始 screen).
2. Helper MainActivity: fill folder names, tap file picker.
3. DocumentsUI: open Downloads, long-press first file (multi-select), tap the rest, OPEN.
4. Wait for "N / N file(s) ready" and no FAILED lines.
5. Start automation with Settings.Global locus_helper_auto_confirm=1 (test hook that taps
   Locus's final 导入 button; production default keeps the manual confirmation).
6. Poll logcat for "All N file(s) handed to Locus." — uiautomator dump is FORBIDDEN while
   the accessibility flow runs (service rebind resets the state machine), so only logcat
   is polled here. A final dump happens after the flow ends.

Prerequisites:
- Emulator, Locus installed, helper APK installed, accessibility service enabled:
    adb shell settings put secure enabled_accessibility_services \
      com.example.locushelper/com.example.locushelper.LocusAutomationService
    adb shell settings put secure accessibility_enabled 1
- Test files pushed to /sdcard/Download (track-a.gpx, points-b.kml, points-c.kmz).

Usage:
    python3 scripts/emulator_multi_file_test.py <adb-serial> [parent] [route]
"""
import json
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ADB = "/opt/homebrew/bin/adb"
FILES = ["track-a.gpx", "points-b.kml", "points-c.kmz"]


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


def tap_text(serial, text, attr="text"):
    d = dump(serial)
    parents = {c: p for p in d.iter("node") for c in p.iter("node")}
    for n in d.iter("node"):
        if text in (n.get(attr) or "") and n.get("bounds"):
            # Compose text leaves can report [0,0][0,0]; climb to the nearest
            # ancestor with a real area (usually the clickable Button/Surface).
            node = n
            while True:
                x, y = center(node.get("bounds"))
                if x != 0 or y != 0:
                    break
                node = parents.get(node)
                if node is None:
                    return False
            print(f"tapped {text!r} ({attr}) at {(x, y)}")
            sh(serial, "input", "tap", str(x), str(y))
            return True
    return False


def in_map(serial):
    return any(
        n.get("resource-id") == "menion.android.locus:id/bottom_buttons_bar_menu"
        for n in dump(serial).iter("node")
    )


def back_to_map(serial):
    sh(serial, "am", "start", "-n",
       "menion.android.locus/com.asamm.locus.basic.features.mainActivity.MainActivityMap")
    time.sleep(3)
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


def wait_for(fn, timeout_s, poll_s=2.0):
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        val = fn()
        if val is not None:
            return val
        time.sleep(poll_s)
    return None


def pick_files(serial):
    """Drive DocumentsUI: Downloads -> long-press first file -> tap rest -> OPEN."""
    time.sleep(2.5)

    def picker_ready():
        focus = next((l for l in sh(serial, "dumpsys", "window").splitlines()
                      if "mCurrentFocus=" in l), "")
        return True if "documentsui" in focus or " Dok" in focus else None

    if wait_for(picker_ready, 15) is None:
        return "picker never got focus"

    def open_downloads():
        if tap_text(serial, "Downloads", "text") or tap_text(serial, "Downloads", "content-desc"):
            return True
        # Not visible: open the roots drawer first.
        if tap_text(serial, "Show roots", "content-desc") or tap_text(serial, "显示根目录", "content-desc"):
            time.sleep(1.5)
            return tap_text(serial, "Downloads", "text") or tap_text(serial, "Downloads", "content-desc")
        return None

    if wait_for(open_downloads, 10, 1.5) is None:
        return "Downloads root not found"
    time.sleep(2)

    first = dump(serial)
    rows = {}
    for n in first.iter("node"):
        t = n.get("text") or ""
        if t in FILES and n.get("bounds"):
            rows[t] = n.get("bounds")
    if len(rows) < 3:
        return f"only found {sorted(rows)} in Downloads"

    # Long-press enters multi-select, then plain taps add the others.
    x, y = center(rows[FILES[0]])
    sh(serial, "input", "swipe", str(x), str(y), str(x), str(y), "900")
    time.sleep(1.5)
    for name in FILES[1:]:
        if not tap_text(serial, name):
            return f"could not tap {name} in selection mode"
        time.sleep(0.8)

    def open_btn():
        d = dump(serial)
        for n in d.iter("node"):
            label = (n.get("text") or n.get("content-desc") or "").strip()
            rid = n.get("resource-id") or ""
            # This DocumentsUI build confirms multi-select with the action-mode
            # "Select" item (action_menu_select); newer builds use OPEN/action_menu_done.
            if label.upper() in ("OPEN", "打开", "SELECT", "选择") or \
                    rid.endswith("action_menu_select") or rid.endswith("action_menu_done"):
                if n.get("bounds"):
                    tap(serial, n.get("bounds"))
                    return True
        return None

    if wait_for(open_btn, 8, 1.5) is None:
        return "OPEN button not found"
    time.sleep(1.5)
    return None


def main():
    serial = sys.argv[1]
    parent = sys.argv[2] if len(sys.argv) > 2 else "LocusHelperE2E"
    route = sys.argv[3] if len(sys.argv) > 3 else "MultiFile"
    result = {"serial": serial, "parent": parent, "route": route, "files": FILES}

    # Duplicate-content re-imports trigger Locus's native IGNORE/SKIP/OVERWRITE
    # dialog, which needs manual handling and derails the flow. Start clean;
    # reuse of same-name FOLDERS is supported by the flow and stays covered.
    sh(serial, "pm", "clear", "menion.android.locus")
    time.sleep(2)

    result["started_from_map"] = back_to_map(serial)
    # A leftover picker from an earlier run sits on top of MainActivity and
    # swallows the launch; kill it first.
    sh(serial, "am", "force-stop", "com.android.documentsui")
    time.sleep(1)
    sh(serial, "am", "start", "-n", "com.example.locushelper/.MainActivity")
    if not wait_for(lambda: tap_text(serial, "选择 GPX / KML / KMZ"), 20, 2.0):
        result["error"] = "file picker button not found"
        result["focus"] = next((l.strip() for l in sh(serial, "dumpsys", "window").splitlines()
                                if "mCurrentFocus=" in l), "")
        result["ui_texts"] = [n.get("text") for n in dump(serial).iter("node") if n.get("text")][:12]
        print(json.dumps(result, ensure_ascii=False, indent=2)); sys.exit(1)
    err = pick_files(serial)
    if err:
        result["error"] = err
        print(json.dumps(result, ensure_ascii=False, indent=2)); sys.exit(1)

    def parse_done():
        d = dump(serial)
        texts = [n.get("text") or "" for n in d.iter("node")]
        if any("FAILED" in t or "解析失败" in t for t in texts):
            return {"parse_error": [t for t in texts if "FAILED" in t or "解析失败" in t]}
        ready = next((t for t in texts if re.match(rf"3 / 3 个文件可整理", t)), None)
        return ready and {"ready": ready, "details": [t for t in texts if "地理对象" in t]}

    parsed = wait_for(parse_done, 60)
    if not isinstance(parsed, dict) or "ready" not in parsed:
        result["error"] = f"parse stage failed: {parsed}"
        print(json.dumps(result, ensure_ascii=False, indent=2)); sys.exit(1)
    result["parse"] = parsed

    # Home -> Review: tap 开始整理, then fill the parent folder and read the group
    # counts (dumps are forbidden once the accessibility flow starts).
    if not tap_text(serial, "开始整理"):
        result["error"] = "开始整理 button not found"
        print(json.dumps(result, ensure_ascii=False, indent=2)); sys.exit(1)
    time.sleep(2)

    def review_ready():
        d = dump(serial)
        edit = next((n for n in d.iter("node") if n.get("class") == "android.widget.EditText"), None)
        sel = next((n.get("text") for n in d.iter("node")
                    if re.match(r"已选 \d+ / \d+ 组", n.get("text") or "")), None)
        return (edit and sel) and (edit, sel)

    review = wait_for(review_ready, 20, 2.0)
    if not review:
        result["error"] = "review screen not ready"
        result["ui_texts"] = [n.get("text") for n in dump(serial).iter("node") if n.get("text")][:20]
        print(json.dumps(result, ensure_ascii=False, indent=2)); sys.exit(1)
    edit, sel_text = review
    set_edittext(serial, edit.get("bounds"), parent)
    sh(serial, "input", "keyevent", "4")  # close IME (fullscreen extract mode swallows taps)
    time.sleep(0.8)

    m = re.match(r"已选 (\d+) / (\d+) 组", sel_text)
    group_count = int(m.group(1))
    d = dump(serial)
    unassigned = next((int(m2.group(1)) for n in d.iter("node")
                       if (m2 := re.match(r"未分配地点 \((\d+)\)", n.get("text") or ""))), 0)
    expected_files = group_count + (1 if unassigned else 0)
    result["groups"] = group_count
    result["unassigned"] = unassigned
    result["expected_import_files"] = expected_files

    sh(serial, "logcat", "-c")
    sh(serial, "settings", "put", "global", "locus_helper_auto_confirm", "1")
    if not tap_text(serial, "确认分组并导入 Locus"):
        result["error"] = "import button not found"
        sh(serial, "settings", "put", "global", "locus_helper_auto_confirm", "0")
        print(json.dumps(result, ensure_ascii=False, indent=2)); sys.exit(1)

    deadline = time.time() + 300
    toasts, done = [], False
    while time.time() < deadline:
        logs = sh(serial, "logcat", "-d", "-s", "LocusAutomation:*")
        for line in logs.splitlines():
            if "toast:" in line and line not in toasts:
                toasts.append(line)
                print("toast:", line.split("toast:")[-1].strip())
                if f"All {expected_files} file(s) handed to Locus." in line:
                    done = True
        if done:
            break
        if any(re.search(r"(找不到|校验失败|失败|FAILED|not found|failed)", t.split("toast:")[-1], re.I)
               for t in toasts if "test hook" not in t):
            break
        time.sleep(3)
    result["done"] = done
    result["elapsed_s"] = round(300 - (deadline - time.time()), 1)
    sh(serial, "settings", "put", "global", "locus_helper_auto_confirm", "0")

    # Flow is over; a dump is safe again. Check Locus shows the route folder.
    time.sleep(4)
    sh(serial, "am", "start", "-n",
       "menion.android.locus/com.asamm.locus.basic.features.mainActivity.MainActivityMap")
    time.sleep(3)
    try:
        texts = [n.get("text") for n in dump(serial).iter("node") if n.get("text")]
        result["post_ui_sample"] = texts[:20]
    except ET.ParseError:
        pass

    result["toasts"] = toasts
    with open("/tmp/locus-e2e-result.json", "w") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    sys.exit(0 if done else 1)


if __name__ == "__main__":
    main()
