package com.example.locushelper

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import locus.api.android.utils.LocusUtils
import java.io.File
import java.util.Locale

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MainScreen()
                }
            }
        }
    }

    @Composable
    private fun MainScreen() {
        var status by remember { mutableStateOf("Set folder names, select files, enable Accessibility, then start import.") }
        var parentFolder by remember { mutableStateOf("Locus Helper") }
        var routeFolder by remember { mutableStateOf("LocusHelperTest") }
        var selectedFiles by remember { mutableStateOf<List<Pair<Uri, String>>>(emptyList()) }
        val context = LocalContext.current

        val filePicker = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments(),
        ) { uris ->
            selectedFiles = uris.map { it to describeFile(context, it) }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = status, fontSize = 16.sp)
            OutlinedTextField(
                value = parentFolder,
                onValueChange = { parentFolder = it },
                label = { Text("Parent folder") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = routeFolder,
                onValueChange = { routeFolder = it },
                label = { Text("Route folder") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                    Text("Select GPX files")
                }
                OutlinedButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) {
                    Text("Enable Accessibility")
                }
            }
            if (selectedFiles.isNotEmpty()) {
                Text(text = "${selectedFiles.size} file(s) selected:", fontSize = 14.sp)
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(selectedFiles, key = { it.first }) { (_, label) ->
                        Text(
                            text = label,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                        )
                    }
                }
            }
            Button(
                onClick = { status = startAutomation(context, parentFolder, routeFolder) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Create folder and import GPX")
            }
        }
    }

    private fun startAutomation(context: Context, parentFolderName: String, routeFolderName: String): String {
        val locus = LocusUtils.getActiveVersion(context)
        if (locus == null) return "Locus Map was not found"
        if (!isAutomationEnabled(context)) {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return "Enable Accessibility for Locus Helper first."
        }

        val gpx = File(context.cacheDir, "locus-helper-poc.gpx").apply { writeText(TEST_GPX) }
        context.getSharedPreferences(LocusAutomationService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(LocusAutomationService.EXTRA_PARENT_FOLDER, parentFolderName.trim())
            .putString(LocusAutomationService.EXTRA_ROUTE_FOLDER, routeFolderName.trim())
            .putString(LocusAutomationService.EXTRA_GPX_PATH, gpx.absolutePath)
            .putBoolean(LocusAutomationService.KEY_PENDING, true)
            .apply()
        val locusIntent = context.packageManager.getLaunchIntentForPackage(locus.packageName)
            ?: return "Locus Map could not be opened"
        Toast.makeText(context, "已启动无障碍流程，等待 Locus", Toast.LENGTH_SHORT).show()
        context.startActivity(locusIntent)
        return "Automation started. Locus will ask for final import confirmation."
    }

    private fun describeFile(context: Context, uri: Uri): String {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0) ?: uri.lastPathSegment ?: "unknown"
                val size = cursor.getLong(1)
                return "$name (${formatSize(size)})"
            }
        }
        return uri.lastPathSegment ?: "unknown"
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1 shl 20 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1 shl 10 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun isAutomationEnabled(context: Context): Boolean {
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
