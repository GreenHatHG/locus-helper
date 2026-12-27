package com.example.locushelper

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import locus.api.android.ActionFiles
import locus.api.android.utils.LocusUtils
import java.io.File

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var parentFolder: EditText
    private lateinit var routeFolder: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply {
            text = "Set folder names, enable Accessibility, then start import."
            textSize = 18f
            setPadding(32, 32, 32, 16)
        }
        parentFolder = EditText(this).apply {
            hint = "Parent folder"
            setText("Locus Helper")
        }
        routeFolder = EditText(this).apply {
            hint = "Route folder"
            setText("LocusHelperTest")
        }
        val settingsButton = Button(this).apply {
            text = "Enable Accessibility"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val importButton = Button(this).apply {
            text = "Create folder and import GPX"
            setOnClickListener { startAutomation() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(parentFolder)
            addView(routeFolder)
            addView(settingsButton)
            addView(importButton)
        })
    }

    private fun startAutomation() {
        val locus = LocusUtils.getActiveVersion(this)
        if (locus == null) {
            status.text = "Locus Map was not found"
            return
        }
        if (!isAutomationEnabled()) {
            status.text = "Enable Accessibility for Locus Helper first."
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }

        val gpx = File(cacheDir, "locus-helper-poc.gpx").apply { writeText(TEST_GPX) }
        getSharedPreferences(LocusAutomationService.PREFS_NAME, MODE_PRIVATE).edit()
            .putString(LocusAutomationService.EXTRA_PARENT_FOLDER, parentFolder.text.toString().trim())
            .putString(LocusAutomationService.EXTRA_ROUTE_FOLDER, routeFolder.text.toString().trim())
            .putString(LocusAutomationService.EXTRA_GPX_PATH, gpx.absolutePath)
            .putBoolean(LocusAutomationService.KEY_PENDING, true)
            .apply()
        val locusIntent = packageManager.getLaunchIntentForPackage(locus.packageName)
        if (locusIntent == null) {
            status.text = "Locus Map could not be opened"
            return
        }
        Toast.makeText(this, "已启动无障碍流程，等待 Locus", Toast.LENGTH_SHORT).show()
        startActivity(locusIntent)
        status.text = "Automation started. Locus will ask for final import confirmation."
    }

    private fun isAutomationEnabled(): Boolean {
        val expected = ComponentName(this, LocusAutomationService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        if (enabled.split(':').any { it.equals(expected, ignoreCase = true) }) return true
        // Fallback: FEEDBACK_ALL_MASK is 0b1111 and excludes FEEDBACK_GENERIC, which is the
        // feedback type this service declares, so filter with the matching bit instead.
        val manager = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_GENERIC)
            .any { it.resolveInfo.serviceInfo.packageName == packageName }
    }

    private companion object {
        val TEST_GPX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="Locus Helper PoC"
                xmlns="http://www.topografix.com/GPX/1/1">
                <wpt lat="39.9042" lon="116.4074"><ele>43.0</ele><name>PoC waypoint A</name></wpt>
                <wpt lat="39.9052" lon="116.4084"><ele>46.0</ele><name>PoC waypoint B</name></wpt>
                <trk><name>PoC track</name><trkseg>
                    <trkpt lat="39.9042" lon="116.4074"><ele>43.0</ele><time>2024-01-01T08:00:00Z</time></trkpt>
                    <trkpt lat="39.9052" lon="116.4084"><ele>46.0</ele><time>2024-01-01T08:05:00Z</time></trkpt>
                    <trkpt lat="39.9062" lon="116.4094"><ele>49.0</ele><time>2024-01-01T08:10:00Z</time></trkpt>
                </trkseg></trk>
            </gpx>
        """.trimIndent()
    }
}
