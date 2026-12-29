package com.example.locushelper.ui.review

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.ui.automation.AutomationLauncher
import java.io.File

/**
 * Review: per-group cards (select / rename / move points), the unassigned pool, and
 * the confirm bar that exports each selected group as an independent GPX and hands
 * the file → route-folder mapping to the accessibility import flow (AGENTS.md §4/§5).
 */
@Composable
fun ReviewScreen(
    viewModel: ImportViewModel,
    onBack: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    var launchStatus by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<ReviewState.GroupUi?>(null) }
    var assignTarget by remember { mutableStateOf<GeoObject.Waypoint?>(null) }

    LaunchedEffect(state.exported, state.exportErrors) {
        when {
            state.exportErrors.isNotEmpty() ->
                launchStatus = "导出异常：${state.exportErrors.first()}"
            state.exported.isNotEmpty() ->
                launchStatus = AutomationLauncher.launch(context, state.exported)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("整理分组") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        bottomBar = {
            ElevatedCard(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "已选 ${state.review.selectedGroups.size} / ${state.review.groups.size} 组",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.review.allSelected) {
                            TextButton(onClick = viewModel::deselectAllGroups) { Text("取消全选") }
                        } else {
                            TextButton(onClick = viewModel::selectAllGroups) { Text("全选") }
                        }
                    }
                    launchStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = { viewModel.confirmSelection(File(context.cacheDir, "groups")) },
                        enabled = state.review.selectedGroups.isNotEmpty() &&
                            !state.exporting && state.hasParsedFiles,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.exporting) "正在导出…" else "确认分组并导入 Locus")
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "导出目标",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            item {
                OutlinedTextField(
                    value = state.parentFolder,
                    onValueChange = viewModel::setParentFolder,
                    singleLine = true,
                    label = { Text("父文件夹名称") },
                    supportingText = { Text("所有路线的文件夹都会建在它下面") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Text(
                    "路线分组",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(state.review.groups, key = { it.id }) { group ->
                GroupCard(
                    group = group,
                    onToggle = { viewModel.toggleGroup(group.id) },
                    onRename = { renameTarget = group },
                    onUnassign = { viewModel.unassignPoint(group.id, it) },
                )
            }
            if (state.review.unassigned.isNotEmpty()) {
                item {
                    Text(
                        "未分配地点 (${state.review.unassigned.size})",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(state.review.unassigned, key = { it.point.name ?: it.point.toString() }) { wp ->
                    UnassignedCard(wp = wp, onAssign = { assignTarget = wp })
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }

    renameTarget?.let { group ->
        RenameDialog(
            initial = group.name,
            onDismiss = { renameTarget = null },
            onConfirm = { viewModel.renameGroup(group.id, it); renameTarget = null },
        )
    }
    assignTarget?.let { wp ->
        AssignDialog(
            waypoint = wp,
            groups = state.review.groups,
            onDismiss = { assignTarget = null },
            onConfirm = { viewModel.assignPoint(it, wp); assignTarget = null },
        )
    }
}

@Composable
private fun GroupCard(
    group: ReviewState.GroupUi,
    onToggle: () -> Unit,
    onRename: () -> Unit,
    onUnassign: (GeoObject.Waypoint) -> Unit,
) {
    var expanded by remember(group.id) { mutableStateOf(group.points.size <= 5) }
    Card(
        onClick = onToggle,
        colors = CardDefaults.cardColors(
            containerColor = if (group.selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
            },
        ),
        border = if (group.selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = group.selected, onCheckedChange = { onToggle() })
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        group.name.ifBlank { "未命名路线" },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        listOfNotNull(
                            group.sourceName,
                            "${group.lineCount} 条线",
                            "${group.points.size} 个地点",
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRename) {
                    Icon(Icons.Default.Edit, contentDescription = "重命名")
                }
            }
            if (group.folderPath.isNotEmpty()) {
                Text(
                    group.folderPath.joinToString(" / "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (group.points.isNotEmpty()) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起地点" else "展开地点 (${group.points.size})")
                }
                if (expanded) {
                    group.points.forEach { wp ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                wp.name ?: "未命名地点",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { onUnassign(wp) }) {
                                Icon(Icons.Default.Close, contentDescription = "移出分组")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnassignedCard(wp: GeoObject.Waypoint, onAssign: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(wp.name ?: "未命名地点", style = MaterialTheme.typography.bodyMedium)
                if (wp.folderPath.isNotEmpty()) {
                    Text(
                        wp.folderPath.joinToString(" / "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = onAssign) { Text("分配到…") }
        }
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名分组") },
        text = {
            OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true)
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun AssignDialog(
    waypoint: GeoObject.Waypoint,
    groups: List<ReviewState.GroupUi>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("「${waypoint.name ?: "未命名地点"}」分配到") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                groups.forEach { group ->
                    TextButton(onClick = { onConfirm(group.id) }, modifier = Modifier.fillMaxWidth()) {
                        Text(group.name.ifBlank { "未命名路线" })
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
