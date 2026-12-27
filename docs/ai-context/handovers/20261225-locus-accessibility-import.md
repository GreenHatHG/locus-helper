---
created_at: 2026-12-25
updated_at: 2026-12-27
topic: locus-accessibility-import
status: resolved
affected_modules: [Locus integration, AccessibilityService, GPX import]
tags: [android, locus, accessibility, import, folder, compose, gesture, english-ui, ime]
---

# Locus folder automation with AccessibilityService

## 1. Context & Problem

Locus API `ActionFiles.importFileLocus(...)` opens the import flow but cannot create a Library folder or set the import target folder. An optional Android `AccessibilityService` drives Locus's UI to create/reuse folders and pick the target.

The first version never completed a single step. It is now fixed and verified end-to-end on Android 13 (API 33), Locus free 4.37.1.1, Chinese UI, at 1080x2400/420dpi and at 720x1280/300dpi.

## 2. Pitfalls & Failed Attempts (Gotchas - DO NOT REPEAT)

### Locus API / data access dead ends

- **Attempt**: Use the public Locus API to create a Library folder or pass a target folder ID.
  - **Failure Reason**: Locus API 0.11.1 exposes file import only. There is no folder creation method, no folder provider URI, and no import target extra.
- **Attempt**: Write Locus's private `myLibrary.db` database.
  - **Failure Reason**: Private Room data. Direct writes conflict with WAL, migrations, IDs, and the running Locus process.
- **Attempt**: Use fixed coordinate taps as the product integration.
  - **Failure Reason**: Coordinates depend on screen size, density, orientation, language, and Locus version.
- **Attempt**: Assume English-only labels.
  - **Failure Reason**: The verified device uses Chinese Locus. Match structure first, then text with Chinese and English fallbacks.

### Click layer bugs that made every tap a no-op

- **Attempt**: Call `dispatchGesture()` from the AccessibilityService.
  - **Failure Reason**: `accessibility_service_config.xml` had no `android:canPerformGestures="true"`. The framework drops the gesture. `adb shell dumpsys accessibility` showed `capabilities=1`; a working service shows `capabilities=33`. This was the single biggest cause of failure and produced **no error log**.
- **Attempt**: `clickNodeOrParent()` tries `gestureTap()` first and returns its result, then falls back to `ACTION_CLICK`.
  - **Failure Reason**: `dispatchGesture()` returns `true` when the gesture is merely *accepted for dispatch*, not when it lands. With the flag missing it still consumed the branch, so the working `ACTION_CLICK` path never ran.
- **Attempt**: Prefer `performAction(ACTION_CLICK)` over gesture taps ("it is resolution-safe").
  - **Failure Reason**: Locus 4.37 is Compose. The import dialog's target-folder `EditText` accepts `ACTION_CLICK` and returns `true`, but Compose only focuses the field; the folder picker never opens. A synthetic touch works.
- **Attempt**: Use `resources.displayMetrics.widthPixels/heightPixels` for tap math.
  - **Failure Reason**: In the service context `heightPixels` was `2146`, not the real `2400`. Combined with hardcoded `screenH - 48` / `screenH - 56` insets and 0.2/0.65/0.78/0.97 thresholds, the bottom bar and the system gesture zone were mis-detected.

### Node-matching bugs

- **Attempt**: Match a control by its visible text, taking the first DFS hit.
  - **Failure Reason**: Labels collide. `我的库` matched the My Library toolbar *title* instead of the menu item. `添加` matched the dialog *title* instead of the button. `Locus Helper` matched the narrow header chip instead of the full-width folder row, which opened a folder popup and killed the run.
- **Attempt**: Read the current activity from `event.className` on any accessibility event.
  - **Failure Reason**: `TYPE_WINDOW_CONTENT_CHANGED` reports `android.view.View`, and popup windows report `android.view.ViewGroup`. Both overwrite the real activity name, so `currentActivity().contains("MyLibrary")` never matched. Only `TYPE_WINDOW_STATE_CHANGED` from a real activity is trustworthy.
- **Attempt**: Find Locus controls by `viewIdResourceName`.
  - **Failure Reason**: Locus 4.37 My Library, the import dialog, and the folder picker are Compose. Those nodes have **no** resource id. Only the legacy map screen exposes ids such as `menion.android.locus:id/bottom_buttons_bar_menu` and `bottom_buttons_bar`.
- **Attempt**: Match the import dialog's folder field by the label text `根文件夹` / `Root folder`.
  - **Failure Reason**: Locus prefills that field with the **last used import target**. After one successful import the text is the folder name, so the literal match never fires again.
- **Attempt**: Pick the folder-name field by position: `editFields[1]`.
  - **Failure Reason**: The New Folder form has **three** EditTexts: `上级文件夹` (prefilled), `图标和名称` (empty), `排序方式` (a Spinner that also reports as EditText). Index 1 is correct by luck only.
- **Attempt**: Type the parent folder name into the form's `上级文件夹` field with `ACTION_SET_TEXT`.
  - **Failure Reason**: The field is read-only. Tapping it opens the `选择文件夹` picker. Selecting while the picker sits at root sets the value to `根文件夹`.

### State-machine and lifecycle bugs

- **Attempt**: Treat "route folder is visible" as "we are inside the parent folder".
  - **Failure Reason**: In My Library the parent renders expanded, so its children are visible at root level. The step was skipped.
- **Attempt**: Tap a folder row in My Library to enter it.
  - **Failure Reason**: In My Library a row tap toggles expand/collapse. In the `选择文件夹` picker a row tap navigates **into** the folder. Same widget, opposite behavior.
- **Attempt**: Call `stopSelf()` when the flow finishes or fails.
  - **Failure Reason**: An AccessibilityService is bound by the system. `stopSelf()` unbinds it and leaves automation dead until the user re-enables it.
- **Attempt**: Show a progress `Toast` on every step.
  - **Failure Reason**: The tick runs every 500 ms, so failures flood the screen with repeated toasts.
- **Attempt**: Gate `State.LIBRARY` on the current activity and fail immediately when it does not match.
  - **Failure Reason**: After submitting the New Folder form, Locus returns to My Library about 10 ms *after* the click. A single-tick check reads the old screen and aborts a run that would have succeeded.
- **Attempt**: Match Locus labels with exact, case-sensitive string equality (original `matchesLabel`). Verified only against Chinese UI.
  - **Failure Reason**: English UI (fresh AVD, default locale) renders Material buttons UPPERCASE (`ADD`, `SELECT`, `START`) and uses different strings: form title is `Add new folder` (not `New folder`), name field label is `Icon & name` (not `Icon and name`). The service never detected the form, sat in `CLICK_NEW_FOLDER` with zero logs, and timed out.
- **Attempt**: Detect the FAB with `b.top >= frame.bottom - height*0.2` (top-edge ratio strip).
  - **Failure Reason**: On a short screen (480x800 @ 240dpi) the FAB top sat 20px above the cutoff (top 620 vs strip 640) → `clickBottomRightFab` returned false every tick → silent stall in `LIB_CREATE`. The tall screen (1440x3200) passed by luck (top 2780 vs strip 2560).
- **Attempt**: Re-click the `新建文件夹` dialog row when the form has not appeared yet (only gated by a 1300 ms click cooldown).
  - **Failure Reason**: During the dialog→form transition the row lingers in the a11y tree; its `ACTION_CLICK` fails on the dying dialog, so the `clickNodeOrParent` gesture fallback tapped the row's old screen center, which now hits the form's name field → the IME opened → `rootInActiveWindow` became the IME window (or the tree degraded while Locus's main thread janked, `Davey! 1800ms` frames) → `isForm` stayed false → **76 s silent stall** with no logs at all.
- **Attempt**: Always open the parent picker in the New-folder form (tap read-only field → navigate picker → tap 选择).
  - **Failure Reason**: Wasteful. Locus prefills the read-only parent field with the last used parent (`根文件夹`/`Root folder` for root-level, or the parent name for nested). Tapping + picker + confirm = 3 avoidable clicks (~3 s) per folder, 6 per run.

### Earlier state-machine bug (kept for history)

- **Attempt**: Treat the first tick that sees the route folder in My Library as "both folders exist" and jump straight to `SEND_IMPORT`.
  - **Failure Reason**: Right after `FORM_SUBMIT` the My Library list can render without the just-created folder for ~1 s (same late-relayout as above). The tick sees the pre-render list, decides the route folder is missing, and creates a **duplicate folder**. Verified on emulator-5554: run `a_1080_base` created a second copy of the route folder inside the parent (toast `Locus is not on 我的库: w5.q`, a second `w5.q` create round at 10:48:56 before the first `MyLibraryActivity` render).

### Scroll-and-search bugs (2026-12-27, late)

- **Attempt**: Treat "folder row not visible in My Library" as "folder does not exist" and create it after a ~2.5 s stability wait.
  - **Failure Reason**: The row can sit below the fold (list longer than one screen), so existing folders got duplicated. The existing `scrollListForMore()` helper was **dead code** (never called), and its signature check reset the scroll counter on every row change, so it could never exhaust.
- **Attempt**: Detect end-of-list from the return value of `performAction(ACTION_SCROLL_FORWARD)`.
  - **Failure Reason**: At the bottom the action can still return `true` while nothing moves. Detect the end by comparing the visible-row signature before/after a scroll instead.
- **Attempt**: Keep the ~2.5 s render-stability wait active while scrolling.
  - **Failure Reason**: Every scroll changes `folderRows`, which changes the stability key (`libMissKey`) and resets the wait counter, stalling the create decision. Skip the stability wait once scroll attempts started.
- **Attempt**: Assume My Library restores a scroll offset, so a target "above the open position" needs backward paging.
  - **Failure Reason (over-engineering)**: Locus 4.37.1.1 reopens My Library **inside the last viewed folder**; leaving that folder (up button) always lands at the **top** of the root list. A below-fold target therefore only needs forward paging. The backward phase (`ACTION_SCROLL_BACKWARD`) is defensive only and never fired in live runs.
- **Attempt**: Navigate up from a folder with BACK (`input keyevent 4`) when preparing test state.
  - **Failure Reason**: BACK does not leave the folder in My Library; the screen stayed inside. Use the small up button left of the breadcrumb chip (top-left, `Rect(6,120)-(78,192)` at 480x800).
- **Attempt**: Start a regression run while a leftover import dialog from the previous run was still open.
  - **Failure Reason**: The dialog blocked all navigation; dumps and swipes hit the dialog. Dismiss with 取消/Cancel first.
- **Attempt**: Predict folder visibility from list sort order (assumed alphabetical).
  - **Failure Reason**: Locus pins special items (`Favorites`, `My trips`, `Recorded`) alongside user folders; observed order did not match plain alphabetical. Never predict visibility from sort order — scroll-and-search instead.

## 3. Decision & Verified Solution

- **Chosen Approach**: Keep the optional `AccessibilityService` state machine, but rebuild the click layer to be structural and window-relative. Tap like a real finger first, use `ACTION_CLICK` as fallback, gate screens on the activity class captured only from window-state events, and match fields by their own label instead of by index. Keep the final Locus `导入` confirmation manual.

- **Key Changes** (2026-12-27 additions in bold):
  - `app/src/main/res/xml/accessibility_service_config.xml` — added `android:canPerformGestures="true"`, `flagIncludeNotImportantViews`, `android:notificationTimeout="150"`.
  - `app/src/main/java/com/example/locushelper/LocusAutomationService.kt` — new click layer (`clickTarget`, `clickNodeOrParent`, `windowFrame`, `gestureTap`), new state machine, label-based field lookup, `notifyUser()` for toasts, `stopSelf()` removed. **2026-12-27: case-insensitive `matchesLabel`; `FORM_TITLES` += `Add new folder`; `NAME_LABELS` += `Icon & name`; FAB strip check uses `centerY` instead of `top`; 3 s `newFolderClickedAt` guard in `CLICK_NEW_FOLDER`; IME-focus BACK branch in `step()`; parent-picker skip in `OPEN_PARENT_PICKER`; log line added to the permission-deny branch.**
  - `LocusAutomationService.kt` — **2026-12-27 (late): scroll-and-search. Removed dead `scrollListForMore`; `stepLibPrep` now pages the list down (phase 0) then up (phase 1, defensive) via `tryScrollForMissing` before creating a "missing" folder; `driveBrowserToward` pages the picker down before returning `Missing`; end-of-list detection via visible-rows signature; 450 ms scroll pacing (`lastScrollAt`); post-create guard window 10 s → 15 s (`MAX_LIST_SCROLLS = 8`).**
  - `app/src/main/java/com/example/locushelper/MainActivity.kt` — `isAutomationEnabled()` rewritten.
  - `AGENTS.md` records the verified Locus behavior and fallback rules.

- **Minimal Code / Command Reference**:

  Accessibility config — without `canPerformGestures` nothing works:
  ```xml
  <accessibility-service
      android:accessibilityEventTypes="typeWindowStateChanged|typeWindowContentChanged"
      android:accessibilityFlags="flagReportViewIds|flagIncludeNotImportantViews"
      android:canPerformGestures="true"
      android:canRetrieveWindowContent="true"
      android:notificationTimeout="150" />
  ```

  Click layer — real touch first, `ACTION_CLICK` fallback, clamped to the live window:
  ```kotlin
  private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
      val target = clickTarget(node) ?: node
      val bounds = target.boundsInScreen()
      if (isTappable(bounds, windowFrame()) && gestureTap(bounds)) return true
      if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
      return false
  }

  // Self, then ancestors, then the smallest clickable descendant.
  private fun clickTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
      var current: AccessibilityNodeInfo? = node
      repeat(6) {
          current ?: return null
          if (current!!.isClickable) return current
          current = current!!.parent
      }
      return collect(node) { it.isClickable && it.isVisibleToUser }
          .minByOrNull { val b = it.boundsInScreen(); b.width() * b.height() }
  }

  private fun windowFrame(root: AccessibilityNodeInfo? = null): Rect =
      (root?.boundsInScreen() ?: rootInActiveWindow?.boundsInScreen())?.takeIf { !it.isEmpty }
          ?: Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
  ```

  Case-insensitive label match — Material buttons render text UPPERCASE:
  ```kotlin
  private fun matchesLabel(node: AccessibilityNodeInfo, text: String): Boolean =
      node.text?.toString()?.trim().equals(text, ignoreCase = true) ||
          node.contentDescription?.toString()?.trim().equals(text, ignoreCase = true)
  ```

  FAB strip — use centerY, the top edge misses on short screens (480x800):
  ```kotlin
  b.centerY() >= strip && b.centerX() > frame.right - frame.width() * 0.3f
  ```

  Guard against re-clicking the New-folder row mid transition (the gesture
  fallback taps whatever replaced the row and can open the IME):
  ```kotlin
  if (SystemClock.elapsedRealtime() - newFolderClickedAt < 3000) return
  if (clickMatchingText(ui, NEW_FOLDER_LABELS)) {
      newFolderClickedAt = SystemClock.elapsedRealtime()
      throttleClick()
  }
  ```

  A fullscreen IME steals window focus and freezes the flow silently:
  ```kotlin
  if (root.packageName?.toString()?.contains("inputmethod") == true) {
      if (canActNow(2000)) {
          performGlobalAction(GLOBAL_ACTION_BACK) // closes the IME only
      }
      return
  }
  ```

  Parent-picker skip — the read-only field shows the current selection:
  ```kotlin
  val wanted = if (createParentGoal.isEmpty()) ROOT_FOLDER_LABELS else listOf(createParentGoal.last())
  if (parentField != null && wanted.any { parentField.text?.toString()?.trim().equals(it, ignoreCase = true) }) {
      createPhase = CreatePhase.SET_NAME // skip tap + picker + confirm
  }
  ```

  Activity capture — ignore view classes and popups:
  ```kotlin
  if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
      event.className?.toString()?.let { className ->
          if (className.startsWith("android.")) return@let  // popup root view, not an activity
          activeActivity = className
      }
  }
  ```

  Enable check — `FEEDBACK_ALL_MASK` never matches `feedbackGeneric`:
  ```kotlin
  // FEEDBACK_ALL_MASK is 0b1111. FEEDBACK_GENERIC is 0b100. The AND is 0, so the
  // service is filtered out on every device and the app always reports "not enabled".
  val expected = ComponentName(this, LocusAutomationService::class.java).flattenToString()
  val enabled = Settings.Secure.getString(
      contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
  ).orEmpty()
  if (enabled.split(':').any { it.equals(expected, ignoreCase = true) }) return true
  ```

  Match a field by its own label (Locus puts the label TextView *inside* the field node):
  ```kotlin
  private fun labeledField(root: AccessibilityNodeInfo, vararg labels: String): AccessibilityNodeInfo? =
      editFields(root).firstOrNull { node ->
          labels.any { label -> collect(node) { matchesLabel(it, label) }.isNotEmpty() }
      }
  ```

  Prefer the real control when labels collide (rows beat header chips):
  ```kotlin
  val target = candidates
      .mapNotNull { node -> clickTarget(node)?.let { node to it } }
      .maxByOrNull { (_, c) -> val b = c.boundsInScreen(); b.width() * b.height() }
      ?.first ?: candidates.firstOrNull()
  ```

  Identify the import dialog structurally, not by prefilled text (it has exactly one field):
  ```kotlin
  State.IMPORT_FIELD -> {
      val fields = editFields(root)
      if (fields.size == 1 && clickNodeOrParent(fields[0])) state = State.PICK_PARENT
  }
  ```

  Tolerate the screen transition after submitting a form:
  ```kotlin
  State.LIBRARY -> {
      if (!inLibrary) {
          if (++libraryMiss > 8) fail("Locus is not on 我的库: $activeActivity")
          return
      }
      libraryMiss = 0
      ...
  }
  ```

  Require the route folder to stay visible for 1500 ms before trusting it
  (`routeCheckOkAt` timestamp in `LocusAutomationService.kt`):
  ```kotlin
  hasText(root, routeFolder) -> {
      expandTries = 0
      val now = SystemClock.elapsedRealtime()
      if (routeCheckOkAt == 0L) routeCheckOkAt = now
      if (now - routeCheckOkAt >= 1500) {
          routeCheckOkAt = 0L
          state = State.SEND_IMPORT
      }
  }
  // FORM_SUBMIT also resets routeCheckOkAt = 0L so the wait starts fresh.
  ```

  Scroll-and-search before creating (end detected by row signature, not by return value):
  ```kotlin
  private fun tryScrollForMissing(ui: UiSnapshot, targetName: String): Boolean {
      if (libScrollPhase > 1) return false
      val rowsSig = ui.folderRows.joinToString(",") { it.second }
      if (libScrolls > 0 && rowsSig == libRowsSig) { // last scroll changed nothing
          libScrollPhase++; libScrolls = 0; libRowsSig = ""
          return libScrollPhase <= 1
      }
      if (libScrolls >= MAX_LIST_SCROLLS) { libScrollPhase++; libScrolls = 0; libRowsSig = ""; return libScrollPhase <= 1 }
      val scrollable = ui.filter { it.isScrollable }.firstOrNull() ?: return false
      val now = SystemClock.elapsedRealtime()
      if (now - lastScrollAt < 450) return true // pace scrolls; render needs time
      val action = if (libScrollPhase == 0) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
      else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
      if (!scrollable.performAction(action)) return false
      libScrolls++; libRowsSig = rowsSig; lastScrollAt = now
      return true
  }

  // Call site in stepLibPrep — skip the stability wait once scrolling started, because
  // every scroll changes folderRows and resets libMissCount:
  libMissCount++
  if (libMissCount < 6 && libScrolls == 0) return
  if (tryScrollForMissing(ui, targetName)) return
  // only then: createdAtMs guard (window 15 s) / startCreate(...)
  ```

- **Verified golden path** (all steps confirmed by reading the live accessibility tree):
  1. Map screen → gesture tap on `bottom_buttons_bar_menu` → main menu opens (activity `pf.e`).
  2. Menu → tap `我的库` → `com.asamm.locus.basic.features.myLibrary.MyLibraryActivity`.
  3. If the route folder is missing: FAB → `添加` dialog → `新建文件夹` → form → tap `上级文件夹` → `选择文件夹` picker → tap parent row → `选择` → set `图标和名称` → `添加`.
  4. Locus API import → dialog (activity `w5.q`) → tap the single EditText → `选择文件夹` picker.
  5. Picker: tap parent row (navigates in) → tap route row → `选择`.
  6. Stop. The import dialog shows the target folder and waits for the user's `导入`.

- **Test evidence**:
  - Folders exist → target set to `LocusHelperTest`, 3 items (`locus-helper-poc_001.gpx`) confirmed inside `Locus Helper/LocusHelperTest`.
  - Route folder missing → `AutoRoute1` and `AutoRoute2` created inside `Locus Helper`, target set correctly.
  - Re-run at `wm size 720x1280` + `wm density 300` → same result, tap coordinates adapted with no code change.
  - 2026-12-26: fresh AVD regression at 1080x2400/420dpi with the 1500 ms settle fix (`v2_1080_base`, `v3_script`) → `outcome: done` in 20-40 s, import dialog target `R1080Base`, My Library list shows exactly one `P1080Base` + one `R1080Base`, zero duplicates after three consecutive runs.
  - 2026-12-27: fresh AVDs at 1440x3200/560dpi and 480x800/240dpi, after the label/FAB/IME fixes and the picker skip → `outcome: done` in 25-33 s on both. **English UI verified** (both languages now work). Log shows `parent field already '...', skip picker` on every folder create.
  - 2026-12-27 (late): **reuse path re-verified** on 480x800 with pre-existing folders (`P480X`/`R480X`) → `outcome: done` in 21.5 s, zero folder-creation log lines, My Library afterwards shows exactly 1× parent + 1× route, import dialog target `R480X`.
  - 2026-12-27 (late): **library scroll path verified live** (left My Library inside `A03`, target `P480X` below the fold after 14 A-folders) → up ×2 → `'P480X' not visible, scrolling library list (phase 0, 1..4)` → found → `outcome: done` in 25.6 s; picker also scrolled (`scrolled picker list (4/6/7/8)`); no duplicates created.
  - `scripts/emulator_resolution_test.py` is the reusable resolution-regression driver: `python3 scripts/emulator_resolution_test.py <serial> <parent> <route> <case>`; handles the first-run start screen itself.

## 4. Hard Constraints for Future AI

- ALWAYS keep `android:canPerformGestures="true"` in the accessibility config. Without it `dispatchGesture()` fails silently and logs nothing.
- ALWAYS verify the service is bound before debugging logic: `adb shell dumpsys accessibility | grep -A1 "Bound services"`. `capabilities=33` means gestures are allowed; `capabilities=1` means they are not.
- NEVER use `getEnabledAccessibilityServiceList(FEEDBACK_ALL_MASK)` to detect this service.
- NEVER compute a tap point from `resources.displayMetrics`. Use `rootInActiveWindow.getBoundsInScreen()` as the frame.
- NEVER match a Locus control by `viewIdResourceName` outside the map screen. Compose screens expose no ids.
- NEVER assume a text field's content. Locus prefills the import target and the form's parent folder.
- NEVER call `stopSelf()` from this AccessibilityService. Set `State.DONE` instead.
- ALWAYS keep the final Locus `导入` confirmation manual.
- ALWAYS compare labels with `equals(..., ignoreCase = true)`. Material buttons render text UPPERCASE (`ADD`, `SELECT`, `START`).
- NEVER gate bottom-right controls by their top edge on short screens; use `centerY`.
- ALWAYS add a re-click guard (≥3 s) when a click closes a dialog and another screen renders in its place; the gesture fallback taps whatever replaces the old node's bounds.
- NEVER trust `rootInActiveWindow` while a fullscreen IME may hold focus; detect an `inputmethod` package and dismiss it with BACK first.
- NEVER run `uiautomator dump` while the automation flow is live; it rebinds (and resets) the AccessibilityService.
- NEVER write Locus's private database or rely on undocumented Intent extras.
- ALWAYS keep the official GPX/Intent import path as a fallback.
- Treat the AccessibilityService flow as version-sensitive. Re-verify on the target Locus version after any Locus update, because some activity names are obfuscated (`pf.e`, `w5.q`) and change between builds.
- Do not gate on obfuscated activity names. Gate on the stable ones only (`MainActivityMap`, `MyLibraryActivity`) and use structure for the rest.
- NEVER treat "row not visible in My Library" as "row does not exist"; ALWAYS run the scroll-and-search pass before creating a folder.
- NEVER trust the return value of `ACTION_SCROLL_FORWARD`/`ACTION_SCROLL_BACKWARD` as proof of movement; compare visible-row signatures before/after the scroll.
- ALWAYS pace scrolls (≥450 ms apart) and skip the render-stability wait once scrolling has started.
- NEVER use BACK to leave a folder in My Library; use the up button left of the breadcrumbs.
- ALWAYS dismiss any leftover import dialog (取消/Cancel) before starting a regression run.

## 5. Open Items

- ~~English labels untested~~ — RESOLVED 2026-12-27: English UI verified end-to-end on fresh AVDs (plus `Icon & name`, `Add new folder`, uppercase buttons).
- ~~Scroll-and-search + reuse-path rerun~~ — RESOLVED 2026-12-27 (late): `tryScrollForMissing` added (forward phase verified live; backward phase is defensive and unreachable with current Locus restore behavior — My Library reopens inside the last viewed folder and up always lands at root top); picker paging verified; reuse path re-verified with zero duplicates.
- The tick loop only starts on a Locus accessibility event. It self-sustains after that, but a pending task written while Locus is idle stays unstarted until the next Locus UI change.
- RESOLVED: `stepStart` now has a `StartScreen` branch (clicks the start CTA or the largest lower-half button).
- Locus shows a mixed-language UI on some devices (e.g. Chinese title `我的库` with English items `Favorites`, `My trips`). Label lists already cover both; keep them in sync.
