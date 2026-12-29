---
created_at: 2026-12-29
updated_at: 2026-12-29 (rev 6: crumb chips drop from the LEFT at depth; depth-aligned crumb matching in LIB_PREP + PICK_TARGET)
topic: target-folder-precreate-no-tracks-dir
status: pending
affected_modules: LocusAutomationService, GroupExporter, GroupExporterTest
tags: accessibility, import, picker, lib-prep, group-exporter, folder-structure, parent-folder
---

# Target Folders Must Be Pre-Created; Final Structure = <Parent>/<RouteName>/{track.gpx, points.gpx}

## 1. Context & Problem

Multi-file accessibility import failed on file 2 with toast
`在导入选择器中找不到文件夹：2025-12-18 07_31南宁红房子`. The picker was correct:
the target folder never existed. `stepLibPrep` only created the FIRST file's
`targetPath` at task start; later files' target paths went straight to the picker,
which can only navigate, not create.

Same day the user changed the OUTPUT STRUCTURE three times (see §2). Final version
(round 4): ALL routes share ONE parent folder; each route gets ONE subfolder that
holds the track GPX and the points GPX side by side:

```
南宁红房子/                            ← parent (fixed name for now, UI input later)
├── 2025-12-18 0731南宁红房子/
│   ├── 2025-12-18 0731南宁红房子.gpx       ← merged track (multi-trkseg, ONE object)
│   └── 2025-12-18 0731南宁红房子 (2).gpx   ← points; name collision → " (n)" suffix
├── 2026-11-14天雹水库～龙门顶～绿房子～红房子/…
└── 南宁市天雹鱼塘→香炉岭红房子往返/…
```

## 2. Pitfalls & Failed Attempts (Gotchas - DO NOT REPEAT)

### Structure reversals (2026-12-29, three rounds in one day)

- **Attempt (round 1-2)**: per-route top-level `路线名/` (tracks) + `路线名/路线名/` (points).
  - **Failure Reason**: user saw root/a/a, root/b/b, root/c/c in Locus — top-level
    folders scatter. Rejected.
- **Attempt (round 3)**: tracks flat at `[parent]`, points at `[parent, routeName]`.
  - **Failure Reason**: user rejected — points must sit INSIDE the per-route folder
    next to the track, not in a separate same-named subfolder. Rejected within hours.
- **Gotcha (points = FILE, not subfolder)**: user confirmed explicitly: "所有的点是
  文件". Track and points GPX share the SAME `targetFolderPath`; only the file name
  differs (` (n)` suffix from `uniqueFileName`).
- **Gotcha (test selection)**: with track and points sharing one target path,
  `entries.first { it.targetFolderPath == listOf(parent, route) }` now matches the
  TRACK file (written first). Select the points entry by file name instead:
  `entries.first { it.file.name == "轨迹02 (2).gpx" }`.

### Automation pitfalls (still valid, do not regress)

- **Attempt**: rely on `PICK_TARGET` `Missing -> fail("在导入选择器中找不到文件夹")`.
  - **Failure Reason**: the picker cannot create folders; failing here for a
    never-created folder looks like a navigation bug but is a creation gap.
- **Gotcha (picker, rev 4)**: with long folder names (22-char CJK ≈ 780px per chip),
  the picker's crumb strip NEVER shows both chips of a same-name two-level path.
  Fix: `pendingLeafName` — after clicking the leaf row, "row gone from the list"
  means arrival; do not consult crumbs for the leaf step.
- **Attempt (rev 6, FAILED)**: match crumbs with prefix OR suffix
  (`targetPath.takeLast(crumbs.size) == crumbs`).
  - **Failure Reason**: chips drop from the LEFT, and WHICH chips survive depends
    on the pixel width of every ancestor name. Verified per level on emulator:
    root=none; L1 `南宁红房子`=[南宁红房子]; L2 (long name)=[南宁红房子, 2025-12-18…]; L2
    (very long `2026-11-14天雹水库～…`)=[2026-11-14…] ONLY; L3 leaf=[2025-12-18…, 路点].
    A single mid-path chip matches neither take() nor takeLast() → "wrong folder"
    → up → re-enter → infinite up/row loop in LIB_PREP, then the same loop again
    in PICK_TARGET `driveBrowserToward` (fixed LIB_PREP, forgot the picker).
- **Gotcha (rev 6)**: depth was also derived wrongly: `targetPath[crumbs.size]`
  breaks when chips drop. With dropped chips the leaf looked "missing" again →
  duplicate-create inside the leaf.
- **Attempt**: single no-op `ACTION_SCROLL_BACKWARD` at list top costs ~4s per
  search round (scroll + 450ms rate limit + render lag) even when the list is
  already at the top after a CLEAR_TASK relaunch.
  - **Failure Reason**: user-visible waste; fixed with the `libAtTop` flag —
    see `20261229-library-list-scroll-fab-navigation.md`.
- **Attempt**: after draining the queue, `targetPath` stayed at the LAST created path,
  so file 1 (tracks) landed in the points folder; files mixed (log 10:57).
  - **Failure Reason**: LIB_PREP mutates `targetPath` while walking/creating.
    Fix: `beginFirstImport()` restores `targetPath = targetFolders[gpxIndex]`.
- **Attempt**: queue pop placed ONLY in the `targetName == null` branch of `stepLibPrep`.
  - **Failure Reason**: a single-level first target short-circuits at the
    `row != null && isLeaf` branch, queue never popped (log 10:47). Fix: BOTH
    completion points drain the queue via `advanceTargetFolder()`.
- **Attempt**: old build declared `Missing` after ~4 ticks when the picker list had
  no scrollable node.
  - **Failure Reason**: picker (obfuscated `w5.q`) can take seconds to expose rows.
    Fixed with 25-tick wait + one import-intent retry.
- **Gotcha**: crumb chips live in the same row as the up button. Long CJK names make
  chips wider than the 75% row-width cut, so chips were misread as folder rows.
  Chips are classified by sharing the up button's row band, not by width.
- **Attempt**: merged multi-track file kept one trk PER original line (`路线名-1/-2`).
  - **Failure Reason**: Locus shows one item per trk. Requirement: ONE track object
    named after the route; original lines survive as trkseg (never fuse points).

## 3. Decision & Verified Solution

- **Chosen Approach**: keep the generic `createQueue` pre-create flow (it handles any
  path depth) and change ONLY the target paths in `GroupExporter`. Track and points
  files of a group both target `[parent, routeName]`. All JUnit tests pass; APK
  installed; emulator e2e still to run manually (script removed in `bbfe64f`).
- **rev 6 (crumb depth alignment, verified for LIB_PREP, PENDING for picker)**:
  the visible chips are a tail of the true path aligned at an UNKNOWN depth.
  Match `targetPath.subList(d - crumbs.size, d) == crumbs` for every depth
  `d` in `crumbs.size..targetPath.size`, DEEPEST first. The aligned `crumbDepth`
  then drives `targetName = targetPath[crumbDepth]`, `isLeaf`, and the
  `startCreate` parent path (raw `crumbs` would truncate the parent chain).
  Applied in BOTH `stepLibPrep` and `driveBrowserToward` (picker: aligned depth
  == goal.size → Arrived). Verified on emulator 16:26-16:27: creation phase
  completed with no loop, 4/4 files sent, 3/4 confirmed before the picker fix;
  picker fix installed but not yet re-run.
- **Key Changes**:
  - `GroupExporter.kt`: `export(classification, outputDir, parentFolder = DEFAULT_PARENT_FOLDER)`;
    `DEFAULT_PARENT_FOLDER = "南宁红房子"` (placeholder until the UI parent-folder
    input lands, §5 自定义父文件夹名称). Track write target `listOf(parent, routeName)`;
    points write target `listOf(parent, routeName)` (same path; pure-point groups too).
  - `GroupExporterTest.kt`: all `targetFolderPath` assertions updated; new test
    `custom parent folder name overrides the default`.
  - `LocusAutomationService.kt`: NO changes — `targetFolderPath` is generic;
    `[parent, routeName]` dedupes in `createQueue` and reuses existing folders.
  - `AGENTS.md` §5: example + requirements updated to round 4.
- **Minimal Code Reference**:
  ```kotlin
  // GroupExporter.export
  val parent = sanitizeFolderName(parentFolder)
  ...
  write(listOf(parent, routeName), routeName, listOf(merged))   // track
  write(listOf(parent, routeName), routeName, group.points)     // points → " (n)" suffix
  ```

## 4. Hard Constraints for Future AI

- NEVER send a file to the Locus import picker before its full target folder path
  exists; the picker only navigates.
- NEVER reintroduce a `轨迹文件` subfolder or a points SUBFOLDER — points are a FILE
  side by side with the track inside `<父文件夹>/<路线名>/` (user-confirmed round 4).
- NEVER hardcode structure changes in `LocusAutomationService`; express them purely
  as `targetFolderPath` values from `GroupExporter` (the service is path-generic).
- ALWAYS keep `targetFolders` entries newline-joined (`/` inside one entry, `\n`
  between files); folder names must be single clean lines (no `\n`).
- ALWAYS ask the user before changing the folder layout again — it changed three
  times in one day; do not guess between file/subfolder variants.
- NEVER navigate by crumb prefix (`take`) or suffix (`takeLast`) alone — chips
  drop from the LEFT at unpredictable depths. ALWAYS depth-align (see §3 rev 6)
  and apply it in BOTH `stepLibPrep` AND `driveBrowserToward`; fixing one and
  not the other just moves the loop (observed 16:18 → 16:27).
- NEVER derive depth as `targetPath[crumbs.size]` when chips may be dropped;
  use the aligned `crumbDepth`.
- NOT yet verified: emulator multi-file e2e of the round-4 structure. Install fresh
  APK, re-enable the accessibility service (`adb install -r` resets it:
  `settings put secure enabled_accessibility_services com.example.locushelper/
  com.example.locushelper.LocusAutomationService` + `accessibility_enabled 1`),
  then import the 3 KMZ files and check the tree in §1. Old folders from previous
  runs must be cleaned in Locus first (same-name folders get reused).
- Best e2e progress so far (2026-12-29 16:27 run): all folders created, 4/4 files
  sent, 3/4 confirmed natively; only the file-4 picker navigation was unverified
  (loop fixed after that run; re-run needed).
