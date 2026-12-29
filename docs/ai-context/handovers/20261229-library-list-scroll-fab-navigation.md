---
created_at: 2026-12-29
updated_at: 2026-12-29
topic: library-list-scroll-fab-navigation
status: resolved
affected_modules: LocusAutomationService
tags: accessibility, my-library, scroll, folder-rows, fab, list-search, duplicate-create
---

# My Library List Search: New Folder Lands at Top, FAB Detector Hits Row ⋮

## 1. Context & Problem

Two independent deadlocks in the folder-creation loop of
`LocusAutomationService`:

1. After creating a folder, Locus puts the NEW folder at the TOP of the list but
   KEEPS the list at its old scroll offset. The row sits above the viewport, so
   `folderRows` cannot see it; the flow declared the folder missing and tried to
   create a duplicate.
2. When creation was attempted, `clickBottomRightFab` clicked a list row's ⋮
   button instead of the add FAB, so the 添加 dialog never opened and the flow
   re-clicked the ⋮ forever (~1 click/s, no state change).

## 2. Pitfalls & Failed Attempts (Gotchas - DO NOT REPEAT)

- **Attempt**: `tryScrollForMissing` paged DOWN only (phase 0 =
  `ACTION_SCROLL_FORWARD`), and when the forward action failed at the list end
  it did `return false` — aborting the whole search.
  - **Failure Reason**: the target row was ABOVE the viewport; an aborted search
    fell straight through to duplicate creation. Observed: submit succeeded,
    toast `无法创建文件夹：南宁红房子` (our own fail() message) 15s later.
- **Attempt**: fix by paging up first with `ACTION_SCROLL_BACKWARD` (3 phases:
  up-to-top, down, up fallback).
  - **Failure Reason (partial)**: `ACTION_SCROLL_BACKWARD` is a NO-OP at the top
    of this list — it returns true but rows do not change (verified: identical
    rowsSig before/after). Mid-list it works. So "action failed" and "no row
    movement" must both advance the phase, never abort.
  - **Failure Reason (cost)**: one no-op backward costs ~4s (scroll + 450ms rate
    limit + render lag) on EVERY search, even right after a CLEAR_TASK relaunch
    when the library already opens at the top. User complained: "不用上滑，已经
    是顶部了".
- **Attempt**: pick the FAB as the bottom-strip clickable with max
  `boundsInScreen().bottom`.
  - **Failure Reason**: a list row's ⋮ button (plain clickable View, ~126px wide,
    inside the bottom 20% strip) sits LOWER than the real FAB (row ⋮ bottom
    y=2400 vs FAB y=2232 in the service tree) and wins `maxByOrNull { bottom }`.
    Both nodes are anonymous (`resource-id` empty), same class, nearly same x.
- **Gotcha**: after a stuck session the target folder `南宁红房子` vanished from
  the Library entirely (deleted during manual untangling? Locus row deletion can
  cascade to the parent). Always re-check library contents after manual
  cleanup; the flow will recreate missing folders.

## 3. Decision & Verified Solution

- **Chosen Approach**: 3-phase list search with top-confirmation, plus an
  ancestor-based FAB cut. Verified on emulator 16:26-16:27 run: creation phase
  completed with zero scroll waste and zero duplicate creates.
- **Key Changes** (`LocusAutomationService.kt`):
  - `tryScrollForMissing`: phase 0 pages UP to the top, phase 1 DOWN, phase 2 UP
    fallback; `MAX_LIST_SCROLLS` 8 → 12 (root has many rows). A failed scroll
    action or unchanged `rowsSig` advances the phase instead of aborting.
  - `libAtTop` flag: set true when a BACKWARD action no-ops (rows unchanged) or
    at task start (CLEAR_TASK relaunch opens the library at top); set false when
    any scroll moves rows; when true, phase 0 is skipped entirely (user-requested
    "top confirmation" instead of blind up-scroll).
  - `UiSnapshot.hasClickableWideAncestor(node)`: walks the in-memory `parentOf`
    chain (no extra Binder calls); true if an ancestor is clickable and ≥75%
    frame width. `clickBottomRightFab` now rejects such nodes — the row ⋮ has a
    full-width clickable row ancestor, the FAB does not.
- **Minimal Code Reference**:
  ```kotlin
  // tryScrollForMissing
  if (libAtTop && libScrollPhase == 0) libScrollPhase = 1   // skip page-up
  val moved = libScrolls > 0 && rowsSig != libRowsSig
  if (moved) libAtTop = false
  if (libScrolls > 0 && !moved) {
      if (libScrollPhase != 1) libAtTop = true              // backward no-op = at top
      libScrollPhase++; return libScrollPhase <= 2          // exhaust, never abort
  }

  // clickBottomRightFab filter
  it.isClickable && it.isVisibleToUser && b.centerY() >= strip &&
      b.centerX() > frame.right - frame.width() * 0.3f &&
      b.width() < frame.width() * 0.4f && !ui.hasClickableWideAncestor(it)
  ```

## 4. Hard Constraints for Future AI

- NEVER treat a failed or no-move scroll action as "target absent" — advance the
  search phase; the row can sit above the viewport after any folder creation.
- ALWAYS keep the `libAtTop` short-circuit; do not page up when a backward
  scroll already proved the list is at the top.
- NEVER pick bottom-right clickables by geometry alone — ALWAYS exclude nodes
  with a clickable full-width (≥75% frame) ancestor (list-row ⋮ buttons).
- ALWAYS assume the list keeps its scroll offset across form open/close; a newly
  created folder appears at the TOP of the root list, not at the bottom.
- REMEMBER: `adb install -r` disables the accessibility service; re-enable with
  `settings put secure enabled_accessibility_services
  com.example.locushelper/com.example.locushelper.LocusAutomationService` and
  `accessibility_enabled 1`. `uiautomator dump` during a run rebinds the service
  and resets the state machine — only dump for diagnosis of an already-stuck flow.
