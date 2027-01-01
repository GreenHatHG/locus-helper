package com.example.locushelper.ui.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.locushelper.ui.theme.LocusHelperTheme

/** Shared red of the pill's stop button and stopped-state icon. */
private val STOP_COLOR = Color(0xFFEF4444)

enum class OverlayProgressStatus {
    RUNNING,
    /** Paused on the user: manual import confirmation in Locus is required. */
    WAITING,
    COMPLETED,
    WARNING,
    /** Halted from the pill's stop button; no further files are sent. */
    STOPPED,
}

data class OverlayProgressUiState(
    val currentStep: Int,
    val totalSteps: Int,
    val actionLabel: String,
    val targetName: String,
    val status: OverlayProgressStatus = OverlayProgressStatus.RUNNING,
    /** Overrides the default "current/total" badge text; the bar still uses the steps. */
    val badge: String? = null,
)

@Composable
fun ImportProgressPill(
    state: OverlayProgressUiState,
    modifier: Modifier = Modifier,
    onStop: (() -> Unit)? = null,
) {
    val rawProgress = if (state.totalSteps > 0) {
        (state.currentStep.toFloat() / state.totalSteps).coerceIn(0f, 1f)
    } else 0f

    val animatedProgress by animateFloatAsState(
        targetValue = rawProgress,
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "overlay_progress",
    )

    val accentColor by animateColorAsState(
        targetValue = when (state.status) {
            OverlayProgressStatus.RUNNING -> Color(0xFF4ABFA9)
            OverlayProgressStatus.WAITING -> Color(0xFF60A5FA)
            OverlayProgressStatus.COMPLETED -> Color(0xFF4ADE80)
            OverlayProgressStatus.WARNING -> Color(0xFFFBBF24)
            OverlayProgressStatus.STOPPED -> STOP_COLOR
        },
        label = "overlay_accent",
    )

    val displayTarget = state.targetName.trim().trimEnd('/')
    val pillShape = RoundedCornerShape(18.dp)

    Surface(
        // clip explicit: M3 Surface only clips content when shadowElevation > 0,
        // and the 3dp bottom bar would poke past the rounded corners without it.
        modifier = modifier
            .width(320.dp)
            .clip(pillShape),
        shape = pillShape,
        color = Color(0xF0121B1A),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
    ) {
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 14.dp, top = 10.dp, bottom = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                // No badge fallback to step ticks: weighted ticks (e.g. 20/20) would
                // leak through at completion; every RUNNING state sets a real badge.
                state.badge?.let { badgeText ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(accentColor.copy(alpha = 0.18f))
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = badgeText,
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFeatureSettings = "tnum",
                            ),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = state.actionLabel,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = displayTarget.ifEmpty { "准备中…" },
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                when (state.status) {
                    OverlayProgressStatus.RUNNING -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = accentColor,
                            trackColor = Color.White.copy(alpha = 0.14f),
                            strokeWidth = 2.dp,
                        )
                    }
                    OverlayProgressStatus.WAITING -> {
                        Icon(
                            imageVector = Icons.Rounded.TouchApp,
                            contentDescription = "等待确认",
                            tint = accentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    OverlayProgressStatus.COMPLETED -> {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "已完成",
                            tint = accentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    OverlayProgressStatus.WARNING -> {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = "需注意",
                            tint = accentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    OverlayProgressStatus.STOPPED -> {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "已停止",
                            tint = STOP_COLOR,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                // Only shown while the automation is live; touches elsewhere on the
                // pill stay unconsumed and fall through to the window below (Locus).
                if (onStop != null && (state.status == OverlayProgressStatus.RUNNING ||
                    state.status == OverlayProgressStatus.WAITING)
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(STOP_COLOR)
                            .clickable(onClick = onStop)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "停止",
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.White.copy(alpha = 0.10f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                        .clip(CircleShape)
                        .background(accentColor),
                )
            }
        }
    }
}

/**
 * Service-side host that shows [ImportProgressPill] in a TYPE_ACCESSIBILITY_OVERLAY
 * window (no SYSTEM_ALERT_WINDOW permission). Docked above Locus's bottom button bar;
 * touch events pass through. Compose in a service window needs its own lifecycle +
 * saved-state owners, provided by [OverlayLifecycleOwner].
 */
class ImportProgressOverlay(
    private val context: Context,
    private val onStop: (() -> Unit)? = null,
) {

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var added = false
    private var visible = true
    /** finish/stop reached; window events must not resurrect the pill. */
    private var terminal = false
    private var state by mutableStateOf(
        OverlayProgressUiState(0, 0, "准备中", ""),
    )

    fun setVisible(visible: Boolean) {
        if (this.visible == visible) return
        if (visible && terminal) return
        this.visible = visible
        if (visible) {
            show()
        } else {
            remove()
        }
    }

    fun update(
        status: OverlayProgressStatus,
        currentStep: Int,
        totalSteps: Int,
        actionLabel: String,
        targetName: String,
        badge: String? = null,
    ) {
        handler.removeCallbacks(hideRunnable)
        terminal = false
        state = OverlayProgressUiState(currentStep, totalSteps, actionLabel, targetName, status, badge)
        if (visible) show()
    }

    /** Terminal state; auto-hides after a short readout (spec: 1.5s on success). */
    fun finish(success: Boolean, message: String) {
        val total = state.totalSteps
        update(
            if (success) OverlayProgressStatus.COMPLETED else OverlayProgressStatus.WARNING,
            if (success) total else state.currentStep,
            total,
            if (success) "导入完成" else "导入失败",
            message,
        )
        handler.postDelayed(hideRunnable, if (success) 1500L else 5000L)
        terminal = true
    }

    /** User-requested stop: neutral gray readout, then auto-hide. */
    fun stop(message: String) {
        update(
            OverlayProgressStatus.STOPPED,
            state.currentStep,
            state.totalSteps,
            "已停止导入",
            message,
        )
        handler.postDelayed(hideRunnable, 4000L)
        terminal = true
    }

    fun hideNow() {
        handler.removeCallbacks(hideRunnable)
        remove()
    }

    private val hideRunnable = Runnable { remove() }

    private fun show() {
        if (!visible || added) return
        // A destroyed ComposeView can't be resurrected; rebuild it on every re-show.
        if (view == null) {
            val owner = OverlayLifecycleOwner()
            lifecycleOwner = owner
            view = androidx.compose.ui.platform.ComposeView(context).apply {
                owner.onCreate()
                setViewTreeLifecycleOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    LocusHelperTheme {
                        ImportProgressPill(state, onStop = onStop)
                    }
                }
            }
        }
        lifecycleOwner?.resume()
        val v = view ?: return
        runCatching { windowManager.addView(v, layoutParams()) }
            .onSuccess { added = true }
    }

    private fun remove() {
        if (!added) return
        view?.let { runCatching { windowManager.removeView(it) } }
        lifecycleOwner?.destroy()
        view = null
        lifecycleOwner = null
        added = false
    }

    private var view: androidx.compose.ui.platform.ComposeView? = null

    /** Current IME height in px, or null when the keyboard is closed. The IME
     *  window (layer 21) sits above TYPE_ACCESSIBILITY_OVERLAY (layer 20), so a
     *  bottom-anchored pill is covered by the keyboard unless raised. */
    private var imeTop: Int? = null

    fun setImeTop(topFromBottom: Int?) {
        if (imeTop == topFromBottom) return
        imeTop = topFromBottom
        val v = view ?: return
        runCatching { windowManager.updateViewLayout(v, layoutParams()) }
    }

    private fun layoutParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        // Touchable so the stop button works; the rest of the pill must stay
        // non-clickable in Compose, then taps fall through to Locus below.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        // Dock above Locus's bottom button bar + system nav bar; tune 88f~104f as needed.
        y = (96f * context.resources.displayMetrics.density).toInt() +
            // While the IME is up, dock just above the keyboard instead.
            (imeTop?.let { it + (8f * context.resources.displayMetrics.density).toInt() } ?: 0)
    }

    private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner,
        ViewModelStoreOwner {
        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()
        private var resumed = false

        override val lifecycle: Lifecycle get() = lifecycleRegistry
        override val savedStateRegistry get() = savedStateController.savedStateRegistry
        override val viewModelStore get() = store

        fun onCreate() {
            savedStateController.performRestore(null)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        fun resume() {
            if (resumed) return
            resumed = true
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun destroy() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }
}
