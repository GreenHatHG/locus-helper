---
created_at: 2026-12-28
updated_at: 2026-12-28
topic: toolchain-compose-saf
status: resolved
affected_modules: [build-system, MainActivity, SAF, sandbox-environment]
tags: [gradle, agp, kotlin, compose, saf, emulator, migration]
---

# Toolchain migration to latest stable + SAF/Compose UI unit

## 1. Context & Problem

The P0 plan starts with SAF multi-file import. The app was a plain `Activity` + programmatic Views, so the SAF picker UI was written in Compose (AGENTS.md target). The originally chosen Compose versions (BOM 2024.12.01, activity-compose 1.9.3) were ~2 years old; latest stable needed a full toolchain migration (Gradle / AGP / Kotlin / compileSdk), which was done as a separate commit.

## 2. Pitfalls & Failed Attempts (Gotchas - DO NOT REPEAT)

- **Attempt**: Bump `compose-bom` to latest (2026.12.00) while staying on AGP 8.7.3 / compileSdk 35.
  - **Failure Reason**: AAR metadata check fails. BOM 2026.12.00 (ui 1.13.1 / material3 1.5.0) requires `minCompileSdk=37` and `minAGP=9.1.0`; activity-compose 1.13.x requires compileSdk 36 + AGP 8.9.1. There is NO Compose 1.12 for compileSdk 36 — the requirement jumps 35 → 37.
- **Attempt**: Keep `kotlinOptions { jvmTarget }` or `org.jetbrains.kotlin.android` after AGP 9.
  - **Failure Reason**: AGP 9 has built-in Kotlin. Applying `org.jetbrains.kotlin.android` errors out ("no longer required"); `kotlinOptions` DSL is gone. jvmTarget follows `compileOptions.targetCompatibility`.
- **Attempt**: Rebuild after deleting a replaced SDK clone (`~/.gradle/android-sdk`) with only `./gradlew clean`.
  - **Failure Reason**: R8 `generateDebugGlobalSynthetics` still referenced the old `android.jar` path via project-level `.gradle/executionHistory` cache → `NoSuchFileException` pointing at the deleted path. Fix: delete project `.gradle/` (and `app/build/`), not just `clean`.
- **Attempt**: Hand-write a `config.ini` for a new AVD with only `image.sysdir.1` + lcd settings (per the old 2026-12-26 recipe).
  - **Failure Reason**: Missing `hw.cpu.arch` → emulator FATAL "CPU Architecture 'arm' is not supported by the QEMU2 emulator" on an arm64 Mac. Fix: use `avdmanager create avd` (works now that `~/.android` is writable); it sets `hw.cpu.arch=arm64` automatically.
- **Attempt**: `adb shell setprop persist.sys.locale zh-CN` on API 33 emulator.
  - **Failure Reason**: Blocked by sepolicy from the shell. Also `settings put system system_locales zh-CN` + reboot did NOT stick on a fresh image. Locus has an in-app language setting, so system locale is not required for the Chinese-UI flow.
- **Attempt**: Multi-select in DocumentsUI, then tap IGNORE on Locus's duplicate-content dialog without checking "Apply to all".
  - **Failure Reason**: The conflict dialog re-asks per object; tapping IGNORE once duplicates the remaining objects (waypoints imported twice). Check the "Apply to all" checkbox first (checkbox sits left of the text label, not on the label itself).
- **Attempt**: Delete a test folder in My Library by long-pressing the visible row.
  - **Failure Reason**: Parent folders render expanded; the selected row can be the parent, and deletion removes the whole subtree ("Nothing here yet" at root afterwards).

## 3. Decision & Verified Solution

- **Chosen Approach**: Migrate everything to latest stable in one commit, verified against official release notes / AAR metadata (not guesses): Gradle 9.9.4, AGP 9.5.3 (9.6.0 was RC — skip), Kotlin 2.5.0 with `org.jetbrains.kotlin.plugin.compose` 2.5.0 (always lockstep with Kotlin), compileSdk 37.1 via `compileSdk = 37` + `compileSdkMinor = 1` (Compose ui 1.13.1 needs ≥ 37.1), targetSdk 37, minSdk 26 unchanged, BOM 2026.12.00, activity-compose 1.13.1. JDK 17 stays (AGP 9.5 min = default = 17).
- **Key Changes**: root `build.gradle.kts` (AGP + compose plugin, no kotlin.android), `app/build.gradle.kts` (built-in Kotlin, compileSdkMinor, deps), `gradle/wrapper/gradle-wrapper.properties`. MainActivity rewritten with Material3 Compose + `ActivityResultContracts.OpenMultipleDocuments`; file name/size read via `OpenableColumns` query. Import logic unchanged (still TEST_GPX).
- **Sandbox env (resolved)**: `~/.android` and `$ANDROID_HOME` are writable now. All workarounds deleted (debug-keystore override via gradle property, `ANDROID_AVD_HOME`, SDK symlink clone, `local.properties`). Platforms 37.0/37.1 installed into the real SDK. Test AVD: `locus-test-api33` (1080x2400/420dpi, created via avdmanager). Locus test baseline APK: `~/test/Locus4.37.1.1_纠偏_search_ported.apk` (user's choice).

## 4. Hard Constraints for Future AI

- NEVER bump Compose BOM / activity versions without checking the AAR metadata (`minCompileSdk`, `minAndroidGradlePluginVersion`) against the current toolchain first.
- NEVER re-add `org.jetbrains.kotlin.android` or `kotlinOptions` — AGP 9 built-in Kotlin replaces both.
- ALWAYS delete the project `.gradle/` directory (not just `clean`) after changing SDK locations, or R8 fails with stale `android.jar` paths.
- NEVER hand-write AVD config without `hw.cpu.arch=arm64`; prefer `avdmanager`.
- ALWAYS check "Apply to all" before IGNORE in Locus's import-conflict dialog when re-importing identical content.
- NEVER treat SAF-selected files as the import source yet: `startAutomation()` still writes the built-in TEST_GPX; selected URIs are display-only until the parser unit is wired in.
