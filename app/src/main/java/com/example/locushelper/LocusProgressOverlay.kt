package com.example.locushelper

import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Floating progress pill shown over Locus while the import automation runs. Uses
 * TYPE_ACCESSIBILITY_OVERLAY, so no SYSTEM_ALERT_WINDOW permission is needed; the
 * service removes it when the run ends. Colors mirror the fixed alpine-teal palette
 * in ui/theme/Color.kt (the design uses no dynamic color), light and dark variants.
 */
class LocusProgressOverlay(private val context: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val dark = (context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private var added = false

    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(7), dp(12), dp(7))
    }
    private val chip = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        fontFeatureSettings = "tnum"
        setPadding(dp(7), dp(2), dp(7), dp(2))
    }
    private val message = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        maxLines = 1
        maxWidth = dp(260)
    }

    init {
        pill.addView(chip)
        pill.addView(message, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(8) })
        applyRunningColors()
    }

    fun update(index: Int, count: Int, elapsedSec: Int, text: String) {
        // A previous run's finish() may have left the pill in a terminal style.
        handler.removeCallbacks(hideRunnable)
        chip.visibility = android.view.View.VISIBLE
        applyRunningColors()
        chip.text = "$index/$count"
        message.text = text
        chip.contentDescription = "第 $index 个，共 $count 个，已用 ${elapsedSec}s"
        show()
    }

    /** Final state: recolor to success/warning, then remove after a short readout. */
    fun finish(text: String, success: Boolean) {
        handler.removeCallbacks(hideRunnable)
        chip.visibility = android.view.View.GONE
        message.text = text
        pill.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (success) successBg else warningBg)
            setStroke(dp(1), if (success) successFg else warningFg)
        }
        message.setTextColor(if (success) successFg else warningFg)
        show()
        handler.postDelayed(hideRunnable, 3000)
    }

    fun hideNow() {
        handler.removeCallbacks(hideRunnable)
        remove()
    }

    private val hideRunnable = Runnable { remove() }

    private fun show() {
        if (added) return
        runCatching { windowManager.addView(pill, layoutParams()) }
            .onSuccess { added = true }
    }

    private fun remove() {
        if (!added) return
        runCatching { windowManager.removeView(pill) }
        added = false
    }

    private fun layoutParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = dp(16)
    }

    private fun applyRunningColors() {
        pill.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(card)
            setStroke(dp(1), border)
        }
        chip.background = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            setColor(primarySoft)
        }
        chip.setTextColor(primary)
        message.setTextColor(textPrimary)
    }

    private val card get() = if (dark) 0xFF161E1D.toInt() else 0xFFFFFFFF.toInt()
    private val border get() = if (dark) 0xFF263331.toInt() else 0xFFE3E9E8.toInt()
    private val primarySoft get() = if (dark) 0xFF173630.toInt() else 0xFFE4F3F0.toInt()
    private val primary get() = if (dark) 0xFF4ABFA9.toInt() else 0xFF0B6B5F.toInt()
    private val textPrimary get() = if (dark) 0xFFEBF2F1.toInt() else 0xFF111918.toInt()
    private val successBg get() = if (dark) 0xFF122B1C.toInt() else 0xFFE7F6EC.toInt()
    private val successFg get() = if (dark) 0xFF4ADE80.toInt() else 0xFF166534.toInt()
    private val warningBg get() = if (dark) 0xFF2E2212.toInt() else 0xFFFFF5E5.toInt()
    private val warningFg get() = if (dark) 0xFFFBBF24.toInt() else 0xFFA65200.toInt()

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
