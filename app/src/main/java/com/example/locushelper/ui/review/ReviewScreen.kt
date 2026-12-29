package com.example.locushelper.ui.review

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.ui.automation.AutomationLauncher
import com.example.locushelper.ui.components.DockedBottomBar
import com.example.locushelper.ui.components.LocusPrimaryButton
import com.example.locushelper.ui.components.MetaChip
import com.example.locushelper.ui.theme.LocusTheme
import java.io.File

/**
 * Review: per-group cards (select / rename / move points), the unassigned pool, and
 * the confirm bar that exports each selected group as an independent GPX and hands
 * the file → route-folder mapping to the accessibility import flow (AGENTS.md §4/§5).
 */
@OptIn(ExperimentalMaterial3Api::class)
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
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = LocusTheme.colors.canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "整理分组",
                        style = MaterialTheme.typography.titleLarge,
                        color = LocusTheme.colors.textPrimary,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = LocusTheme.colors.textPrimary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = LocusTheme.colors.canvas,
                ),
            )
        },
        bottomBar = {
            DockedBottomBar {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "已选 ${state.review.selectedGroups.size} / ${state.review.groups.size} 组",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocusTheme.colors.textSecondary,
                    )
                    TextButton(
                        onClick = if (state.review.allSelected) viewModel::deselectAllGroups
                        else viewModel::selectAllGroups,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (state.review.allSelected) "取消全选" else "全选",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                launchStatus?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = LocusTheme.colors.textSecondary,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                LocusPrimaryButton(
                    text = if (state.exporting) "正在导出…" else "确认分组并导入 Locus",
                    enabled = state.review.selectedGroups.isNotEmpty() &&
                        !state.exporting && state.hasParsedFiles,
                    onClick = { viewModel.confirmSelection(File(context.cacheDir, "groups")) },
                    leadingIcon = Icons.Rounded.IosShare,
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "export_target") {
                ExportTargetCard(
                    folderName = state.parentFolder,
                    onFolderNameChange = viewModel::setParentFolder,
                )
            }

            item(key = "group_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, start = 2.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "路线分组",
                        style = MaterialTheme.typography.titleMedium,
                        color = LocusTheme.colors.textPrimary,
                    )
                    Text(
                        text = "共 ${state.review.groups.size} 组",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocusTheme.colors.textTertiary,
                    )
                }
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
                item(key = "unassigned_header") {
                    Text(
                        text = "未分配地点 (${state.review.unassigned.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = LocusTheme.colors.textPrimary,
                        modifier = Modifier.padding(top = 6.dp, start = 2.dp),
                    )
                }
                items(state.review.unassigned, key = { it.point.name ?: it.point.toString() }) { wp ->
                    UnassignedCard(wp = wp, onAssign = { assignTarget = wp })
                }
            }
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

/** Parent folder input; all route subfolders are created under it. */
@Composable
private fun ExportTargetCard(
    folderName: String,
    onFolderNameChange: (String) -> Unit,
) {
    val colors = LocusTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.border),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "导出目标",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = folderName,
                onValueChange = onFolderNameChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("输入父文件夹名称") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = {
                    if (folderName.isNotEmpty()) {
                        IconButton(onClick = { onFolderNameChange("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Cancel,
                                contentDescription = "清空",
                                tint = colors.textTertiary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.canvas,
                    unfocusedContainerColor = colors.canvas,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = colors.border,
                ),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "所有路线子文件夹都会创建在该父文件夹下",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
private fun GroupCard(
    group: ReviewState.GroupUi,
    onToggle: () -> Unit,
    onRename: () -> Unit,
    onUnassign: (GeoObject.Waypoint) -> Unit,
) {
    val colors = LocusTheme.colors
    var expanded by remember(group.id) { mutableStateOf(group.points.size <= 5) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "waypoints_arrow",
    )

    val bg = if (group.selected) colors.cardSelected else colors.card
    val borderColor = if (group.selected) colors.borderSelected else colors.border
    val borderWidth = if (group.selected) 1.5.dp else 1.dp

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = bg,
        border = BorderStroke(borderWidth, borderColor),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(start = 10.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Checkbox(
                    checked = group.selected,
                    onCheckedChange = { onToggle() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = MaterialTheme.colorScheme.primary,
                        checkmarkColor = MaterialTheme.colorScheme.onPrimary,
                        uncheckedColor = colors.textTertiary,
                    ),
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 6.dp, end = 6.dp),
                ) {
                    Text(
                        text = group.name.ifBlank { "未命名路线" },
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (group.folderPath.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = group.folderPath.joinToString(" / "),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(10.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MetaChip(
                            text = "${group.lineCount} 条轨迹",
                            icon = Icons.Rounded.Route,
                            containerColor = if (group.selected) colors.primarySoft
                            else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (group.selected) MaterialTheme.colorScheme.primary
                            else colors.textSecondary,
                        )
                        MetaChip(
                            text = "${group.points.size} 个地点",
                            icon = Icons.Rounded.Place,
                            containerColor = if (group.selected) colors.primarySoft
                            else MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = if (group.selected) MaterialTheme.colorScheme.primary
                            else colors.textSecondary,
                        )
                    }
                }

                IconButton(
                    onClick = onRename,
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (group.selected) colors.primarySoft.copy(alpha = 0.7f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                        ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "重命名分组",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            if (group.points.isNotEmpty()) {
                HorizontalDivider(
                    color = if (group.selected) colors.borderSelected.copy(alpha = 0.14f)
                    else colors.divider,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (expanded) "收起地点 (${group.points.size})"
                        else "展开地点 (${group.points.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(arrowRotation),
                    )
                }

                AnimatedVisibility(visible = expanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        group.points.forEach { wp ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
                                )
                                Text(
                                    text = wp.name ?: "未命名地点",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { onUnassign(wp) },
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "移出分组",
                                        tint = colors.textTertiary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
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
    val colors = LocusTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.border),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    wp.name ?: "未命名地点",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                )
                if (wp.folderPath.isNotEmpty()) {
                    Text(
                        wp.folderPath.joinToString(" / "),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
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
