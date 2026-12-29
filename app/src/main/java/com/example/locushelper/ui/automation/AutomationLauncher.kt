package com.example.locushelper.ui.automation

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import com.example.locushelper.LocusAutomationService
import com.example.locushelper.data.export.GroupExporter
import locus.api.android.utils.LocusUtils

/** Hands the confirmed, exported groups over to the accessibility import flow. */
object AutomationLauncher {

    fun launch(context: Context, entries: List<GroupExporter.ExportEntry>): String {
        val locus = LocusUtils.getActiveVersion(context)
            ?: return "未找到 Locus Map"
        if (entries.isEmpty()) return "没有可导入的分组"
        if (!isAutomationEnabled(context)) {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return "请先启用 Locus Helper 的无障碍服务"
        }
        context.getSharedPreferences(LocusAutomationService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            // Per-file target folder path ("路线名/子文件夹"); the service consumes
            // this in file order. '/' cannot appear inside a sanitized folder name.
            .putString(
                LocusAutomationService.EXTRA_ROUTE_FOLDERS,
                entries.joinToString("\n") { it.targetFolderPath.joinToString("/") },
            )
            .putString(
                LocusAutomationService.EXTRA_ROUTE_FOLDER,
                entries.first().targetFolderPath.joinToString("/"),
            )
            .putString(
                LocusAutomationService.EXTRA_GPX_PATHS,
                entries.joinToString("\n") { it.file.absolutePath },
            )
            .putBoolean(LocusAutomationService.KEY_PENDING, true)
            .apply()
        val locusIntent = context.packageManager.getLaunchIntentForPackage(locus.packageName)
            ?: return "无法打开 Locus Map"
        context.startActivity(locusIntent)
        return "已启动无障碍流程，Locus 将停留在最终导入确认"
    }

    fun isAutomationEnabled(context: Context): Boolean {
        val expected = ComponentName(context, LocusAutomationService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        if (enabled.split(':').any { it.equals(expected, ignoreCase = true) }) return true
        // Fallback: FEEDBACK_ALL_MASK is 0b1111 and excludes FEEDBACK_GENERIC, which is the
        // feedback type this service declares, so filter with the matching bit instead.
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_GENERIC)
            .any { it.resolveInfo.serviceInfo.packageName == context.packageName }
    }
}
