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
import android.view.accessibility.AccessibilityWindowInfo
import com.example.locushelper.ui.overlay.ImportProgressOverlay
import com.example.locushelper.ui.overlay.OverlayProgressStatus
import locus.api.android.utils.LocusUtils
import java.util.IdentityHashMap

class LocusAutomationService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var parentFolder = "Locus Helper"
    /** Full folder path (Library root → leaf) of the file being imported, e.g.
     *  [路线名] (tracks) or [路线名, 路线名] (points); multi-level targets are walked
     *  level by level. */
    private var targetPath = listOf("Locus Helper", "LocusHelperTest")
    /** One target path per file; falls back to repeating the last entry. */
    private var targetFolders = listOf<List<String>>()
    private var gpxPaths = listOf<String>()
    private var gpxIndex = 0
    private var gpxPath = ""
    private var waitingImportSince = 0L
    private var manualConfirmSince = 0L
    private var lastPickerRowSig = ""
    private var lastPickerRowAt = 0L
    /** Leaf row we just clicked in the import picker; see driveBrowserToward. */
    private var pendingLeafName = ""
    private var state = State.START
    private var configured = false
    private var startedAt = 0L
    private var lastProgressRefreshAt = 0L
    private var lastTickAt = 0L
    private var lastClickAt = 0L
    private var lastSetTextAt = 0L
    private var lastPickDebugAt = 0L
    private var pickTargetSince = 0L
    private var pickRecovers = 0
    private var pickMissRetries = 0
    private var startStallSince = 0L
    private var startRecovers = 0
    private var gestureInFlight = false
    private var announcedState: State? = null
    private var activeActivity = ""
    private var tickScheduled = false
    private var cachedLocusPkg: String? = null
    private var progressOverlay: ImportProgressOverlay? = null

    private var createName = ""
    /** Remaining distinct target folder paths (after the first) that LIB_PREP must
     *  create at task start; later files' folders would otherwise be missing when
     *  the picker looks for them. */
    private var createQueue: MutableList<List<String>> = mutableListOf()
    /** creation bookkeeping key: full path, so equal leaf names under
     *  different route folders do not collide. */
    private var createKey = ""
    private var createParentGoal: List<String> = emptyList()
    private var createPhase = CreatePhase.OPEN_FORM
    private var parentPickerOpened = false
    private var pickerWasVisible = false
    private var pickerConfirmAt = 0L
    /** SET_SORT neither sees the form nor the sort popup; gives up back to OPEN_FORM. */
    private var setSortStallSince = 0L
    private var missingScrolls = 0
    private var lastMissingSig = ""
    private var libScrolls = 0
    private var libScrollPhase = 0
    private var libRowsSig = ""
    /** Library list confirmed at the top (backward scroll moves nothing); skips
     *  the phase-0 page-up. Fresh relaunch opens the library at the top. */
    private var libAtTop = false
    private var lastScrollAt = 0L
    private val createdNames = mutableSetOf<String>()
    private var submittedAt = 0L
    private var confirmClickedAt = 0L
    private var importDialogSince = 0L
    private var newFolderClickedAt = 0L
    private var startRelaunched = false
    private var exitStage = 0
    private var libMissCount = 0
    private var libMissKey = ""
    /** Crumb depth of the level stepLibPrep is currently verifying; feeds the pill. */
    private var libPrepLevel = 0
    private val createdAtMs = mutableMapOf<String, Long>()

    private enum class State {
        START, LIB_PREP, LIB_CREATE, LIB_AFTER_CREATE, PICK_TARGET, WAIT_IMPORT, DONE
    }

    private enum class CreatePhase { OPEN_FORM, CLICK_NEW_FOLDER, OPEN_PARENT_PICKER, PICK_PARENT, WAIT_PARENT_FIELD, SET_NAME, SET_SORT, SUBMIT }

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
                // A crumb chip sits ENTIRELY inside the up button's row; long folder
                // names make it wide enough to pass the row-width cut above. Folder
                // rows start right below the strip (observed gap: 7px) and extend
                // beyond it, so only fully-contained nodes are dropped.
                val band = crumbBand
                if (band != null && b.top >= band.first - 4 && b.bottom <= band.second + 4) continue
                if (b.height() > frame.height() * 0.35f || b.bottom <= topBarBottom) continue
                val key = b.toShortString()
                if (seen.add(key)) out += target to text
            }
            out.sortedBy { it.first.boundsInScreen().top }
        }

        // Up button of the crumb strip; its row defines the crumb band. Long folder
        // names make crumb chips wider than the 75% row-width cut (928px on a 1080px
        // screen for a ~20-char CJK name), so chips are classified by sharing the
        // up button's row, NOT by width — otherwise inside such a folder the chip is
        // misread as a folder row, crumbs come out empty and navigation loops forever.
        private val crumbUp: AccessibilityNodeInfo? by lazy {
            filter { node ->
                val b = node.boundsInScreen()
                node.isClickable && node.isVisibleToUser && !b.isEmpty &&
                    b.top >= topBarBottom && b.top < topBarBottom + (frame.height() * 0.16f) &&
                    b.left < frame.left + frame.width() * 0.18f && b.width() < frame.width() * 0.25f
            }.minByOrNull { it.boundsInScreen().left }
        }

        private val crumbBand: Pair<Int, Int>? by lazy {
            crumbUp?.boundsInScreen()?.let { it.top to it.bottom }
        }

        private val crumbChips: List<Pair<AccessibilityNodeInfo, String>> by lazy {
            val band = crumbBand ?: return@lazy emptyList()
            val seen = mutableSetOf<String>()
            filter { node ->
                val text = node.text?.toString()?.trim()
                if (text.isNullOrEmpty()) return@filter false
                val b = node.boundsInScreen()
                b.top >= band.first - 12 && b.bottom <= band.second + 12
            }.mapNotNull { node ->
                val t = node.text.toString().trim()
                val c = clickTarget(node) ?: return@mapNotNull null
                val key = c.boundsInScreen().toShortString()
                if (seen.add(key)) Pair(c, t) else null
            }.sortedBy { it.first.boundsInScreen().left }
        }

        val crumbs: List<String> by lazy { crumbChips.map { it.second } }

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

        fun upButton(): AccessibilityNodeInfo? = crumbUp

        fun folderRow(name: String): AccessibilityNodeInfo? = folderRows.firstOrNull { it.second == name }?.first

        /** True when node sits inside a clickable full-width row (e.g. a list row's
         * ⋮ button). The add-folder FAB has no such ancestor; without this cut the
         * row button wins the bottom-strip pick and the add dialog never opens. */
        fun hasClickableWideAncestor(node: AccessibilityNodeInfo): Boolean {
            var cur = parentOf[node]
            var hops = 0
            while (cur != null && hops < 8) {
                val b = cur.boundsInScreen()
                if (cur.isClickable && !b.isEmpty && b.width() >= frame.width() * 0.75f) return true
                cur = parentOf[cur]
                hops++
            }
            return false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "service connected")
    }

    /** Last window-state event's app; recents/overview keeps the focus on Locus,
     *  so the event source is the only signal that the user left the app. */
    private var lastEventInLocus = true

    /** Show the pill only when BOTH the last window event came from Locus AND the
     *  focused window is Locus: the event source catches app switches (incl.
     *  recents, which never moves focus), the focused-window check keeps Locus's
     *  own background teardown/relaunch events from re-showing the pill. */
    private fun locusInFront(): Boolean {
        if (!lastEventInLocus) return false
        // While the IME is focused (folder-name typing), Locus is still the app in front.
        if (runCatching {
            windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.isFocused }
        }.getOrDefault(false)) return true
        val pkg = rootInActiveWindow?.packageName?.toString() ?: return false
        if (pkg == locusPackage()) return true
        // Name check only as fallback; many keyboards (cyime, Sogou) don't say "inputmethod".
        return pkg.contains("inputmethod") || pkg == currentImePackage()
    }

    /** IME detection by window type matched via the event's window id; IME windows
     *  often expose no root node, so package matching alone is unreliable. Real-device
     *  IMEs like com.cyletix.cyime carry no "inputmethod" in the package name, so also
     *  compare against the IME selected in system settings. */
    private fun isImeEvent(event: AccessibilityEvent): Boolean {
        val pkg = event.packageName?.toString() ?: return false
        if (pkg.contains("inputmethod")) return true
        if (pkg == currentImePackage()) return true
        return runCatching {
            windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.id == event.windowId }
        }.getOrDefault(false)
    }

    /** Package of the IME selected in system settings ("pkg/service" → "pkg"). */
    private fun currentImePackage(): String? = runCatching {
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.substringBefore('/')
    }.getOrNull()

    /** Top edge of the visible IME measured from screen bottom, or null if closed.
     *  Only windows with non-empty bounds count: a dismissed IME can linger in the
     *  window list with zero-height bounds and would otherwise pin the pill up. IMEs
     *  that expose no accessibility window fall back to the focused root's bounds. */
    private fun imeHeight(): Int? = runCatching {
        val rect = Rect()
        val win = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        if (win != null) {
            win.getBoundsInScreen(rect)
            if (!rect.isEmpty) return@runCatching resources.displayMetrics.heightPixels - rect.top
        }
        val root = rootInActiveWindow
        if (root?.packageName?.toString() == currentImePackage()) {
            root.getBoundsInScreen(rect)
            if (!rect.isEmpty && rect.height() <= resources.displayMetrics.heightPixels / 2) {
                return@runCatching resources.displayMetrics.heightPixels - rect.top
            }
        }
        null
    }.getOrNull()

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val eventPackage = event.packageName?.toString()
            // Our own overlay window also fires window-state events; reacting to it
            // would hide the pill we just showed (show → own event → hide → flicker).
            if (eventPackage != packageName && !isImeEvent(event)) {
                lastEventInLocus = eventPackage == locusPackage()
                // Terminal pill is auto-hidden by finish/stop; a window event here
                // would resurrect it with no way to dismiss (no stop button).
                if (state != State.DONE) progressOverlay?.setVisible(locusInFront())
            }
            if (state != State.DONE) progressOverlay?.setImeTop(imeHeight())
        }
        val eventPackage = event.packageName?.toString()
        if (eventPackage != locusPackage() && eventPackage != "com.android.permissioncontroller") return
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
        progressOverlay?.hideNow()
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
            refreshProgress()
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
        createQueue = targetFolders
            .distinctBy { it.joinToString("/") }
            .drop(1)
            .toMutableList()
        gpxIndex = 0
        gpxPath = gpxPaths.firstOrNull().orEmpty()
        waitingImportSince = 0L
        manualConfirmSince = 0L
        lastPickerRowSig = ""
        pendingLeafName = ""
        prefs.edit().putBoolean(KEY_PENDING, false).apply()
        state = State.START
        announcedState = null
        startedAt = SystemClock.elapsedRealtime()
        lastProgressRefreshAt = 0L
        lastClickAt = 0L
        lastSetTextAt = 0L
        missingScrolls = 0
        lastMissingSig = ""
        libScrolls = 0
        libScrollPhase = 0
        libRowsSig = ""
        // CLEAR_TASK relaunch reopens My Library at the top of the list.
        libAtTop = true
        lastScrollAt = 0L
        createdNames.clear()
        createdAtMs.clear()
        pickRecovers = 0
        pickMissRetries = 0
        startRecovers = 0
        startRelaunched = false
        startStallSince = 0L
        confirmClickedAt = 0L
        importDialogSince = 0L
        createPhase = CreatePhase.OPEN_FORM
        libMissCount = 0
        libMissKey = ""
        libPrepLevel = 0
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
            State.WAIT_IMPORT -> stepWaitImport(ui)
            State.LIB_PREP -> stepLibPrep(ui)
            State.LIB_CREATE -> stepLibCreate(ui)
            State.LIB_AFTER_CREATE -> stepLibAfterCreate(ui)
            State.DONE -> Unit
        }
    }

    private fun stepStart(ui: UiSnapshot) {
        // Back-pressing through leftover dialogs and stale screens is slow and
        // unreliable; CLEAR_TASK kills the whole task (dialogs included) and
        // Locus restarts deterministically on its start screen.
        if (!startRelaunched) {
            startRelaunched = true
            Log.d(TAG, "START: fresh relaunch of Locus (CLEAR_TASK)")
            locusPackage().let { p ->
                packageManager.getLaunchIntentForPackage(p)?.let {
                    startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                }
            }
            startedAt = SystemClock.elapsedRealtime()
            return
        }
        // First-run start screen (test environments only) is a test-script pre-step,
        // not handled here; production Locus opens the map directly.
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
                            // No auto-verification of the dialog field: the user
                            // checks the target folder at the native confirm step.
                            startedAt = SystemClock.elapsedRealtime()
                            waitingImportSince = 0L
                            state = State.WAIT_IMPORT
                        }
                    }
                    is BrowserAction.Missing -> {
                        // The picker list can fail to expose any node for seconds (render
                        // lag); one retry of the import intent usually fixes it. Second
                        // consecutive miss is a real missing folder.
                        if (pickMissRetries < 1) {
                            pickMissRetries++
                            Log.d(TAG, "picker missing '${action.name}', retry import (attempt $pickMissRetries)")
                            pressBack("PICK_TARGET: picker missing ${action.name}, retry")
                            beginImport()
                        } else {
                            fail("在导入选择器中找不到文件夹：${action.name}")
                        }
                    }
                    is BrowserAction.Waiting -> Unit
                }
            }
            ui.isImportDialog -> {
                // The dialog animates in; tapping the folder field mid-animation can
                // hit whatever replaces it (observed: dialog dismissed, Locus fell
                // back to its start screen). Wait for the field to hold still first.
                val fields = ui.editFields
                if (fields.size == 1) {
                    if (importDialogSince == 0L) {
                        importDialogSince = SystemClock.elapsedRealtime()
                    } else if (canActNow(CLICK_COOLDOWN_MS) &&
                        SystemClock.elapsedRealtime() - importDialogSince >= 1200
                    ) {
                        if (clickField(fields[0])) throttleClick()
                    }
                } else {
                    importDialogSince = 0L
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
                // The import/picker window itself (obfuscated class, e.g. w5.q) can be slow
                // to expose its nodes; BACK here would cancel a perfectly good dialog.
                // Only recover while a known screen (map / My Library) is in the foreground.
                val onKnownScreen = activeActivity.contains("MainActivity") ||
                    activeActivity.contains("MyLibrary")
                // Dead blank panel: the w5.q import window stays open with no picker
                // title, no buttons, no fields (observed 12-30: the second import
                // intent raced Locus's post-import teardown; its parse silently died
                // and the dialog rendered empty forever). Recover by dismissing and
                // re-sending the import intent.
                val blankPanel = activeActivity == "w5.q" && ui.editFields.isEmpty() &&
                    !ui.hasLabel(IMPORT_LABELS) && !ui.hasLabel(CANCEL_LABELS) &&
                    !ui.hasTopTitle(PICKER_TITLES)
                if (blankPanel && now - pickTargetSince > 15_000 && pickRecovers < 2) {
                    pickRecovers++
                    pickTargetSince = now
                    pressBack("PICK_TARGET: blank import panel, recover attempt $pickRecovers")
                    beginImport()
                } else if (now - pickTargetSince > 10_000 && pickRecovers < 2 && onKnownScreen) {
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
                // Manual confirmation must not race the per-file 120s budget — the
                // user may be away or reading the dialog. Cap the wait generously
                // instead so a dead service cannot linger forever.
                waitingImportSince = 0L
                val now = SystemClock.elapsedRealtime()
                if (manualConfirmSince == 0L) {
                    manualConfirmSince = now
                } else if (now - manualConfirmSince > MANUAL_CONFIRM_TIMEOUT_MS) {
                    fail("等待手动导入确认超时（文件 ${gpxIndex + 1}/${gpxPaths.size}）")
                    return
                }
                startedAt = now
            }
            return
        }
        manualConfirmSince = 0L
        val now = SystemClock.elapsedRealtime()
        if (waitingImportSince == 0L) {
            waitingImportSince = now
            return
        }
        if (now - waitingImportSince < 3000) return
        gpxIndex++
        if (gpxIndex >= gpxPaths.size) {
            progressOverlay?.finish(success = true, message = "${gpxPaths.size} 个文件已交给 Locus")
            state = State.DONE
            configured = false
            return
        }
        gpxPath = gpxPaths[gpxIndex]
        pickRecovers = 0
        pickMissRetries = 0
        announce("Importing file ${gpxIndex + 1}/${gpxPaths.size}")
        waitingImportSince = 0L
        targetPath = targetFolders.getOrElse(gpxIndex) { targetFolders.lastOrNull() ?: targetPath }
        // Every target folder path was created up front by LIB_PREP; the picker
        // only navigates (crumb up, then down) to the next target here.
        beginImport()
        state = State.PICK_TARGET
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
        // Long folder names overflow the crumb strip and drop OLDER chips, so the
        // visible chips are a tail of the true path aligned at an unknown depth
        // (depth 2 of a 3-level path can show just [2026-11-14…]). Match against
        // every depth, deepest first; a wrong branch still mismatches and rolls up.
        val crumbDepth = if (crumbs.isEmpty()) 0 else
            (crumbs.size..targetPath.size).reversed().firstOrNull { d ->
                targetPath.subList(d - crumbs.size, d) == crumbs
            }
        if (crumbDepth == null) {
            // Sitting in a wrong folder (previous group, deeper level): roll up one
            // step per tick until the crumb trail aligns with the target path.
            libMissCount = 0
            libPrepLevel = 0
            if (!clickUpButton(ui)) performGlobalAction(GLOBAL_ACTION_BACK)
            return
        }
        libPrepLevel = crumbDepth
        val targetName = targetPath.getOrNull(crumbDepth)
        if (targetName == null) {
            // Every level of this path exists; move on to the next not-yet-created
            // path (the crumb check above rolls the list back up toward it), and
            // start importing only once all target folders exist.
            if (advanceTargetFolder()) return
            beginFirstImport()
            return
        }
        val isLeaf = crumbDepth == targetPath.size - 1
        val row = ui.folderRow(targetName)
        if (row != null) {
            libMissCount = 0
            libMissKey = ""
            libScrolls = 0
            libScrollPhase = 0
            libRowsSig = ""
            if (isLeaf) {
                // Leaf visible = this path exists (the picker navigates into it
                // itself). Still must drain the queue first: a single-level first
                // target would otherwise skip the remaining folders (observed: the
                // points folder was never created and file 2 failed in the picker).
                if (advanceTargetFolder()) return
                beginFirstImport()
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
        // ~3s of stable absence: My Library may still be rendering after a cold
        // start, and a premature create makes a same-name duplicate in Locus.
        if (libMissCount < 15 && libScrolls == 0) return
        if (libMissCount == 15 || libMissCount % 10 == 0) {
            Log.d(TAG, "'$targetName' still missing at crumbs=$crumbs, " +
                "rows=${ui.folderRows.map { it.second }}")
        }
        // The row may sit below the fold; page through the list before creating a duplicate.
        val createKey = (crumbs + targetName).joinToString("/")
        // A just-created folder lands at the top; sweep up FIRST even when the list
        // is already there, then down, then up (user request 12-30). The up→down→up
        // cycle covers both refresh behaviors observed: sometimes the row appears
        // on the top rubber-band alone, sometimes only after the list re-queries
        // on a real scroll, and then the final up phase brings the top back in view.
        if (tryScrollForMissing(ui, targetName, fullSweep = createKey in createdAtMs)) return
        val lastCreate = createdAtMs[createKey] ?: 0L
        if (createKey in createdAtMs) {
            if (SystemClock.elapsedRealtime() - lastCreate < 15000) return
            fail("无法创建文件夹：$createKey")
            return
        }
        startCreate(targetName, targetPath.take(crumbDepth))
    }

    /** Queue drained: start the first import. LIB_PREP leaves targetPath at the
     *  last CREATED path; the first file must be looked up against the original
     *  per-file mapping, else the track file lands in the points folder
     *  (observed 12-29 10:57: both files imported into 路线名/路线名). */
    private fun beginFirstImport() {
        targetPath = targetFolders.getOrElse(gpxIndex) { targetFolders.firstOrNull() ?: targetPath }
        beginImport()
        state = State.PICK_TARGET
    }

    /** The current target path exists. Move on to the next not-yet-created path
     *  from the queue; false when every target folder exists and importing may
     *  start. Both LIB_PREP completion points (path fully walked, or leaf row
     *  visible) must drain the queue here. */
    private fun advanceTargetFolder(): Boolean {
        val next = createQueue.removeFirstOrNull() ?: return false
        targetPath = next
        libPrepLevel = 0
        libScrolls = 0
        libScrollPhase = 0
        libRowsSig = ""
        libMissCount = 0
        libMissKey = ""
        return true
    }

    private fun startCreate(name: String, parentGoal: List<String>) {
        createName = name
        createKey = (parentGoal + name).joinToString("/")
        createParentGoal = parentGoal
        createPhase = CreatePhase.OPEN_FORM
        parentPickerOpened = false
        pickerWasVisible = false
        pickerConfirmAt = 0L
        setSortStallSince = 0L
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
                    createPhase = CreatePhase.SET_SORT
                } else if (SystemClock.elapsedRealtime() - lastSetTextAt > 500) {
                    lastSetTextAt = SystemClock.elapsedRealtime()
                    val ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundleOfText(createName))
                    Log.d(TAG, "set folder name '$createName': $ok")
                }
            }
            CreatePhase.SET_SORT -> {
                when {
                    ui.isForm -> {
                        setSortStallSince = 0L
                        val sortField = ui.labeledField(SORT_LABELS) ?: ui.editFields.firstOrNull { field ->
                            SORT_FIELD_VALUES.any { field.text?.toString()?.trim().equals(it, ignoreCase = true) }
                        }
                        if (sortField == null) {
                            // Keep the flow alive if Locus renames the field; default sorting applies.
                            Log.w(TAG, "sort field not found on form, keep default")
                            createPhase = CreatePhase.SUBMIT
                        } else {
                            val value = sortField.text?.toString()?.trim().orEmpty()
                            if (SORT_DISTANCE_LABELS.any { value.equals(it, ignoreCase = true) }) {
                                createPhase = CreatePhase.SUBMIT
                            } else if (canActNow(CLICK_COOLDOWN_MS)) {
                                if (clickField(sortField)) throttleClick()
                            }
                        }
                    }
                    ui.hasVisibleLabel(SORT_DISTANCE_LABELS) -> {
                        setSortStallSince = 0L
                        if (canActNow(CLICK_COOLDOWN_MS)) {
                            val option = ui.filter { node -> SORT_DISTANCE_LABELS.any { matchesLabel(node, it) } }
                                .mapNotNull { ui.clickTarget(it) }
                                .filter { it.isVisibleToUser && !it.boundsInScreen().isEmpty }
                                .firstOrNull()
                            if (option != null && clickNodeOrParent(option)) throttleClick()
                        }
                    }
                    else -> {
                        // Popup rendering or closing; only bail out after a real stall.
                        if (setSortStallSince == 0L) {
                            setSortStallSince = SystemClock.elapsedRealtime()
                        } else if (SystemClock.elapsedRealtime() - setSortStallSince > 5000) {
                            setSortStallSince = 0L
                            createPhase = CreatePhase.OPEN_FORM
                        }
                    }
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
        if (crumbs == goal) {
            pendingLeafName = ""
            return BrowserAction.Arrived
        }
        // Long folder names overflow the crumb strip: only the LAST chip stays
        // visible (observed: two 22-char CJK chips never fit 1080px), so crumbs
        // never reach a two-level goal. After we clicked the leaf row, the row
        // disappearing from the list means the click navigated into it — arrived,
        // no crumbs needed. Row still there = click did not land; fall through to
        // the debounced re-click below.
        if (pendingLeafName.isNotEmpty()) {
            val arrived = ui.folderRow(pendingLeafName) == null
            pendingLeafName = ""
            if (arrived) return BrowserAction.Arrived
        }

        // Long folder names drop OLDER crumb chips, so the visible chips are a tail
        // of the walked path aligned at an unknown depth (depth 2 of a 3-level goal
        // can show just [2026-11-14…]). Align against every depth, deepest first;
        // a wrong branch still mismatches and rolls up one level.
        val crumbDepth = if (crumbs.isEmpty()) 0 else
            (crumbs.size..goal.size).reversed().firstOrNull { d ->
                goal.subList(d - crumbs.size, d) == crumbs
            }
        if (crumbDepth == null) {
            if (clickUpButton(ui)) throttleClick()
            return BrowserAction.Waiting
        }
        if (crumbDepth == goal.size) {
            pendingLeafName = ""
            return BrowserAction.Arrived
        }
        val nextName = goal[crumbDepth]
        val row = ui.folderRow(nextName)
        if (row != null) {
            missingScrolls = 0
            // The list lags one render behind the click; re-clicking the same row
            // mid-refresh can land on whatever replaced it.
            val sig = row.boundsInScreen().toShortString()
            if (sig == lastPickerRowSig && SystemClock.elapsedRealtime() - lastPickerRowAt < 2500) {
                return BrowserAction.Waiting
            }
            if (clickNodeOrParent(row)) {
                lastPickerRowSig = sig
                lastPickerRowAt = SystemClock.elapsedRealtime()
                if (nextName == goal.last()) pendingLeafName = nextName
                throttleClick()
            }
            return BrowserAction.Waiting
        }
        val sig = "pick|$crumbs|$nextName"
        if (sig != lastMissingSig) {
            lastMissingSig = sig
            missingScrolls = 0
        }
        missingScrolls++
        if (missingScrolls % 10 == 0) {
            Log.d(TAG, "picker '$nextName' not visible: crumbs=$crumbs " +
                "rows=${ui.folderRows.map { it.second }} scrollable=${ui.filter { it.isScrollable }.size}")
        }
        if (missingScrolls < 4) return BrowserAction.Waiting
        // The picker list can take seconds to render its first rows after the dialog
        // opens; no scrollable node yet is render lag, not a missing folder.
        if (ui.filter { it.isScrollable }.isEmpty()) {
            return if (missingScrolls < 25) BrowserAction.Waiting else BrowserAction.Missing(nextName)
        }
        // Picker lists scroll too; page through before declaring the folder missing.
        if (missingScrolls < 12 && scrollListDown(ui)) return BrowserAction.Waiting
        return BrowserAction.Missing(nextName)
    }

    // Searches the visible list for a missing target row: phase 0 pages back up to
    // the top (a just-created folder lands at the top while Locus keeps the list at
    // its old scroll offset, so the row is invisible above the viewport), phase 1
    // pages down, phase 2 pages up again as fallback. True while the search is still
    // running; false when exhausted so a truly absent folder falls through to creation.
    private fun tryScrollForMissing(ui: UiSnapshot, targetName: String, fullSweep: Boolean = false): Boolean {
        // fullSweep runs phase 0 even at a confirmed top, so a fresh row at the top
        // gets the up-swipe kick; normal searches skip it (fresh relaunch opens at top).
        if (!fullSweep && libAtTop && libScrollPhase == 0) libScrollPhase = 1
        if (libScrollPhase > 2) return false
        val rowsSig = ui.folderRows.joinToString(",") { it.second }
        val moved = libScrolls > 0 && rowsSig != libRowsSig
        if (moved) libAtTop = false
        if (libScrolls > 0 && !moved) {
            // No movement: a no-op BACKWARD means we sit at the top (confirmed).
            if (libScrollPhase != 1) libAtTop = true
            Log.d(TAG, "library list scroll phase $libScrollPhase exhausted, '$targetName' absent")
            libScrollPhase++
            libScrolls = 0
            libRowsSig = ""
            return libScrollPhase <= 2
        }
        if (libScrolls >= MAX_LIST_SCROLLS) {
            libScrollPhase++
            libScrolls = 0
            libRowsSig = ""
            return libScrollPhase <= 2
        }
        val scrollable = ui.filter { it.isScrollable }.firstOrNull() ?: return false
        val now = SystemClock.elapsedRealtime()
        if (now - lastScrollAt < 450) return true
        if (gestureInFlight) return true
        if (!gestureListScroll(scrollable, forward = libScrollPhase == 1)) {
            // Unusable scrollable (degenerate/empty view, e.g. a just-created empty
            // folder): stop scanning this direction so the caller can proceed to
            // creation. Waiting here would loop forever (observed 12-30: stuck in
            // LIB_PREP until the 120s timeout).
            if (libScrollPhase != 1) libAtTop = true
            libScrollPhase++
            libScrolls = 0
            libRowsSig = ""
            return libScrollPhase <= 2
        }
        libScrolls++
        libRowsSig = rowsSig
        lastScrollAt = now
        Log.d(TAG, "'$targetName' not visible, scrolling library list (phase $libScrollPhase, $libScrolls)")
        return true
    }

    /** Touch swipe on the list. Unlike ACTION_SCROLL_FORWARD/BACKWARD, a real
     *  gesture forces Locus's list to re-query: right after a folder is created the
     *  row is missing from the rendered list and ONLY a touch scroll makes it
     *  appear (observed 12-30: semantic scrolls scanned the full list twice, the
     *  row stayed invisible, the run failed with 无法创建文件夹 even though Locus
     *  had created the folder). */
    private fun gestureListScroll(scrollable: AccessibilityNodeInfo, forward: Boolean): Boolean {
        if (gestureInFlight) return false
        val b = scrollable.boundsInScreen()
        if (b.isEmpty || b.height() < 200) return false
        val frame = windowFrame()
        val x = b.exactCenterX().coerceIn(frame.left.toFloat(), (frame.right - 1).toFloat())
        val yTop = (b.top + b.height() * 0.35f)
            .coerceIn(frame.top.toFloat(), (frame.bottom - 1).toFloat())
        val yBottom = (b.top + b.height() * 0.75f)
            .coerceIn(frame.top.toFloat(), (frame.bottom - 1).toFloat())
        val path = Path().apply {
            if (forward) {
                moveTo(x, yBottom); lineTo(x, yTop)
            } else {
                moveTo(x, yTop); lineTo(x, yBottom)
            }
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 250))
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
            handler.postDelayed({ gestureInFlight = false }, 900)
            Log.d(TAG, "gesture list scroll ${if (forward) "down" else "up"}")
        }
        return dispatched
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
                b.width() < frame.width() * 0.4f && !ui.hasClickableWideAncestor(it)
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

    private fun stateText(): String = when (state) {
        State.START -> "正在启动导入"
        State.PICK_TARGET -> "正在选择目标文件夹：${targetPath.joinToString("/")}"
        State.LIB_PREP -> "正在检查库文件夹"
        State.LIB_CREATE -> "正在创建文件夹：$createName"
        State.LIB_AFTER_CREATE -> "文件夹已提交，返回列表"
        State.WAIT_IMPORT -> "等待导入确认（第 ${gpxIndex + 1}/${gpxPaths.size} 个文件）"
        State.DONE -> "无障碍流程结束"
    }

    private fun announceState() {
        if (state == announcedState) return
        announcedState = state
        announce(stateText())
        refreshProgress(force = true)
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

    /** Stop button on the progress pill: halt the state machine, send no further
     *  files. A GPX already handed to Locus may still open its native import
     *  dialog; the user cancels it there. */
    private fun requestStop() {
        if (!configured) return
        Log.i(TAG, "user stop at $state (file ${gpxIndex + 1}/${gpxPaths.size})")
        configured = false
        state = State.DONE
        progressOverlay?.stop("已处理 $gpxIndex/${gpxPaths.size} 个文件")
    }

    private fun fail(message: String) {
        Log.w(TAG, "failed: $message")
        // Timeout messages already carry 停在 $state; add it to every other path.
        val withState = if (message.contains("停在")) message else "$message（停在 $state）"
        progressOverlay?.finish(success = false, message = withState)
        state = State.DONE
        configured = false
    }

    /** Pill content: small action label + prominent target name (new_design.md). */
    private fun overlayDetail(): Triple<String, String, String?> = when (state) {
        State.START -> Triple("正在启动导入", parentFolder, "文件夹 0/$folderCount")
        State.LIB_PREP -> Triple(
            "正在检查库文件夹",
            targetPath.getOrNull(libPrepLevel) ?: targetPath.lastOrNull() ?: parentFolder,
            "文件夹 ${foldersDone + 1}/$folderCount",
        )
        State.LIB_CREATE -> Triple(
            "正在创建文件夹",
            createName,
            "文件夹 ${foldersDone + 1}/$folderCount",
        )
        State.LIB_AFTER_CREATE -> Triple(
            "正在保存文件夹",
            createName,
            "文件夹 ${foldersDone + 1}/$folderCount",
        )
        State.PICK_TARGET -> Triple(
            "正在选择目标文件夹",
            targetPath.lastOrNull() ?: parentFolder,
            "文件 ${gpxIndex + 1}/${gpxPaths.size}",
        )
        State.WAIT_IMPORT -> Triple(
            if (autoConfirmEnabled()) "自动确认中…" else "等你点「导入」",
            gpxPath.substringAfterLast('/').removeSuffix(".gpx"),
            "文件 ${gpxIndex + 1}/${gpxPaths.size}",
        )
        State.DONE -> Triple("流程结束", "", null)
    }

    /** All distinct target folder paths to pre-create; the queue holds the tail. */
    private val folderCount: Int
        get() = maxOf(1, targetFolders.distinctBy { it.joinToString("/") }.size)

    private fun refreshProgress(force: Boolean = false) {
        if (state == State.DONE) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastProgressRefreshAt < 500) return
        lastProgressRefreshAt = now
        var overlay = progressOverlay
        if (overlay == null) {
            overlay = ImportProgressOverlay(this, onStop = ::requestStop)
            progressOverlay = overlay
        }
        overlay.setVisible(locusInFront())
        // The IME often opens without a TYPE_WINDOW_STATE_CHANGED event, so the
        // event path alone leaves the pill under the keyboard. Re-check here each tick.
        overlay.setImeTop(imeHeight())
        val (action, target, badge) = overlayDetail()
        // Bar counts completed work only, time-weighted: folder prep is fast, a file
        // import is slow (manual confirm), so a file costs FILE_TICKS folder ticks.
        // Keeps one continuous bar across the folder-prep -> import phase boundary.
        val currentStep = foldersDone * FOLDER_TICKS + gpxIndex * FILE_TICKS
        val totalSteps = folderCount * FOLDER_TICKS + gpxPaths.size * FILE_TICKS
        val waitingManual = state == State.WAIT_IMPORT && !autoConfirmEnabled()
        overlay.update(
            if (waitingManual) OverlayProgressStatus.WAITING else OverlayProgressStatus.RUNNING,
            currentStep,
            totalSteps,
            action,
            target,
            badge,
        )
    }

    private val foldersDone: Int
        get() = when (state) {
            // START has not created anything yet; the else branch (folderCount)
            // would show the bar at the whole folder share before work begins.
            State.START -> 0
            State.LIB_PREP, State.LIB_CREATE, State.LIB_AFTER_CREATE ->
                (folderCount - createQueue.size - 1).coerceAtLeast(0)
            else -> folderCount
        }

    private fun autoConfirmEnabled(): Boolean =
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_AUTO_CONFIRM, false) ||
            runCatching {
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

        /** User-facing switch: auto-tap the final import button ("自动确认导入"). */
        const val KEY_AUTO_CONFIRM = "auto_confirm"

        /** Regression-only switch: Settings.Global 1 = tap the final import button automatically. */
        const val SETTING_AUTO_CONFIRM = "locus_helper_auto_confirm"

        private const val TAG = "LocusAutomation"
        private const val TIMEOUT_MS = 120_000L

        /** Manual import confirmation ceiling; the 120s per-file budget does not run
         *  while the user is deciding (AGENTS.md keeps the native confirm step). */
        private const val MANUAL_CONFIRM_TIMEOUT_MS = 600_000L
        /** Overlay bar weights: a file import is worth 4 fast folder creations. */
        private const val FOLDER_TICKS = 1
        private const val FILE_TICKS = 4
        private const val CLICK_COOLDOWN_MS = 750L
        private const val MAX_LIST_SCROLLS = 12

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
        private val SORT_LABELS = listOf("排序方式", "Sort by", "Sorting")
        /** Sort popup options (Locus 4.37.1.1); also identifies the spinner field on the form. */
        private val SORT_FIELD_VALUES = listOf(
            "距离", "Distance", "名称", "Name", "创建时间", "Date created",
            "更新时间", "Date modified", "轨迹", "Track", "地理寻宝", "Geocache",
        )
        private val SORT_DISTANCE_LABELS = listOf("距离", "Distance")
        private val CLOUD_TIP_LABELS = listOf("好的，知道了", "Got it")
        private val ROOT_FOLDER_LABELS = listOf("根文件夹", "Root folder")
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
