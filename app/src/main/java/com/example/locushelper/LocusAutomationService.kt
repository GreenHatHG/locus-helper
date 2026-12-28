package com.example.locushelper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import locus.api.android.utils.LocusUtils
import java.util.IdentityHashMap

class LocusAutomationService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var parentFolder = "Locus Helper"
    /** Full folder path (Library root → leaf) of the file being imported, e.g.
     *  [路线名, 轨迹文件] or [路线名, 路线名]; multi-level targets are walked level by level. */
    private var targetPath = listOf("Locus Helper", "LocusHelperTest")
    /** One target path per file; falls back to repeating the last entry. */
    private var targetFolders = listOf<List<String>>()
    private var gpxPaths = listOf<String>()
    private var gpxIndex = 0
    private var gpxPath = ""
    private var waitingImportSince = 0L
    private var state = State.START
    private var configured = false
    private var startedAt = 0L
    private var lastTickAt = 0L
    private var lastClickAt = 0L
    private var lastSetTextAt = 0L
    private var lastPickDebugAt = 0L
    private var pickTargetSince = 0L
    private var pickRecovers = 0
    private var startStallSince = 0L
    private var startRecovers = 0
    private var lastToast = ""
    private var lastToastAt = 0L
    private var gestureInFlight = false
    private var announcedState: State? = null
    private var activeActivity = ""
    private var tickScheduled = false
    private var cachedLocusPkg: String? = null

    private var createName = ""
    /** creation bookkeeping key: full path, so equal leaf names (轨迹文件) under
     *  different route folders do not collide. */
    private var createKey = ""
    private var createParentGoal: List<String> = emptyList()
    private var createPhase = CreatePhase.OPEN_FORM
    private var parentPickerOpened = false
    private var pickerWasVisible = false
    private var pickerConfirmAt = 0L
    private var missingScrolls = 0
    private var lastMissingSig = ""
    private var libScrolls = 0
    private var libScrollPhase = 0
    private var libRowsSig = ""
    private var lastScrollAt = 0L
    private val createdNames = mutableSetOf<String>()
    private var verifyRetries = 0
    private var submittedAt = 0L
    private var confirmClickedAt = 0L
    private var newFolderClickedAt = 0L
    private var exitStage = 0
    private var libMissCount = 0
    private var libMissKey = ""
    private val createdAtMs = mutableMapOf<String, Long>()

    private enum class State {
        START, LIB_PREP, LIB_CREATE, LIB_AFTER_CREATE, PICK_TARGET, VERIFY_TARGET, WAIT_IMPORT, DONE
    }

    private enum class CreatePhase { OPEN_FORM, CLICK_NEW_FOLDER, OPEN_PARENT_PICKER, PICK_PARENT, WAIT_PARENT_FIELD, SET_NAME, SUBMIT }

    // One getChild traversal per tick; parent links resolved in memory so clickTarget
    // never makes repeated .parent Binder calls while Locus's main thread is busy.
    private class UiSnapshot(
        val root: AccessibilityNodeInfo,
        private val activityIsLibrary: Boolean,
    ) {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        private val parentOf = IdentityHashMap<AccessibilityNodeInfo, AccessibilityNodeInfo?>()
        val frame: Rect = root.boundsInScreen().takeIf { !it.isEmpty } ?: Rect(0, 0, 1080, 1920)

        init {
            collect(root)
        }

        private fun collect(node: AccessibilityNodeInfo) {
            nodes += node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                parentOf[child] = node
                collect(child)
            }
        }

        fun filter(match: (AccessibilityNodeInfo) -> Boolean) = nodes.filter(match)

        fun clickTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var current: AccessibilityNodeInfo? = node
            repeat(6) {
                if (current == null) return@repeat
                if (current!!.isClickable && !current!!.boundsInScreen().isEmpty) return current
                current = parentOf[current]
            }
            val nb = node.boundsInScreen()
            if (nb.isEmpty) return null
            // Compose/View wrappers often expose an inner clickable child instead.
            return nodes.filter {
                if (!it.isClickable || !it.isVisibleToUser) return@filter false
                val b = it.boundsInScreen()
                !b.isEmpty && nb.contains(b)
            }.minByOrNull { val b = it.boundsInScreen(); b.width() * b.height() }
        }

        val editFields: List<AccessibilityNodeInfo> by lazy {
            filter {
                it.className?.toString() == "android.widget.EditText" && it.isVisibleToUser &&
                    !it.boundsInScreen().isEmpty
            }
        }

        private val topBarBottom: Int by lazy {
            val title = filter { node ->
                val b = node.boundsInScreen()
                val text = node.text?.toString()?.trim()
                text != null && BROWSER_TITLES.contains(text) &&
                    b.top >= frame.top && b.top < frame.top + frame.height() * 0.18f
            }.maxByOrNull { it.boundsInScreen().bottom }
            title?.boundsInScreen()?.bottom ?: (frame.top + (frame.height() * 0.12f).toInt())
        }

        val folderRows: List<Pair<AccessibilityNodeInfo, String>> by lazy {
            val out = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
            val seen = mutableSetOf<String>()
            for (node in filter { it.text != null }) {
                val text = node.text?.toString()?.trim().orEmpty()
                if (text.isEmpty() || text.all { it.isDigit() || it.isWhitespace() || it == '/' }) continue
                if (BROWSER_CHROME_TEXTS.contains(text)) continue
                val target = clickTarget(node) ?: continue
                val b = target.boundsInScreen()
                if (!target.isVisibleToUser || b.width() < frame.width() * 0.75f || b.top < topBarBottom) continue
                if (b.height() > frame.height() * 0.35f || b.bottom <= topBarBottom) continue
                val key = b.toShortString()
                if (seen.add(key)) out += target to text
            }
            out.sortedBy { it.first.boundsInScreen().top }
        }

        private val crumbChips: List<Pair<AccessibilityNodeInfo, String>> by lazy {
            val firstRowTop = folderRows.minOfOrNull { it.first.boundsInScreen().top } ?: Int.MAX_VALUE
            val bandBottom = minOf(firstRowTop, topBarBottom + (frame.height() * 0.16f).toInt())
            val seen = mutableSetOf<String>()
            filter { node ->
                val text = node.text?.toString()?.trim()
                !text.isNullOrEmpty() && run {
                    val b = node.boundsInScreen()
                    val tb = clickTarget(node)?.boundsInScreen()
                    b.top >= topBarBottom && b.top < bandBottom &&
                        tb != null && tb.width() < frame.width() * 0.75f
                }
            }.mapNotNull { node ->
                val t = node.text.toString().trim()
                val c = clickTarget(node) ?: return@mapNotNull null
                val key = c.boundsInScreen().toShortString()
                if (seen.add(key)) Pair(c, t) else null
            }.sortedBy { it.first.boundsInScreen().left }
        }

        val crumbs: List<String> by lazy { crumbChips.map { it.second } }

        val crumbFirstChipLeft: Int by lazy {
            crumbChips.firstOrNull()?.first?.boundsInScreen()?.left ?: Int.MAX_VALUE
        }

        val isPicker: Boolean by lazy { hasTopTitle(PICKER_TITLES) && findBottomLabel(SELECT_LABELS) != null }
        val isImportDialog: Boolean by lazy {
            editFields.size == 1 && hasLabel(IMPORT_LABELS) && hasLabel(CANCEL_LABELS)
        }
        val isForm: Boolean by lazy {
            (labeledField(NAME_LABELS) != null && hasLabel(PARENT_LABELS) && hasLabel(ADD_LABELS)) ||
                (hasTopTitle(FORM_TITLES) && hasLabel(PARENT_LABELS))
        }
        val isAddDialog: Boolean by lazy {
            !isForm && hasLabel(NEW_FOLDER_LABELS) && hasLabel(CLOSE_LABELS)
        }
        val isLibraryScreen: Boolean by lazy {
            !isForm && !isAddDialog && !isPicker && !isImportDialog &&
                (activityIsLibrary || hasTopTitle(LIBRARY_LABELS))
        }

        fun hasTopTitle(labels: List<String>): Boolean =
            filter { node ->
                val b = node.boundsInScreen()
                labels.contains(node.text?.toString()?.trim()) &&
                    b.top >= frame.top && b.bottom < frame.top + frame.height() * 0.16f
            }.isNotEmpty()

        fun hasLabel(labels: List<String>): Boolean =
            filter { node -> labels.any { label -> matchesLabel(node, label) } }.isNotEmpty()

        fun hasVisibleLabel(labels: List<String>): Boolean =
            filter { node ->
                !node.boundsInScreen().isEmpty && labels.any { label -> matchesLabel(node, label) }
            }.isNotEmpty()

        fun findBottomLabel(labels: List<String>): AccessibilityNodeInfo? =
            filter { node -> labels.any { label -> matchesLabel(node, label) } }
                .mapNotNull { clickTarget(it) }.distinct()
                .filter { target ->
                    val b = target.boundsInScreen()
                    target.isVisibleToUser && b.top > frame.top + frame.height() * 0.55f &&
                        b.width() < frame.width() * 0.75f
                }.maxByOrNull { it.boundsInScreen().bottom }

        fun labeledField(labels: List<String>): AccessibilityNodeInfo? {
            editFields.firstOrNull { node ->
                labels.any { label ->
                    node.text?.toString()?.trim() == label ||
                        labelMatchesInSelf(node, label)
                }
            }?.let { return it }
            for (label in labels) {
                val labelNode = filter { matchesLabel(it, label) }.firstOrNull() ?: continue
                val lb = labelNode.boundsInScreen()
                editFields.firstOrNull { field ->
                    val fb = field.boundsInScreen()
                    fb.top <= lb.bottom && fb.top >= lb.top - 20 && fb.right > lb.left && fb.left < lb.right
                }?.let { return it }
            }
            return null
        }

        private fun labelMatchesInSelf(editNode: AccessibilityNodeInfo, label: String): Boolean {
            if (matchesLabel(editNode, label)) return true
            for (n in nodes) {
                var cur = parentOf[n]
                var hops = 0
                while (cur != null && hops < 6) {
                    if (cur === editNode) return matchesLabel(n, label)
                    cur = parentOf[cur]
                    hops++
                }
            }
            return false
        }

        fun upButton(): AccessibilityNodeInfo? {
            val chipBottom = topBarBottom + (frame.height() * 0.16f).toInt()
            return filter { node ->
                val b = node.boundsInScreen()
                node.isClickable && node.isVisibleToUser && !b.isEmpty &&
                    b.top >= topBarBottom && b.top < chipBottom &&
                    b.left < frame.left + frame.width() * 0.18f && b.width() < frame.width() * 0.25f &&
                    b.right <= crumbFirstChipLeft + 8
            }.minByOrNull { it.boundsInScreen().left }
        }

        fun folderRow(name: String): AccessibilityNodeInfo? = folderRows.firstOrNull { it.second == name }?.first
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != locusPackage() && event.packageName?.toString() != "com.android.permissioncontroller") return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.className?.toString()?.let { cls ->
                if (!cls.startsWith("android.") && cls != activeActivity) {
                    activeActivity = cls
                    Log.i(TAG, "screen: $cls")
                }
            }
        }
        if (!configured && loadPendingImport()) return
        if (configured && state != State.DONE && SystemClock.elapsedRealtime() - lastTickAt > 200) {
            scheduleTick(100)
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun scheduleTick(delayMs: Long) {
        if (tickScheduled) return
        tickScheduled = true
        handler.postDelayed(tick, delayMs)
    }

    private val tick = object : Runnable {
        override fun run() {
            tickScheduled = false
            lastTickAt = SystemClock.elapsedRealtime()
            if (!configured && !loadPendingImport()) return
            if (state == State.DONE) return
            if (SystemClock.elapsedRealtime() - startedAt > TIMEOUT_MS) {
                fail("超时：停在 $state，当前界面 $activeActivity")
                return
            }
            try {
                step()
            } catch (exception: Exception) {
                Log.e(TAG, "Automation step failed in state $state", exception)
                fail("无障碍执行异常：${exception.javaClass.simpleName}")
                return
            }
            scheduleTick(200)
        }
    }

    private fun loadPendingImport(): Boolean {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_PENDING, false)) return false
        parentFolder = prefs.getString(EXTRA_PARENT_FOLDER, null)?.takeIf { it.isNotBlank() } ?: "Locus Helper"
        gpxPaths = prefs.getString(EXTRA_GPX_PATHS, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        targetFolders = prefs.getString(EXTRA_ROUTE_FOLDERS, null)?.split('\n')
            ?.filter { it.isNotBlank() }?.map { it.split('/') }.orEmpty()
        val legacy = prefs.getString(EXTRA_ROUTE_FOLDER, null)?.takeIf { it.isNotBlank() } ?: "LocusHelperTest"
        targetPath = targetFolders.firstOrNull()
            ?: if (legacy.contains('/')) legacy.split('/') else listOf(parentFolder, legacy)
        gpxIndex = 0
        gpxPath = gpxPaths.firstOrNull().orEmpty()
        waitingImportSince = 0L
        prefs.edit().putBoolean(KEY_PENDING, false).apply()
        state = State.START
        announcedState = null
        startedAt = SystemClock.elapsedRealtime()
        lastClickAt = 0L
        lastSetTextAt = 0L
        missingScrolls = 0
        lastMissingSig = ""
        libScrolls = 0
        libScrollPhase = 0
        libRowsSig = ""
        lastScrollAt = 0L
        createdNames.clear()
        createdAtMs.clear()
        verifyRetries = 0
        pickRecovers = 0
        startRecovers = 0
        startStallSince = 0L
        confirmClickedAt = 0L
        createPhase = CreatePhase.OPEN_FORM
        libMissCount = 0
        libMissKey = ""
        configured = true
        newFolderClickedAt = 0L
        scheduleTick(200)
        announce("已收到导入任务")
        return true
    }

    private fun step() {
        val root = rootInActiveWindow ?: return
        if (!configured) return
        if (root.packageName?.toString() == "com.android.permissioncontroller") {
            val deny = collectAllForPermission(root).firstOrNull { it.viewIdResourceName?.endsWith("permission_deny_button") == true }
            if (deny != null && canActNow(1000)) {
                Log.d(TAG, "deny permission dialog")
                deny.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                throttleClick()
            }
            return
        }
        if (root.packageName?.toString()?.contains("inputmethod") == true) {
            // A fullscreen IME (opened by a stray tap) steals window focus and freezes
            // the flow; BACK closes it and returns focus to Locus.
            if (canActNow(2000)) {
                Log.d(TAG, "IME has window focus, back to dismiss")
                performGlobalAction(GLOBAL_ACTION_BACK)
                throttleClick()
            }
            return
        }
        if (root.packageName?.toString() != locusPackage()) return

        val ui = UiSnapshot(root, activeActivity.contains("MyLibrary"))

        if (ui.hasVisibleLabel(OPTIONS_MENU_LABELS) && ui.hasVisibleLabel(EXPORT_LABELS) &&
            !ui.isImportDialog && canActNow(1500)
        ) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            throttleClick()
            return
        }

        if (ui.hasLabel(CLOUD_TIP_LABELS) && canActNow(1200)) {
            if (clickMatchingText(ui, CLOUD_TIP_LABELS)) return
        }

        announceState()
        when (state) {
            State.START -> stepStart(ui)
            State.PICK_TARGET -> stepPickTarget(ui)
            State.VERIFY_TARGET -> stepVerifyTarget(ui)
            State.WAIT_IMPORT -> stepWaitImport(ui)
            State.LIB_PREP -> stepLibPrep(ui)
            State.LIB_CREATE -> stepLibCreate(ui)
            State.LIB_AFTER_CREATE -> stepLibAfterCreate(ui)
            State.DONE -> Unit
        }
    }

    private fun stepStart(ui: UiSnapshot) {
        if (ui.isPicker || ui.isImportDialog) {
            // Leftover dialog from a previous run; get back to a clean map first.
            pressBack("dismiss leftover dialog at start")
            return
        }
        if (activeActivity.contains("StartScreen") || (ui.hasLabel(START_LABELS) && !hasMapBottomBar(ui))) {
            if (canActNow(1500) && !clickMatchingText(ui, START_LABELS)) {
                // StartScreen CTA fallback: largest clickable button in the lower half of the screen.
                val btn = ui.filter { it.isClickable && it.isVisibleToUser && !it.boundsInScreen().isEmpty }
                    .filter { it.boundsInScreen().centerY() > ui.frame.top + ui.frame.height() * 0.5f &&
                        it.boundsInScreen().width() < ui.frame.width() * 0.95f }
                    .maxByOrNull { val b = it.boundsInScreen(); b.width() * b.height() }
                if (btn != null) clickNodeOrParent(btn)
            }
            return
        }
        if (ui.isLibraryScreen || (activeActivity.contains("MyLibrary") && !ui.isForm)) {
            state = State.LIB_PREP
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - startedAt < 1200) return
        // The accessibility snapshot can go stale/empty on the map (bottom bar invisible
        // to the service); relaunch Locus to regenerate window state instead of idling
        // until the per-file timeout.
        if (now - startStallSince > 8_000 && startRecovers < 2) {
            startRecovers++
            startStallSince = now
            Log.d(TAG, "START recovery $startRecovers: relaunch Locus")
            locusPackage().let { p ->
                packageManager.getLaunchIntentForPackage(p)?.let {
                    startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            return
        }
        navigateTowardLibrary(ui)
    }

    private fun stepPickTarget(ui: UiSnapshot) {
        when {
            ui.isPicker -> {
                val goal = targetPath
                when (val action = driveBrowserToward(ui, goal)) {
                    is BrowserAction.Arrived -> {
                        if (clickBottom(ui, SELECT_LABELS)) {
                            confirmClickedAt = SystemClock.elapsedRealtime()
                            state = State.VERIFY_TARGET
                        }
                    }
                    is BrowserAction.Missing -> {
                        // Folder not visible in picker; let My Library ensure it once, then retry import.
                        fail("在导入选择器中找不到文件夹：${action.name}")
                    }
                    is BrowserAction.Waiting -> Unit
                }
            }
            ui.isImportDialog -> {
                val fields = ui.editFields
                if (fields.size == 1 && canActNow(CLICK_COOLDOWN_MS)) {
                    if (clickField(fields[0])) throttleClick()
                }
            }
            else -> {
                // Regression diagnostics: report why the picker/import-dialog match failed.
                val now = SystemClock.elapsedRealtime()
                if (now - lastPickDebugAt > 2000) {
                    lastPickDebugAt = now
                    Log.d(TAG, "PICK_TARGET waiting: edits=${ui.editFields.size} " +
                        "import=${ui.hasLabel(IMPORT_LABELS)} cancel=${ui.hasLabel(CANCEL_LABELS)} " +
                        "pickerTitle=${ui.hasTopTitle(PICKER_TITLES)} activity=$activeActivity")
                }
                // Non-deterministic Locus state: sometimes the import panel appears but the
                // folder-picker window never opens. Dismiss it and re-send the import intent
                // instead of idling until the per-file timeout.
                if (pickTargetSince == 0L) pickTargetSince = now
                if (now - pickTargetSince > 10_000 && pickRecovers < 2) {
                    pickRecovers++
                    pickTargetSince = now
                    pressBack("PICK_TARGET: no picker/import dialog, recover attempt $pickRecovers")
                    beginImport()
                }
            }
        }
    }

    // Waits for the user to confirm the native import dialog; once it is gone and the
    // screen stays stable, the next prepared GPX is handed to Locus the same way.
    private fun stepWaitImport(ui: UiSnapshot) {
        if (ui.isImportDialog || ui.isPicker) {
            if (ui.isImportDialog && autoConfirmEnabled()) {
                // Test hook for automated regression: production keeps the native
                // manual confirmation (AGENTS.md). 1.5s stability so the tap lands
                // on the settled dialog, same spirit as the manual flow.
                if (waitingImportSince == 0L) waitingImportSince = SystemClock.elapsedRealtime()
                if (SystemClock.elapsedRealtime() - waitingImportSince >= 1500 &&
                    clickBottom(ui, IMPORT_LABELS)
                ) {
                    Log.i(TAG, "toast: (test hook) auto-confirmed import ${gpxIndex + 1}/${gpxPaths.size}")
                    waitingImportSince = 0L
                }
            } else {
                waitingImportSince = 0L
            }
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (waitingImportSince == 0L) {
            waitingImportSince = now
            return
        }
        if (now - waitingImportSince < 3000) return
        gpxIndex++
        if (gpxIndex >= gpxPaths.size) {
            notifyUser("All ${gpxPaths.size} file(s) handed to Locus.")
            state = State.DONE
            configured = false
            return
        }
        gpxPath = gpxPaths[gpxIndex]
        pickRecovers = 0
        announce("Importing file ${gpxIndex + 1}/${gpxPaths.size}")
        waitingImportSince = 0L
        val previousPath = targetPath
        targetPath = targetFolders.getOrElse(gpxIndex) { targetFolders.lastOrNull() ?: targetPath }
        // A different target path means we may be sitting inside the previous
        // group's folder; LIB_PREP rolls up, creates/selects each missing level,
        // then sends the import intent itself. Same path: send the import intent
        // now and let the picker work from the current crumbs.
        if (targetPath != previousPath) {
            state = State.LIB_PREP
        } else {
            beginImport()
            state = State.PICK_TARGET
        }
    }

    private fun stepVerifyTarget(ui: UiSnapshot) {
        when {
            ui.isImportDialog -> {
                val actual = ui.editFields.firstOrNull()?.text?.toString()?.trim()
                if (actual == targetPath.last()) {
                    notifyUser(
                        "File ${gpxIndex + 1}/${gpxPaths.size} ready. Confirm the import in Locus."
                    )
                    waitingImportSince = 0L
                    // The 120s budget covers one file; user-paced native confirmation
                    // must not eat into the next file's share.
                    startedAt = SystemClock.elapsedRealtime()
                    state = State.WAIT_IMPORT
                } else {
                    verifyRetries++
                    if (verifyRetries > 3) {
                        fail("目标文件夹校验失败：期望 ${targetPath.joinToString("/")}，实际 $actual")
                    } else {
                        state = State.PICK_TARGET
                    }
                }
            }
            ui.isPicker -> {
                if (SystemClock.elapsedRealtime() - confirmClickedAt > 2500) {
                    confirmClickedAt = SystemClock.elapsedRealtime()
                    clickBottom(ui, SELECT_LABELS)
                }
            }
            else -> Unit
        }
    }

    private fun pressBack(reason: String) {
        Log.d(TAG, "global back: $reason")
        performGlobalAction(GLOBAL_ACTION_BACK)
        throttleClick()
    }

    private fun stepLibPrep(ui: UiSnapshot) {
        if (ui.isForm || ui.isAddDialog) {
            libMissCount = 0
            state = State.LIB_CREATE
            return
        }
        if (!ui.isLibraryScreen) {
            libMissCount = 0
            navigateTowardLibrary(ui)
            return
        }
        if (!canActNow(CLICK_COOLDOWN_MS)) return

        val crumbs = ui.crumbs
        val onPath = crumbs.size <= targetPath.size && targetPath.take(crumbs.size) == crumbs
        if (!crumbs.isEmpty() && !onPath) {
            // Sitting in a wrong folder (previous group, deeper level): roll up one
            // step per tick until the crumb trail is a prefix of the target path.
            libMissCount = 0
            if (!clickUpButton(ui)) performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }
        val targetName = targetPath.getOrNull(crumbs.size)
        if (targetName == null) {
            // Every level exists; the import picker navigates to the leaf itself.
            beginImport()
            state = State.PICK_TARGET
            return
        }
        val isLeaf = crumbs.size == targetPath.size - 1
        val row = ui.folderRow(targetName)
        if (row != null) {
            libMissCount = 0
            libMissKey = ""
            libScrolls = 0
            libScrollPhase = 0
            libRowsSig = ""
            if (isLeaf) {
                beginImport()
                state = State.PICK_TARGET
            } else if (clickNodeOrParent(row)) {
                throttleClick()
            }
            return
        }
        // List may still be rendering; require a stable absence over ~2.5s before creating.
        val key = "$crumbs|$targetName|${ui.folderRows.size}"
        if (key != libMissKey) {
            libMissKey = key
            libMissCount = 0
        }
        libMissCount++
        if (libMissCount < 6 && libScrolls == 0) return
        // The row may sit below the fold; page through the list before creating a duplicate.
        if (tryScrollForMissing(ui, targetName)) return
        val createKey = (crumbs + targetName).joinToString("/")
        val lastCreate = createdAtMs[createKey] ?: 0L
        if (createKey in createdAtMs) {
            if (SystemClock.elapsedRealtime() - lastCreate < 15000) return
            fail("无法创建文件夹：$createKey")
            return
        }
        startCreate(targetName, crumbs)
    }

    private fun startCreate(name: String, parentGoal: List<String>) {
        createName = name
        createKey = (parentGoal + name).joinToString("/")
        createParentGoal = parentGoal
        createPhase = CreatePhase.OPEN_FORM
        parentPickerOpened = false
        pickerWasVisible = false
        pickerConfirmAt = 0L
        libMissCount = 0
        state = State.LIB_CREATE
    }

    private fun stepLibCreate(ui: UiSnapshot) {
        when (createPhase) {
            CreatePhase.OPEN_FORM -> {
                if (!canActNow(CLICK_COOLDOWN_MS)) return
                when {
                    ui.isForm -> createPhase = CreatePhase.OPEN_PARENT_PICKER
                    ui.isAddDialog -> createPhase = CreatePhase.CLICK_NEW_FOLDER
                    ui.isLibraryScreen -> {
                        if (clickBottomRightFab(ui)) {
                            throttleClick()
                            createPhase = CreatePhase.CLICK_NEW_FOLDER
                        }
                    }
                    else -> navigateTowardLibrary(ui)
                }
            }
            CreatePhase.CLICK_NEW_FOLDER -> {
                if (ui.isForm) {
                    createPhase = CreatePhase.OPEN_PARENT_PICKER
                    return
                }
                if (!canActNow(CLICK_COOLDOWN_MS)) return
                // The dialog row lingers in the tree while the form renders; re-clicking
                // mid-transition gesture-taps whatever replaced it and opened the IME.
                if (SystemClock.elapsedRealtime() - newFolderClickedAt < 3000) return
                if (clickMatchingText(ui, NEW_FOLDER_LABELS)) {
                    newFolderClickedAt = SystemClock.elapsedRealtime()
                    throttleClick()
                } else if (!ui.isAddDialog && ui.isLibraryScreen) {
                    // Add dialog was dismissed without choosing; reopen it once per cooldown.
                    createPhase = CreatePhase.OPEN_FORM
                }
            }
            CreatePhase.OPEN_PARENT_PICKER -> {
                if (!canActNow(CLICK_COOLDOWN_MS)) return
                if (ui.isForm && !ui.isPicker) {
                    val parentField = ui.editFields.minByOrNull { it.boundsInScreen().top }
                    // The field is read-only but shows the current selection; when Locus
                    // already prefills the desired parent, skip tap+picker+confirm entirely.
                    val wanted = if (createParentGoal.isEmpty()) ROOT_FOLDER_LABELS else listOf(createParentGoal.last())
                    if (parentField != null && wanted.any { parentField.text?.toString()?.trim().equals(it, ignoreCase = true) }) {
                        Log.d(TAG, "parent field already '${parentField.text}', skip picker")
                        createPhase = CreatePhase.SET_NAME
                        return
                    }
                    if (parentField != null && clickField(parentField)) {
                        throttleClick()
                        parentPickerOpened = true
                        pickerWasVisible = false
                        createPhase = CreatePhase.PICK_PARENT
                    }
                } else if (ui.isPicker) {
                    pickerWasVisible = true
                    createPhase = CreatePhase.PICK_PARENT
                } else {
                    createPhase = CreatePhase.OPEN_FORM
                }
            }
            CreatePhase.PICK_PARENT -> {
                when {
                    ui.isPicker -> {
                        pickerWasVisible = true
                        when (val res = driveBrowserToward(ui, createParentGoal)) {
                            is BrowserAction.Arrived -> {
                                if (clickBottom(ui, SELECT_LABELS)) {
                                    pickerConfirmAt = SystemClock.elapsedRealtime()
                                    createPhase = CreatePhase.WAIT_PARENT_FIELD
                                }
                            }
                            is BrowserAction.Missing -> fail("找不到上级文件夹：$createParentGoal")
                            is BrowserAction.Waiting -> Unit
                        }
                    }
                    pickerWasVisible -> {
                        // Picker closed without us pressing 选择 (e.g. dismissed); reopen cleanly.
                        if (SystemClock.elapsedRealtime() - lastClickAt > 1200) {
                            createPhase = CreatePhase.OPEN_PARENT_PICKER
                        }
                    }
                    else -> {
                        // Picker never appeared; retry the parent field tap after a pause.
                        if (SystemClock.elapsedRealtime() - lastClickAt > 2500 && ui.isForm) {
                            val pf = ui.editFields.minByOrNull { it.boundsInScreen().top }
                            if (pf != null && clickField(pf)) throttleClick()
                        }
                    }
                }
            }
            CreatePhase.WAIT_PARENT_FIELD -> {
                if (ui.isPicker) {
                    // Confirm button tap was swallowed; retry gently.
                    if (SystemClock.elapsedRealtime() - pickerConfirmAt > 2500 && canActNow(0)) {
                        pickerConfirmAt = SystemClock.elapsedRealtime()
                        clickBottom(ui, SELECT_LABELS)
                    }
                    return
                }
                if (SystemClock.elapsedRealtime() - pickerConfirmAt < 1200) return
                if (ui.isForm) createPhase = CreatePhase.SET_NAME
            }
            CreatePhase.SET_NAME -> {
                if (!ui.isForm) {
                    createPhase = CreatePhase.OPEN_FORM
                    return
                }
                val firstTop = ui.editFields.minOfOrNull { it.boundsInScreen().top } ?: 0
                val field = ui.labeledField(NAME_LABELS)
                    ?: ui.editFields.filter { it.boundsInScreen().top > firstTop }.minByOrNull { it.boundsInScreen().top }
                if (field == null) return
                if (field.text?.toString()?.trim() == createName) {
                    createPhase = CreatePhase.SUBMIT
                } else if (SystemClock.elapsedRealtime() - lastSetTextAt > 500) {
                    lastSetTextAt = SystemClock.elapsedRealtime()
                    val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundleOfText(createName))
                    Log.d(TAG, "set folder name '$createName': $ok")
                }
            }
            CreatePhase.SUBMIT -> {
                if (!ui.isForm) {
                    submittedAt = SystemClock.elapsedRealtime()
                    state = State.LIB_AFTER_CREATE
                    return
                }
                if (!canActNow(CLICK_COOLDOWN_MS)) return
                val target = ui.filter { node -> ADD_LABELS.any { label -> matchesLabel(node, label) } }
                    .mapNotNull { ui.clickTarget(it) }.distinct()
                    .filter { !it.boundsInScreen().isEmpty }
                    .maxByOrNull { val b = it.boundsInScreen(); b.width() * b.height() }
                if (target != null && clickNodeOrParent(target)) {
                    createdNames.add(createName)
                    createdAtMs[createKey] = SystemClock.elapsedRealtime()
                    submittedAt = SystemClock.elapsedRealtime()
                    throttleClick()
                    state = State.LIB_AFTER_CREATE
                }
            }
        }
    }

    private fun stepLibAfterCreate(ui: UiSnapshot) {
        val now = SystemClock.elapsedRealtime()
        if (ui.isForm) {
            if (now - submittedAt > 6000) {
                submittedAt = now
                state = State.LIB_CREATE
                createPhase = CreatePhase.SUBMIT
            }
            return
        }
        if (now - submittedAt < 1200) return
        missingScrolls = 0
        lastMissingSig = ""
        libScrolls = 0
        libScrollPhase = 0
        libRowsSig = ""
        state = State.LIB_PREP
    }

    private fun navigateTowardLibrary(ui: UiSnapshot) {
        if (ui.isLibraryScreen || activeActivity.contains("MyLibrary")) return
        if (activeActivity.contains("FirebaseAuth")) {
            if (canActNow(1500)) pressBack("leave unexpected login screen")
            return
        }
        if (!canActNow(1100)) return
        when {
            menuOpen(ui) -> clickMatchingText(ui, LIBRARY_LABELS)
            hasMapBottomBar(ui) -> clickHamburger(ui)
            else -> Unit
        }
    }

    private fun menuOpen(ui: UiSnapshot): Boolean =
        ui.filter { it.viewIdResourceName?.endsWith("touch_outside") == true }.isNotEmpty() ||
            ui.filter {
                it.viewIdResourceName?.endsWith("text_view_title") == true &&
                    LIBRARY_LABELS.contains(it.text?.toString()?.trim()) && !it.boundsInScreen().isEmpty
            }.isNotEmpty()

    private sealed class BrowserAction {
        object Waiting : BrowserAction()
        object Arrived : BrowserAction()
        data class Missing(val name: String) : BrowserAction()
    }

    private fun driveBrowserToward(ui: UiSnapshot, goal: List<String>): BrowserAction {
        if (!canActNow(CLICK_COOLDOWN_MS)) return BrowserAction.Waiting
        val crumbs = ui.crumbs
        if (crumbs == goal) return BrowserAction.Arrived

        val isPrefix = crumbs.size < goal.size && goal.take(crumbs.size) == crumbs
        if (!isPrefix) {
            if (clickUpButton(ui)) throttleClick()
            return BrowserAction.Waiting
        }
        val nextName = goal[crumbs.size]
        val row = ui.folderRow(nextName)
        if (row != null) {
            missingScrolls = 0
            if (clickNodeOrParent(row)) throttleClick()
            return BrowserAction.Waiting
        }
        val sig = "pick|$crumbs|$nextName"
        if (sig != lastMissingSig) {
            lastMissingSig = sig
            missingScrolls = 0
        }
        missingScrolls++
        if (missingScrolls < 4) return BrowserAction.Waiting
        if (ui.filter { it.isScrollable }.isEmpty()) return BrowserAction.Missing(nextName)
        // Picker lists scroll too; page through before declaring the folder missing.
        if (missingScrolls < 12 && scrollListDown(ui)) return BrowserAction.Waiting
        return BrowserAction.Missing(nextName)
    }

    // Searches the visible list for a missing target row: phase 0 pages down to the
    // end, phase 1 pages back up to the top (My Library reopens at its last viewed
    // position, so the row can be either side). True while the search is still
    // running; false when exhausted so a truly absent folder falls through to creation.
    private fun tryScrollForMissing(ui: UiSnapshot, targetName: String): Boolean {
        if (libScrollPhase > 1) return false
        val rowsSig = ui.folderRows.joinToString(",") { it.second }
        if (libScrolls > 0 && rowsSig == libRowsSig) {
            Log.d(TAG, "library list scroll phase $libScrollPhase exhausted, '$targetName' absent")
            libScrollPhase++
            libScrolls = 0
            libRowsSig = ""
            return libScrollPhase <= 1
        }
        if (libScrolls >= MAX_LIST_SCROLLS) {
            libScrollPhase++
            libScrolls = 0
            libRowsSig = ""
            return libScrollPhase <= 1
        }
        val scrollable = ui.filter { it.isScrollable }.firstOrNull() ?: return false
        val now = SystemClock.elapsedRealtime()
        if (now - lastScrollAt < 450) return true
        val action = if (libScrollPhase == 0) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (!scrollable.performAction(action)) return false
        libScrolls++
        libRowsSig = rowsSig
        lastScrollAt = now
        Log.d(TAG, "'$targetName' not visible, scrolling library list (phase $libScrollPhase, $libScrolls)")
        return true
    }

    private fun scrollListDown(ui: UiSnapshot): Boolean {
        val scrollable = ui.filter { it.isScrollable }.firstOrNull() ?: return false
        val now = SystemClock.elapsedRealtime()
        if (now - lastScrollAt < 450) return true
        if (!scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return false
        lastScrollAt = now
        Log.d(TAG, "scrolled picker list ($missingScrolls)")
        return true
    }

    private fun clickUpButton(ui: UiSnapshot): Boolean {
        val btn = ui.upButton() ?: return false
        Log.d(TAG, "click up button ${btn.boundsInScreen()}")
        return clickNodeOrParent(btn)
    }

    private fun clickBottom(ui: UiSnapshot, labels: List<String>): Boolean {
        if (!canActNow(CLICK_COOLDOWN_MS)) return false
        val target = ui.findBottomLabel(labels) ?: return false
        return clickNodeOrParent(target).also { if (it) throttleClick() }
    }

    private fun clickMatchingText(ui: UiSnapshot, labels: List<String>): Boolean {
        for (label in labels) {
            val candidates = ui.filter { matchesLabel(it, label) }
            val target = candidates
                .mapNotNull { ui.clickTarget(it) }
                .filter { it.isVisibleToUser && !it.boundsInScreen().isEmpty }
                .maxByOrNull { val b = it.boundsInScreen(); b.width() * b.height() }
                ?: candidates.firstOrNull() ?: continue
            if (clickNodeOrParent(target)) return true
        }
        return false
    }

    private fun clickBottomRightFab(ui: UiSnapshot): Boolean {
        val frame = ui.frame
        val strip = frame.bottom - (frame.height() * 0.2f).coerceAtLeast(120f)
        // centerY: on short screens (480x800) the FAB top sits above the strip cutoff.
        val node = ui.filter {
            val b = it.boundsInScreen()
            it.isClickable && it.isVisibleToUser && !b.isEmpty &&
                b.centerY() >= strip && b.centerX() > frame.right - frame.width() * 0.3f &&
                b.width() < frame.width() * 0.4f
        }.maxByOrNull { it.boundsInScreen().bottom }
        return node != null && clickNodeOrParent(node)
    }

    private fun clickHamburger(ui: UiSnapshot): Boolean =
        ui.filter { it.viewIdResourceName == "menion.android.locus:id/bottom_buttons_bar_menu" }
            .firstOrNull()?.let { node -> ui.clickTarget(node)?.let { clickNodeOrParent(it) } ?: false } ?: false

    private fun hasMapBottomBar(ui: UiSnapshot): Boolean =
        ui.filter { it.viewIdResourceName == "menion.android.locus:id/bottom_buttons_bar_menu" }
            .any { !it.boundsInScreen().isEmpty }

    private fun collectAllForPermission(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo) {
            out += n
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        walk(root)
        return out
    }

    private fun bundleOfText(text: String) = Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
    }

    private fun beginImport() {
        if (gpxPath.isEmpty()) {
            fail("GPX file was not found (index $gpxIndex of ${gpxPaths.size})")
            return
        }
        announce("准备发送 GPX 到 Locus")
        val intent = Intent(this, ImportTrampolineActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_GPX_PATH, gpxPath)
        startActivity(intent)
        pickTargetSince = SystemClock.elapsedRealtime()
        lastClickAt = SystemClock.elapsedRealtime()
    }

    private fun canActNow(cooldownMs: Long): Boolean =
        !gestureInFlight && SystemClock.elapsedRealtime() - lastClickAt >= cooldownMs

    private fun throttleClick() {
        lastClickAt = SystemClock.elapsedRealtime()
    }

    private fun locusPackage(): String = cachedLocusPkg ?: run {
        val pkg = LocusUtils.getActiveVersion(this)?.packageName ?: "menion.android.locus"
        cachedLocusPkg = pkg
        pkg
    }

    private fun windowFrame(): Rect =
        (rootInActiveWindow?.boundsInScreen())?.takeIf { !it.isEmpty }
            ?: Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)

    private fun announce(message: String) = Log.d(TAG, message)

    private fun notifyUser(message: String) {
        val now = System.currentTimeMillis()
        if (message == lastToast && now - lastToastAt < 2000) return
        lastToast = message
        lastToastAt = now
        Log.i(TAG, "toast: $message")
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun announceState() {
        if (state == announcedState) return
        announcedState = state
        announce(
            when (state) {
                State.START -> "正在启动导入"
                State.PICK_TARGET -> "正在选择目标文件夹：${targetPath.joinToString("/")}"
                State.VERIFY_TARGET -> "正在核对目标文件夹"
                State.LIB_PREP -> "正在检查库文件夹"
                State.LIB_CREATE -> "正在创建文件夹：$createName"
                State.LIB_AFTER_CREATE -> "文件夹已提交，返回列表"
                State.WAIT_IMPORT -> "等待导入确认（第 ${gpxIndex + 1}/${gpxPaths.size} 个文件）"
                State.DONE -> "无障碍流程结束"
            }
        )
    }

    private val gestureCallbackThread = android.os.HandlerThread("locus-gesture-cb").apply { start() }
    private val gestureCallbackHandler by lazy { Handler(gestureCallbackThread.looper) }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.d(TAG, "action click ${node.className} ${node.boundsInScreen()}")
            return true
        }
        val bounds = node.boundsInScreen()
        if (isTappable(bounds, windowFrame()) && gestureTap(bounds)) return true
        Log.d(TAG, "click failed on ${node.className} $bounds")
        return false
    }

    private fun clickField(node: AccessibilityNodeInfo): Boolean {
        val bounds = node.boundsInScreen()
        if (isTappable(bounds, windowFrame()) && gestureTap(bounds)) return true
        if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            Log.d(TAG, "field action click ${node.boundsInScreen()}")
            return true
        }
        return false
    }

    private fun isTappable(bounds: Rect, frame: Rect): Boolean =
        !bounds.isEmpty && bounds.centerX() in (frame.left..frame.right) &&
            bounds.centerY() in (frame.top..frame.bottom)

    private fun gestureTap(bounds: Rect): Boolean {
        if (bounds.isEmpty || gestureInFlight) return false
        val frame = windowFrame()
        val x = bounds.exactCenterX().coerceIn(frame.left.toFloat(), (frame.right - 1).toFloat())
        val y = bounds.exactCenterY().coerceIn(frame.top.toFloat(), (frame.bottom - 1).toFloat())
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                gestureInFlight = false
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                gestureInFlight = false
            }
        }, gestureCallbackHandler)
        if (dispatched) {
            gestureInFlight = true
            handler.postDelayed({ gestureInFlight = false }, 1200)
            Log.d(TAG, "gesture tap at ${x.toInt()},${y.toInt()}")
        }
        return dispatched
    }

    private fun fail(message: String) {
        notifyUser(message)
        state = State.DONE
        configured = false
    }

    private fun autoConfirmEnabled(): Boolean = runCatching {
        Settings.Global.getInt(contentResolver, SETTING_AUTO_CONFIRM) == 1
    }.getOrDefault(false)

    companion object {
        const val EXTRA_PARENT_FOLDER = "parent_folder"
        const val EXTRA_ROUTE_FOLDER = "route_folder"
        const val EXTRA_ROUTE_FOLDERS = "route_folders"
        const val EXTRA_GPX_PATH = "gpx_path"
        const val EXTRA_GPX_PATHS = "gpx_paths"
        const val PREFS_NAME = "locus_automation"
        const val KEY_PENDING = "pending"

        /** Regression-only switch: Settings.Global 1 = tap the final import button automatically. */
        const val SETTING_AUTO_CONFIRM = "locus_helper_auto_confirm"

        private const val TAG = "LocusAutomation"
        private const val TIMEOUT_MS = 120_000L
        private const val CLICK_COOLDOWN_MS = 750L
        private const val MAX_LIST_SCROLLS = 8

        private val LIBRARY_LABELS = listOf("我的库", "My library", "My Library")
        private val PARENT_LABELS = listOf("上级文件夹", "Parent folder")
        private val NEW_FOLDER_LABELS = listOf("新建文件夹", "New folder", "Create folder")
        private val SELECT_LABELS = listOf("选择", "Select")
        private val ADD_LABELS = listOf("添加", "Add")
        private val BACK_LABELS = listOf("返回", "Back")
        private val CANCEL_LABELS = listOf("取消", "Cancel")
        private val CLOSE_LABELS = listOf("关闭", "Close")
        private val IMPORT_LABELS = listOf("导入", "Import")
        private val NAME_LABELS = listOf("图标和名称", "Icon and name", "Icon & name")
        private val CLOUD_TIP_LABELS = listOf("好的，知道了", "Got it")
        private val ROOT_FOLDER_LABELS = listOf("根文件夹", "Root folder")
        private val START_LABELS = listOf("开始", "Start", "Get started")
        private val PICKER_TITLES = listOf("选择文件夹", "Select folder", "Choose folder", "Choose Folder")
        private val FORM_TITLES = listOf("添加新文件夹", "New folder", "Add new folder", "Create folder")
        private val BROWSER_TITLES = PICKER_TITLES + LIBRARY_LABELS
        private val OPTIONS_MENU_LABELS = listOf("编辑", "Edit")
        private val EXPORT_LABELS = listOf("导出", "Export")
        private val BROWSER_CHROME_TEXTS = SELECT_LABELS + BACK_LABELS + CANCEL_LABELS + ADD_LABELS + CLOSE_LABELS + PARENT_LABELS + NAME_LABELS

        // Material buttons render text UPPERCASE (ADD, SELECT), so compare ignoring case.
        private fun matchesLabel(node: AccessibilityNodeInfo, text: String): Boolean =
            node.text?.toString()?.trim().equals(text, ignoreCase = true) ||
                node.contentDescription?.toString()?.trim().equals(text, ignoreCase = true)
    }
}

private fun AccessibilityNodeInfo.boundsInScreen(): Rect = Rect().also { getBoundsInScreen(it) }
