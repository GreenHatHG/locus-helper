---
created_at: 2026-12-26
updated_at: 2026-12-28
topic: android-a11y-emulator-testing
status: resolved
affected_modules: [AccessibilityService, test tooling, emulator, build]
tags: [android, accessibility, emulator, adb, uiautomator, testing]
---

# Testing an AccessibilityService on the emulator

## 1. Context & Problem

Debugging `LocusAutomationService` needed a way to drive and observe another app's UI from an AccessibilityService on `emulator-5554` (Android 13, API 33). Several tool behaviors gave false results and cost real debugging time. Each item below was hit and confirmed in one session.

## 2. Pitfalls & Failed Attempts (Gotchas - DO NOT REPEAT)

- **Attempt**: Run `adb shell am force-stop <pkg>` to reset app state between runs.
  - **Failure Reason**: On Android 13 this clears `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` to `null` and sets `accessibility_enabled` to `0`. The service silently stops receiving events. Symptom: zero logcat lines from the service while `ps` shows the process alive. This produced one completely wasted "baseline" run.
- **Attempt**: Trust the installed app after `adb install -r`.
  - **Failure Reason**: Reinstall also unbinds the service. Re-enable it after **every** install or you are testing a dead service.
- **Attempt**: Write the pending-task flag straight into the app's prefs with `adb push` + `adb shell run-as <pkg> cp ...`.
  - **Failure Reason**: `SharedPreferences` are cached in memory in the live process. The file write is invisible to it. The service never saw `pending=true`. Use the real UI path, or kill the process so it re-reads the file.
- **Attempt**: Launch a non-exported activity with `adb shell am start -n <pkg>/.SomeActivity`.
  - **Failure Reason**: `java.lang.SecurityException: Permission Denial: package=com.android.shell does not belong to uid=10129`. Wrapping it in `run-as <pkg> am start ...` fails the same way, because `am` still reports the shell uid.
- **Attempt**: Use `uiautomator dump` as a stand-in for what the AccessibilityService sees.
  - **Failure Reason**: They differ. `uiautomator` clips node bounds to the app window bottom (`y=2146` on a 1080x2400 screen) and reports `[0,0][0,0]` for some Compose `TextView`s, such as the picker's `选择` and `返回`. The service's own `getBoundsInScreen()` returned the true `Rect(0, 2127 - 147, 2274)`. Tapping a `uiautomator` center for a clipped node misses.
- **Attempt**: Gate debugging conclusions on `dumpsys window displays` `mCurrentFocus`.
  - **Failure Reason**: It can lag or report a stale window right after a tap. Combined with a stray Settings window it made a passing flow look broken.
- **Attempt**: `timeout 600 ./gradlew ...` on this host.
  - **Failure Reason**: `timeout` is not installed on macOS. Use the tool's own timeout parameter.
- **Attempt**: `adb install -q <apk>` to check for install failures.
  - **Failure Reason**: `-q` hides the error output. Use plain `adb install -r`.
- **Attempt**: Dismiss the soft IME with `input keyevent 111` (ESC) before tapping a button it covers.
  - **Failure Reason**: ESC does not close the IME. The tap still lands on the IME and the flow never starts. Use `input keyevent 4` (BACK) — with the IME open, BACK closes only the IME.
- **Attempt**: Conclude "the IME is gone" from its absence in `dumpsys window windows`.
  - **Failure Reason**: A dismissed IME's window record LINGERS in the list. Check `mHasSurface=false` / `isReadyForDisplay()=false` on that window instead. Inverse: an IME with a live surface in fullscreen extract mode (small screens) silently swallows every `input tap` aimed at the app.
- **Attempt**: Run `uiautomator dump` for diagnostics while the automation flow is live.
  - **Failure Reason**: uiautomator disables and re-enables accessibility services around the dump. Observed: `AccessibilityNodeInfoDumper: Fetch time: 42486ms` (degraded tree) followed by `service connected` — the service rebound and its state machine reset to `START`, killing a mid-flight run. Only dump before or after a run.
- **Attempt**: `avdmanager create avd` in this sandbox.
  - **Failure Reason**: `Error: AVD not created. null` — the sandbox blocks writes to `~/.android/avd`, the mise SDK dir (no `skins/`, read-only), and skin lookup fails. Also `avdmanager list device` has no `pixel_6`/`nexus_s` ids in this cmdline-tools build.
- **Attempt**: Test only at the previously verified resolutions.
  - **Failure Reason**: Resolution bugs hid. At 480x800/240dpi the FAB top-edge ratio check missed by 20px and the flow stalled (fixed in the service, see 20261225-locus-accessibility-import.md). Test at least one short screen and one very tall screen.
- **Attempt**: Parse the result of `uiautomator dump` immediately after a UI action.
  - **Failure Reason**: The dump transiently returns an empty file (`ParseError: no element found: line 1, column 0`), hit twice in one session. Sleep ~2-3 s and re-dump; the retry succeeds.

## 3. Decision & Verified Solution

- **Chosen Approach**: Treat the service's own logcat output as the source of truth for the accessibility tree, and use `uiautomator dump` only to plan manual taps. Re-enable the service after every install or force-stop.

- **Key Changes**: none in product code; this is a workflow note.

- **Minimal Code / Command Reference**:

  Check that the service is actually bound and allowed to gesture:
  ```bash
  adb -s emulator-5554 shell dumpsys accessibility | grep -A1 "Bound services"
  # capabilities=1  -> canRetrieveWindowContent only, dispatchGesture() is dropped
  # capabilities=33 -> gestures allowed (1 + 32)
  ```

  Re-enable the service after install, reinstall, or force-stop:
  ```bash
  adb -s emulator-5554 shell settings put secure enabled_accessibility_services \
    com.example.locushelper/com.example.locushelper.LocusAutomationService
  adb -s emulator-5554 shell settings put secure accessibility_enabled 1
  ```

  Observe the service's own view of the tree (add temporary logging in the service):
  ```kotlin
  Log.i(TAG, "screen: $activeActivity")
  Log.d(TAG, "gesture tap at ${x.toInt()},${y.toInt()} (frame $frame)")
  ```
  ```bash
  adb -s emulator-5554 logcat -c
  adb -s emulator-5554 logcat -d -s LocusAutomation:*
  ```

  Dump the tree for manual tap planning. `uiautomator` bounds match `input tap` bounds on this emulator:
  ```bash
  adb -s emulator-5554 shell uiautomator dump /sdcard/_t.xml
  adb -s emulator-5554 shell cat /sdcard/_t.xml      # parse with python xml.etree
  adb -s emulator-5554 shell input tap <centerX> <centerY>
  ```

  Prove resolution independence without a second device:
  ```bash
  adb -s emulator-5554 shell wm size 720x1280
  adb -s emulator-5554 shell wm density 300
  # run the flow, then restore:
  adb -s emulator-5554 shell wm size reset
  adb -s emulator-5554 shell wm density reset
  ```
  Node bounds rescale, so a correct structural click layer needs no code change. Verified: the same flow produced taps at `(73,2200)` and `(382,339)` at 1080x2400, and `(52,1137)` and `(275,219)` at 720x1280, and completed both times.

  Create AVDs in this sandbox (UPDATED 2026-12-28: `~/.android` is writable now and avdmanager works; prefer:
  ```bash
  "$ANDROID_HOME/cmdline-tools/17.0/bin/avdmanager" create avd -n <name> \
    -k "system-images;android-33;default;arm64-v8a" -d pixel_5 --force
  ```
  avdmanager honors `ANDROID_USER_HOME`; if set, move the `.avd` dir to `~/.android/avd` and fix `path=` in the `.ini`. Keep `hw.cpu.arch=arm64` — a hand-written config without it dies with "CPU Architecture 'arm' is not supported by the QEMU2 emulator".

  Old recipe (read-only era; kept for reference):
  ```bash
  export ANDROID_AVD_HOME=/tmp/locus-avd-home/avd   # ~/.android/avd is read-only here
  SYSIMG=~/.local/share/mise/installs/android-sdk/17.0/system-images/android-33/default/arm64-v8a
  mkdir -p $ANDROID_AVD_HOME/<name>.avd && cp $SYSIMG/userdata.img $ANDROID_AVD_HOME/<name>.avd/
  # <name>.avd/config.ini needs at least: image.sysdir.1 = system-images/android-33/default/arm64-v8a/
  #   hw.lcd.width/height/density, hw.gpu.enabled=yes, hw.gpu.mode=swiftshader_indirect, hw.sdCard=no
  # plus <name>.ini next to it with path= and target=android-33
  emulator -avd <name> -wipe-data -no-snapshot   # fresh state
  emulator -avd <name> -no-snapshot              # visible window (user wants to watch; no -no-window)
  ```
  Verified resolutions this way: 1440x3200/560dpi and 480x800/240dpi, both boot in ~1-2 min and pass the full flow.

  Tell the IME apart from a real overlay:
  ```bash
  adb shell dumpsys window <IME-window-hash> | grep -E 'mHasSurface|mViewVisibility'
  # mHasSurface=false -> dismissed, record is stale; taps reach the app
  # mHasSurface=true  -> live IME; on small screens it swallows input taps (fullscreen extract)
  ```

  Build and install:
  ```bash
  ./gradlew :app:assembleDebug --offline -q
  adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
  ```

## 4. Hard Constraints for Future AI

- NEVER run `am force-stop` on the app that owns the AccessibilityService. If you do, re-enable the service before drawing any conclusion.
- ALWAYS re-enable the accessibility service after every `adb install -r`.
- NEVER conclude "the service receives no events" before checking `Bound services` in `dumpsys accessibility`.
- NEVER trust `uiautomator dump` bounds for Compose nodes. Compare against the service's own logged `getBoundsInScreen()`.
- NEVER feed state into a running app by editing its `shared_prefs` XML from adb.
- ALWAYS clear logcat (`logcat -c`) right before a run, otherwise old lines read as fresh results.
- If `adb` reports `could not install *smartsocket* listener: Address already in use` or `ADB server didn't ACK`, wait a few seconds and retry. It is transient on this host (hit twice in one session; `adb kill-server`, sleep, retry).
- NEVER run `uiautomator dump` while the LocusAutomationService flow is live — it rebinds and resets the service. Dump before or after a run only.
- NEVER assume ESC closes the soft keyboard; use BACK (`input keyevent 4`).
- NEVER judge IME visibility from the window list alone; check `mHasSurface`.
- (UPDATED 2026-12-28) `~/.android/avd` and the SDK dir are writable now — default locations work. Re-verify writability if a new "Operation not permitted" appears; the sandbox profile can change between sessions.
- `qmdr` fails in this sandbox (`SQLiteError: unable to open database file`); use `ls docs/ai-context/handovers/` for doc lookup instead.
