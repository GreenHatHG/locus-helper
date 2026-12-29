---
created_at: 2026-12-29
updated_at: 2026-12-29
topic: folder-create-sort-distance
status: resolved
affected_modules: LocusAutomationService
tags: accessibility, folder-creation, sort, spinner, locus-ui, set-sort
---

# New-Folder Form: Set 排序方式 (Sort) to 距离 (Distance)

## 1. Context & Problem

When `LocusAutomationService` creates Library folders, the Locus "添加新文件夹"
form has a third field 排序方式 (a Spinner that reports as EditText, default
`创建时间`). The user wants every created folder to use 距离 (distance) sorting.
The automation must set it before tapping 添加.

## 2. Pitfalls & Failed Attempts (Gotchas - DO NOT REPEAT)

- **Gotcha (verified on emulator, Locus 4.37.1.1 zh)**: the sort control is an
  EditText whose TEXT is the current value (`创建时间`), not a label. Tapping it
  opens a popup window (`弹出窗口`) whose options are plain TextViews:
  名称 / 距离 / 创建时间 / 更新时间 / 轨迹 / 地理寻宝. Tapping 距离 closes the
  popup and the field text becomes 距离.
- **Attempt**: treat the popup with the generic dialog handling.
  - **Failure Reason**: while the popup is the active window, `rootInActiveWindow`
    contains ONLY the option rows — `ui.isForm` is false. A naive
    `if (!ui.isForm) → OPEN_FORM` fallback would navigate away mid-selection.
- **Attempt**: identify the sort field by value only.
  - **Failure Reason**: the name field could legitimately contain a value like
    "距离"; prefer `ui.labeledField(SORT_LABELS)` (label 排序方式 geometry:
    label bottom [y≈898] overlaps field top [y≈875], so the labeledField
    label-below-node match works). Value list is only the fallback.

## 3. Decision & Verified Solution

- **Chosen Approach**: new `CreatePhase.SET_SORT` between `SET_NAME` and
  `SUBMIT`. When the name matches, click the sort field; next tick the snapshot
  is the popup — click the 距离 option; the tick after that the form is back,
  field text == 距离 → SUBMIT. Compile-verified; form interaction verified by
  hand on the emulator.
- **Key Changes** (`app/src/main/java/com/example/locushelper/LocusAutomationService.kt`):
  - `CreatePhase` enum: added `SET_SORT`.
  - Labels: `SORT_LABELS = ["排序方式", "Sort by", "Sorting"]`,
    `SORT_FIELD_VALUES` (all six zh/en option values, also identifies the field),
    `SORT_DISTANCE_LABELS = ["距离", "Distance"]`.
  - Stall guard: `setSortStallSince` — when the snapshot is neither form nor
    popup for >5s (render/close transition), bail back to `OPEN_FORM`; reset in
    `startCreate` and on every successful step.
  - If the sort field cannot be found at all (Locus UI change), log a warning
    and continue with the default — never block the import flow on cosmetics.
- **Minimal Code Reference**:
  ```kotlin
  CreatePhase.SET_SORT -> when {
      ui.isForm -> {
          val sortField = ui.labeledField(SORT_LABELS) ?: ui.editFields.firstOrNull {
              f -> SORT_FIELD_VALUES.any { f.text?.toString()?.trim().equals(it, true) }
          }
          // null → warn + SUBMIT (keep flow alive); value==距离 → SUBMIT;
          // else clickField(sortField) (popup opens, stay in SET_SORT)
      }
      ui.hasVisibleLabel(SORT_DISTANCE_LABELS) ->
          clickNodeOrParent(option matching 距离)   // popup row
      else -> { /* transition: wait, >5s → OPEN_FORM */ }
  }
  ```

## 4. Hard Constraints for Future AI

- ALWAYS re-verify the sort field value == 距离 after the popup closes before
  SUBMIT (the popup click can be swallowed; SET_SORT re-runs idempotently).
- NEVER hard-fail the import task when the sort field/popup is not found —
  sorting is cosmetic; creation and import must proceed.
- NEVER use `ACTION_SET_TEXT` on the sort field — it is a Spinner; only tap +
  popup-row click changes it.
