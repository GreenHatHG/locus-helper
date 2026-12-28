package com.example.locushelper

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.locushelper.data.GpxImportPreparer
import com.example.locushelper.data.GpxImportPreparer.FileStatus
import com.example.locushelper.ui.theme.LocusHelperTheme
import kotlinx.coroutines.launch
import dagger.hilt.android.AndroidEntryPoint
import locus.api.android.utils.LocusUtils

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LocusHelperTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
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
        var selectedFiles by remember { mutableStateOf<List<GpxImportPreparer.PreparedFile>>(emptyList()) }
        var preparing by remember { mutableStateOf(false) }
        val context = LocalContext.current
        val preparer = remember { GpxImportPreparer(context) }
        val scope = rememberCoroutineScope()

        val filePicker = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments(),
        ) { uris ->
            preparer.clearStaleImports()
            selectedFiles = emptyList()
            preparing = uris.isNotEmpty()
            scope.launch {
                val results = mutableListOf<GpxImportPreparer.PreparedFile>()
                for (uri in uris) {
                    val result = preparer.prepare(uri)
                    results += result
                    selectedFiles = results.toList()
                }
                preparing = false
            }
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
                    Text("Select GPX/KML files")
                }
                OutlinedButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }) {
                    Text("Enable Accessibility")
                }
            }
            if (selectedFiles.isNotEmpty()) {
                val okCount = selectedFiles.count { !it.isError }
                Text(
                    text = if (preparing) "Parsing ${selectedFiles.size + 1}. file…" else "$okCount / ${selectedFiles.size} file(s) ready:",
                    fontSize = 14.sp,
                )
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(selectedFiles, key = { it.uri }) { file ->
                        Text(
                            text = "${file.displayName} — ${describeStatus(file.status)}",
                            fontSize = 13.sp,
                            modifier = Modifier.padding(start = 8.dp, top = 4.dp),
                        )
                    }
                }
            }
            Button(
                onClick = {
                    status = if (preparing) {
                        "Still parsing files, please wait."
                    } else {
                        val gpxPaths = selectedFiles
                            .mapNotNull { (it.status as? FileStatus.Parsed)?.gpxFile?.absolutePath }
                        startAutomation(context, parentFolder, routeFolder, gpxPaths)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Create folder and import GPX")
            }
        }
    }

    private fun describeStatus(status: FileStatus): String = when (status) {
        is FileStatus.Parsed -> "${status.objectCount} objects" +
            (if (status.warnings.isNotEmpty()) ", ${status.warnings.size} warning(s)" else "")
        is FileStatus.Empty -> "no geographic objects, skipped"
        is FileStatus.Failed -> "FAILED: ${status.message}"
    }

    private fun startAutomation(
        context: Context,
        parentFolderName: String,
        routeFolderName: String,
        gpxPaths: List<String>,
    ): String {
        val locus = LocusUtils.getActiveVersion(context)
        if (locus == null) return "Locus Map was not found"
        if (gpxPaths.isEmpty()) return "No file was parsed successfully."
        if (!isAutomationEnabled(context)) {
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return "Enable Accessibility for Locus Helper first."
        }

        context.getSharedPreferences(LocusAutomationService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(LocusAutomationService.EXTRA_PARENT_FOLDER, parentFolderName.trim())
            .putString(LocusAutomationService.EXTRA_ROUTE_FOLDER, routeFolderName.trim())
            .putString(LocusAutomationService.EXTRA_GPX_PATHS, gpxPaths.joinToString("\n"))
            .putBoolean(LocusAutomationService.KEY_PENDING, true)
            .apply()
        val locusIntent = context.packageManager.getLaunchIntentForPackage(locus.packageName)
            ?: return "Locus Map could not be opened"
        Toast.makeText(context, "已启动无障碍流程，等待 Locus", Toast.LENGTH_SHORT).show()
        context.startActivity(locusIntent)
        return "Automation started. Locus will ask for final import confirmation."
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

}
