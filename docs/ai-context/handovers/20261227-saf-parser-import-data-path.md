---
created_at: 2026-12-27
updated_at: 2026-12-27
topic: saf-parser-import-data-path
status: pending
affected_modules: MainActivity, GpxImportPreparer, GpxExporter, LocusAutomationService, ImportTrampolineActivity
tags: saf, gpx, exporter, accessibility, multi-file, prefs
---

# SAF → Parser → Exporter → Accessibility Import Data Path

## 1. Context & Problem
The accessibility import flow used a hard-coded TEST_GPX string as data source. The task: wire SAF-selected files through GpxParser, export each parsed file as a real GPX, and feed them to the accessibility import flow. A file that fails to parse must be reported alone and must not affect other files.

## 2. Pitfalls & Failed Attempts (Gotchas - DO NOT REPEAT)
- **Attempt**: Store the GPX path list in SharedPreferences with `putStringArrayList` / read with `getStringArrayList`.
  - **Failure Reason**: Both methods do not compile against the compileSdk 37.1 android.jar in this project (`Unresolved reference 'putStringArrayList' on receiver of type 'SharedPreferences.Editor'`). Use `putString` with `joinToString("\n")` and `split('\n')` instead. File paths never contain newlines, so this is safe.
- **Attempt**: Use `android.util.Xml.newSerializer()` in GpxExporter.
  - **Failure Reason**: `android.util.Xml` is unavailable on the plain JVM, so the exporter would be untestable in unit tests. Use `XmlPullParserFactory.newInstance().newSerializer()`; it works on JVM with the existing `kxml2` test dependency.
- **Gotcha**: `ContentResolver.query()` for the display name can throw (revoked SAF grant, dead provider). If it sits outside the per-file try/catch, one bad Uri crashes the whole batch via the Compose coroutine. DisplayName lookup must share the per-file catch.
- **Gotcha**: The 120s global `TIMEOUT_MS` in LocusAutomationService covers one file, not a multi-file batch. User-paced native import confirmation would eat the budget of later files. Fix: reset `startedAt` when entering `WAIT_IMPORT`.

## 3. Decision & Verified Solution
- **Chosen Approach**: Parse each SAF Uri into the IR, re-export it as a real GPX in cacheDir, and pass only successful files to the accessibility flow as a path list. Sequential import: folders are created once, then each file goes through the existing PICK_TARGET/VERIFY_TARGET cycle; a new WAIT_IMPORT state advances to the next file after the native import dialog disappears and stays gone for 3 seconds.
- **Key Changes**:
  - `data/export/GpxExporter.kt` (new): IR → GPX 1.1 (`wpt`/`rte`/`trk`+`trkseg`), keeps ele/time/name/desc, XML escaping via serializer.
  - `data/GpxImportPreparer.kt` (new): Uri → GpxParser → GpxExporter → `cacheDir/import-<nanoTime>.gpx`; returns `FileStatus.Parsed(objectCount, warnings)` or `FileStatus.Failed(message)` per file.
  - `MainActivity.kt`: parses on selection via `rememberCoroutineScope`, shows per-file status rows; sends newline-joined paths via prefs key `EXTRA_GPX_PATHS = "gpx_paths"`; TEST_GPX deleted.
  - `LocusAutomationService.kt`: reads path list; new `State.WAIT_IMPORT` waits for dialog disappearance, resets `startedAt`, calls `beginImport()` + `PICK_TARGET` for the next file; completion toast after the last file.
  - `data/export/GpxExporterTest.kt` (new): parse → export → re-parse round trip.
- **Minimal Code / Command Reference**:
  ```kotlin
  // prefs handoff (newline-joined, NOT putStringArrayList)
  .putString(LocusAutomationService.EXTRA_GPX_PATHS, gpxPaths.joinToString("\n"))
  // service side
  gpxPaths = prefs.getString(EXTRA_GPX_PATHS, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
  ```

## 4. Hard Constraints for Future AI
- NEVER use `putStringArrayList`/`getStringArrayList` on SharedPreferences in this project; the 37.1 android.jar does not resolve them.
- NEVER let one file's parse/query/export exception escape into the UI coroutine; every per-file step stays inside the per-file try/catch.
- ALWAYS reset `startedAt` when the flow starts waiting for a user-paced step (WAIT_IMPORT), or the 120s timeout aborts mid-batch.
- Verify with: `./gradlew :app:testDebugUnitTest :app:assembleDebug` (9 JUnit tests, all pass).
- Pending: emulator E2E for the multi-file flow is NOT yet run; cacheDir `import-*.gpx` files are never cleaned; a 0-object GPX still enters the import queue.
