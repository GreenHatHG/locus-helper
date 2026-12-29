package com.example.locushelper.ui.home

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.locushelper.LocusAutomationService
import com.example.locushelper.data.GpxImportPreparer.FileStatus
import com.example.locushelper.ui.review.ImportViewModel

/** Home: pick files, show parse results, hand over to the review screen. */
@Composable
fun HomeScreen(
    viewModel: ImportViewModel,
    onStartReview: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(LocusAutomationService.PREFS_NAME, Context.MODE_PRIVATE)
    }
    var autoConfirm by remember {
        mutableStateOf(prefs.getBoolean(LocusAutomationService.KEY_AUTO_CONFIRM, false))
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> viewModel.onFilesSelected(uris) }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { HomeTopBar(scrollBehavior) },
        bottomBar = {
            Button(
                onClick = onStartReview,
                enabled = state.hasParsedFiles && !state.preparing,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            ) {
                Text("开始整理")
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                    Text("选择 GPX / KML / KMZ")
                }
                OutlinedButton(onClick = onOpenAccessibilitySettings) {
                    Text("无障碍设置")
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("自动确认导入", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "开启后 Locus 的导入确认按钮会自动点击，不再手动确认",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = autoConfirm,
                    onCheckedChange = {
                        autoConfirm = it
                        prefs.edit()
                            .putBoolean(LocusAutomationService.KEY_AUTO_CONFIRM, it)
                            .apply()
                    },
                )
            }
            if (state.preparing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.height(20.dp))
                    Text("正在解析第 ${state.files.size + 1} 个文件…")
                }
            } else if (state.files.isNotEmpty()) {
                Text(
                    "${state.okFileCount} / ${state.files.size} 个文件可整理",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(state.files, key = { it.uri }) { file ->
                    FileCard(file)
                }
            }
        }
    }
}

@Composable
private fun HomeTopBar(scrollBehavior: TopAppBarScrollBehavior) {
    LargeTopAppBar(
        title = { Text("Locus Helper") },
        actions = {},
        scrollBehavior = scrollBehavior,
        colors = TopAppBarDefaults.largeTopAppBarColors(
            containerColor = Color.Transparent,
        ),
    )
}

@Composable
private fun FileCard(file: com.example.locushelper.data.GpxImportPreparer.PreparedFile) {
    val colors = CardDefaults.elevatedCardColors()
    Card(
        colors = colors,
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(file.displayName, style = MaterialTheme.typography.titleMedium)
            when (val status = file.status) {
                is FileStatus.Parsed -> {
                    Text(
                        "${status.objectCount} 个地理对象",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (status.warnings.isNotEmpty()) {
                        AssistChip(
                            onClick = {},
                            label = { Text("${status.warnings.size} 条警告") },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Warning, null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                )
                            },
                        )
                    }
                }
                is FileStatus.Empty -> Text(
                    "没有地理对象，已跳过",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                is FileStatus.Failed -> Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.Warning, null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        "解析失败：${status.message}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
