---
created_at: 2026-12-28
updated_at: 2026-12-28
topic: kml-kmz-classifier-exporter-e2e
status: resolved
affected_modules: [data/parser, data/export, data/classifier, LocusAutomationService, scripts]
tags: [kml, kmz, gpx, exporter, classifier, e2e, accessibility, namespace]
---

# KML/KMZ Parsing, Group Classifier, Group Exporter, Multi-File E2E

## 1. Context & Problem
Complete the P0 data path: parse KML/KMZ into the IR, classify lines + waypoints into
per-route groups, export one GPX per group, and run a fully automated multi-file
(.gpx/.kml/.kmz) emulator regression through SAF selection and the accessibility flow.

## 2. Pitfalls & Failed Attempts (Gotchas - DO NOT REPEAT)
- **Attempt**: XmlSerializer with `startTag(NS, name)` for GPX output.
  - **Failure Reason**: It emits prefixed elements (`n0:wpt`). Locus 4.37.1.1 rejects
    the whole file as "Can't find any importable points or tracks". `setPrefix("", NS)`
    did NOT fix it — children and attributes still got `n0:` prefixes.
- **Attempt**: uiautomator dump while the accessibility flow runs (even when stuck).
  - **Failure Reason**: Service rebind resets the state machine (confirmed live:
    `service connected` right after a dump). Diagnose via `logcat -s LocusAutomation:*`
    and `dumpsys` only.
- **Attempt**: e2e with leftover Locus data from earlier runs.
  - **Failure Reason**: Duplicate-content re-import raises Locus's native
    IGNORE/SKIP/OVERWRITE dialog; the service cannot handle it and stalls. Same-name
    FOLDER reuse is fine; duplicate POINT content is not.
- **Attempt**: Classifier adopting waypoints by empty `folderPath`.
  - **Failure Reason**: GPX has no Folder concept, so all GPX wpts share `folderPath=[]`
    and would wrongly join the file's line group. Folder membership is KML-only.
- **Gotcha**: This DocumentsUI build confirms SAF multi-select with the action-mode
  item "Select" (`action_menu_select`), not an "OPEN" button.
- **Gotcha**: KML `gx:coord` is space-separated (`lon lat [alt]`); `<coordinates>` is
  comma-separated tuples (`lon,lat[,alt]`), whitespace-separated when plural.
- **Gotcha**: Background processes started from one bash tool call may be killed when
  the call ends; long e2e runs must stay in the foreground of one call.
- **Attempt**: Strict `XmlPullParser.nextText()` for text elements (`<description>`,
  `<name>`, `<coordinates>`).
  - **Failure Reason**: 2bulu KMZ exports put RAW HTML child tags (not CDATA) inside
    `<description>`: `<description><div>通过两步路生成</div>…</description>`. Strict
    `nextText()` throws `END_TAG expected (position:START_TAG <div>)` and the whole
    file fails (real case: `2025-12-18 0731南宁红房子.kmz`, doc.kml line 944).

## 3. Decision & Verified Solution
- **Chosen Approach**:
  - `KmlParser`: Point → Waypoint, LineString → Route (Classifier may reclassify),
    gx:Track → Track (when/coord pairing), MultiGeometry split per geometry with a
    warning; Folder nesting stored in the new `GeoObject.folderPath` (outermost first).
  - `KmzParser`: parse every inner `.kml` entry through KmlParser; count non-KML
    resources into warnings. Preparer reads input as bytes, dispatches by extension.
  - `Classifier` priority: Folder hierarchy → GPX structure (each trk/rte its own
    group) → name matching within one file. Point-only folders roll up to the nearest
    ancestor folder with a line. Distance is NOT used. Rest → unassignedPoints.
  - `GroupExporter`: one GPX per group + one for unassigned points; names sanitized,
    duplicates numbered `name (n).gpx`; every output re-parsed and object counts checked.
  - `GpxExporter` fix: write namespace-less tags plus a literal `xmlns` attribute →
    default-namespace form `<gpx xmlns="...">`, which Locus accepts.
  - `KmlParser.nextTextOrNull()` is a tolerant `nextText()` replacement: loop to the
    element's own `END_TAG` (depth check), collect TEXT/CDATA (child text inside
    stray tags is KEPT, so 2bulu metadata like `上传者:...` survives), record one
    warning listing the embedded tags, never throw on child tags.
  - Verified against the real KMZ: 21 objects (19 Waypoint + 2 Track), 74 warnings,
    no exception. JUnit test `description with raw HTML child tags does not fail and
    keeps child text` covers both raw-HTML and CDATA cases.
- **Minimal Code / Command Reference** (tolerant text reader):
  ```kotlin
  private fun XmlPullParser.nextTextOrNull(): String? {
      val startDepth = depth
      val sb = StringBuilder()
      val embedded = LinkedHashSet<String>()
      while (true) {
          when (next()) {
              XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.append(text)
              XmlPullParser.START_TAG -> embedded += name
              XmlPullParser.END_TAG -> if (depth == startDepth) break
          }
      }
      if (embedded.isNotEmpty()) warnings += "ignored embedded <${embedded.joinToString("> <")}> markup"
      return sb.toString().trim().takeIf { it.isNotEmpty() }
  }
  ```
- **Key Changes**: `data/parser/KmlParser.kt`, `data/parser/KmzParser.kt`,
  `data/classifier/Classifier.kt`, `data/export/GroupExporter.kt`,
  `data/export/GpxExporter.kt`, `data/model/GeoModels.kt` (folderPath),
  `data/GpxImportPreparer.kt` (byte dispatch, FileStatus.Empty, clearStaleImports),
  `scripts/emulator_multi_file_test.py` (new).
- **Minimal Code / Command Reference**:
  ```kotlin
  // GpxExporter — the only form Locus accepts:
  serializer.startTag(null, "gpx")
  serializer.attribute(null, "xmlns", "http://www.topografix.com/GPX/1/1")
  ```
- **E2E regression**: `python3 scripts/emulator_multi_file_test.py emulator-5554
  LocusHelperE2E MultiFile`. Clears Locus data (`pm clear`), drives SAF multi-select
  (long-press + `action_menu_select`), asserts `3 / 3 file(s) ready`, then runs the
  accessibility flow with the `Settings.Global locus_helper_auto_confirm=1` test hook
  (service taps the final import button; production default keeps manual confirmation).
  Two consecutive full passes: 55s and 74s.

## 4. Hard Constraints for Future AI
- NEVER emit namespace-prefixed GPX elements for Locus import.
- NEVER run `uiautomator dump` while the accessibility flow is active.
- ALWAYS start the automated e2e with `pm clear menion.android.locus` (duplicate-content
  conflict dialogs need manual handling and break the flow).
- ALWAYS distinguish `.gpx` (no folder semantics) from KML sources in the Classifier.
- Keep `locus_helper_auto_confirm` default OFF in production (manual import confirm).
- NEVER use strict `nextText()` in KmlParser; ALWAYS use the tolerant
  `nextTextOrNull()` (2bulu and other producers emit raw HTML inside text elements).
- ALWAYS add a JUnit test with a real-world malformed sample before changing parsers.
