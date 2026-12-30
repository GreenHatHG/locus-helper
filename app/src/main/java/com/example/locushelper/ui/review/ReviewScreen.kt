package com.example.locushelper.ui.review

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.TrendingDown
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.locushelper.LocusAutomationService
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.ui.automation.AutomationLauncher
import com.example.locushelper.ui.components.DockedBottomBar
import com.example.locushelper.ui.components.LocusPrimaryButton
import com.example.locushelper.ui.theme.LocusTheme
import java.io.File
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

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
    var showA11yWarning by remember { mutableStateOf(false) }
    val prefs = remember {
        context.getSharedPreferences(LocusAutomationService.PREFS_NAME, Context.MODE_PRIVATE)
    }
    var autoConfirm by remember {
        mutableStateOf(prefs.getBoolean(LocusAutomationService.KEY_AUTO_CONFIRM, false))
    }
    // Recompute on every resume: returning from the accessibility settings only
    // resumes this screen, and a plain remember{} would keep the stale value.
    var accessibilityEnabled by remember { mutableStateOf(AutomationLauncher.isAutomationEnabled(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityEnabled = AutomationLauncher.isAutomationEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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
                        style = MaterialTheme.typography.titleSmall,
                        color = LocusTheme.colors.textPrimary,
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
                    onClick = {
                        if (accessibilityEnabled) {
                            viewModel.confirmSelection(File(context.cacheDir, "groups"))
                        } else {
                            showA11yWarning = true
                        }
                    },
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

            item(key = "import_settings") {
                ImportSettingsCard(
                    autoConfirmEnabled = autoConfirm,
                    accessibilityServiceEnabled = accessibilityEnabled,
                    onAutoConfirmChange = {
                        autoConfirm = it
                        prefs.edit()
                            .putBoolean(LocusAutomationService.KEY_AUTO_CONFIRM, it)
                            .apply()
                    },
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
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

    if (showA11yWarning) {
        AlertDialog(
            onDismissRequest = { showA11yWarning = false },
            title = { Text("无障碍服务未开启") },
            text = {
                Text("自动导入需要无障碍权限来创建 Locus 文件夹并选择目标位置。是否前往开启？")
            },
            confirmButton = {
                TextButton(onClick = {
                    showA11yWarning = false
                    onOpenAccessibilitySettings()
                }) { Text("去开启") }
            },
            dismissButton = {
                TextButton(onClick = { showA11yWarning = false }) { Text("取消") }
            },
        )
    }
}

/** Collapsible import settings: auto-confirm switch + accessibility permission status row. */
@Composable
private fun ImportSettingsCard(
    autoConfirmEnabled: Boolean,
    accessibilityServiceEnabled: Boolean,
    onAutoConfirmChange: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val colors = LocusTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "settings_arrow",
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.border),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "导入设置",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (accessibilityServiceEnabled) "无障碍服务已开启" else "无障碍服务未开启",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (accessibilityServiceEnabled) colors.successFg else colors.warningFg,
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起导入设置" else "展开导入设置",
                    tint = colors.textTertiary,
                    modifier = Modifier.rotate(arrowRotation),
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = colors.divider)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAutoConfirmChange(!autoConfirmEnabled) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "自动确认导入",
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "开启后自动点击 Locus 的导入确认按钮，无需手动逐个确认",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Switch(
                            checked = autoConfirmEnabled,
                            onCheckedChange = onAutoConfirmChange,
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = colors.divider,
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenAccessibilitySettings)
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (accessibilityServiceEnabled) colors.successFg else colors.warningFg
                                ),
                        )
                        Text(
                            text = "无障碍服务权限",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (accessibilityServiceEnabled) colors.successBg else colors.warningBg,
                        ) {
                            Text(
                                text = if (accessibilityServiceEnabled) "已开启" else "去开启",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (accessibilityServiceEnabled) colors.successFg else colors.warningFg,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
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

    // Gain/loss under 5 m is indistinguishable from GPS noise.
    val elevationGain = group.stats.elevationGainMeters?.takeIf { it >= 5.0 }?.roundToInt()
    val elevationLoss = group.stats.elevationLossMeters?.takeIf { it >= 5.0 }?.roundToInt()
    val hasStats = group.stats.distanceMeters != null ||
        group.stats.durationSeconds != null ||
        elevationGain != null || elevationLoss != null

    // Softer selected state: tinted wash + low-saturation border, so multiple selected
    // cards don't stack up heavy green frames.
    val cardBg by animateColorAsState(
        targetValue = if (group.selected) colors.cardSelected else colors.card,
        label = "card_bg",
    )
    val cardBorder by animateColorAsState(
        targetValue = if (group.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        else colors.border,
        label = "card_border",
    )

    // Whole-card tap toggles selection; inner controls (edit / expand / unassign)
    // consume their own clicks.
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        border = BorderStroke(if (group.selected) 1.25.dp else 1.dp, cardBorder),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Layer 1: compact checkbox + bold title (weight(1f) never collides) + 32dp edit button.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 14.dp, end = 12.dp, top = 14.dp,
                        bottom = if (hasStats) 10.dp else 12.dp,
                    ),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompactSelectionBox(
                    checked = group.selected,
                    modifier = Modifier.padding(top = 2.dp),
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = group.name.ifBlank { "未命名路线" },
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            if (group.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.09f)
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                        .clickable(onClick = onRename),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "重命名分组",
                        tint = if (group.selected) MaterialTheme.colorScheme.primary
                        else colors.textSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            // Layer 2: 2x2 bento metrics (the visual lead).
            if (hasStats) {
                MetricsBentoGrid(
                    distanceMeters = group.stats.distanceMeters,
                    durationSeconds = group.stats.durationSeconds,
                    elevationGain = elevationGain,
                    elevationLoss = elevationLoss,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                )
            }

            // Layer 3: merged bottom bar — counts left, expand toggle right (saves a full row).
            HorizontalDivider(
                color = if (group.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                else colors.divider,
            )
            val hasWaypoints = group.points.isNotEmpty()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (group.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
                        else colors.canvas.copy(alpha = 0.45f)
                    )
                    .then(if (hasWaypoints) Modifier.clickable { expanded = !expanded } else Modifier)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    InlineStatLabel(
                        icon = Icons.Rounded.Route,
                        text = "${group.lineCount} 条轨迹",
                        tint = if (group.selected) MaterialTheme.colorScheme.primary
                        else colors.textSecondary,
                    )
                    InlineStatLabel(
                        icon = Icons.Rounded.Place,
                        text = "${group.points.size} 个地点",
                        tint = if (group.selected) MaterialTheme.colorScheme.primary
                        else colors.textSecondary,
                    )
                }
                if (hasWaypoints) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = if (expanded) "收起" else "展开地点",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold,
                            ),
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
                }
            }

            AnimatedVisibility(visible = expanded && hasWaypoints) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // Consume taps so list-body taps don't bubble up and toggle selection.
                        .clickable(onClick = {})
                        .background(
                            if (group.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.04f)
                            else colors.canvas.copy(alpha = 0.45f)
                        )
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HorizontalDivider(
                        color = if (group.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                        else colors.divider,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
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

/**
 * 2x2 bento grid (new_design.md): distance|duration on row 1, gain|loss on row 2.
 * Each metric gets ~half the card width, so long values like 8小时32分 or +1,472 m
 * never truncate the way they did in the old 4-column strip. Gain/loss use semantic
 * theme colors (success/warning) so intensity is readable at a glance.
 */
@Composable
private fun MetricsBentoGrid(
    distanceMeters: Double?,
    durationSeconds: Long?,
    elevationGain: Int?,
    elevationLoss: Int?,
    modifier: Modifier = Modifier,
) {
    val colors = LocusTheme.colors
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            distanceMeters?.let {
                MetricBentoCell(
                    icon = Icons.Rounded.Straighten,
                    iconTint = MaterialTheme.colorScheme.primary,
                    label = "距离",
                    value = formatMetricDistance(it),
                    modifier = Modifier.weight(1f),
                )
            }
            durationSeconds?.let {
                MetricBentoCell(
                    icon = Icons.Rounded.Schedule,
                    iconTint = colors.textSecondary,
                    label = "耗时",
                    value = formatMetricDuration(it),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            elevationGain?.let {
                MetricBentoCell(
                    icon = Icons.Rounded.TrendingUp,
                    iconTint = colors.successFg,
                    label = "累计爬升",
                    value = formatMetricElevation(it, isAscent = true),
                    valueColor = colors.successFg,
                    modifier = Modifier.weight(1f),
                )
            }
            elevationLoss?.let {
                MetricBentoCell(
                    icon = Icons.Rounded.TrendingDown,
                    iconTint = colors.warningFg,
                    label = "累计下降",
                    value = formatMetricElevation(it, isAscent = false),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MetricBentoCell(
    icon: ImageVector,
    iconTint: Color,
    label: String,
    value: AnnotatedString,
    modifier: Modifier = Modifier,
    valueColor: Color = LocusTheme.colors.textPrimary,
) {
    val colors = LocusTheme.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = colors.canvas,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Tinted circular icon badge.
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(iconTint.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    color = colors.textTertiary,
                    maxLines = 1,
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = value,
                    color = valueColor,
                    style = TextStyle(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum", // tabular digits stay aligned
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// Bold number + muted unit, per new_design.md's unitSpan treatment.
@Composable
private fun formatMetricDistance(meters: Double): AnnotatedString {
    val unit = SpanStyle(fontSize = 11.sp, color = LocusTheme.colors.textSecondary)
    return buildAnnotatedString {
        if (meters < 1000) {
            append("${meters.roundToInt()}")
            withStyle(unit) { append(" m") }
        } else {
            append(String.format(Locale.US, "%.1f", meters / 1000))
            withStyle(unit) { append(" km") }
        }
    }
}

@Composable
private fun formatMetricDuration(seconds: Long): AnnotatedString {
    val unit = SpanStyle(fontSize = 11.sp, color = LocusTheme.colors.textSecondary)
    val totalMinutes = seconds / 60
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return buildAnnotatedString {
        if (totalMinutes < 1) {
            append("<1")
            withStyle(unit) { append(" 分钟") }
        } else if (hours == 0L) {
            append("$minutes")
            withStyle(unit) { append(" 分钟") }
        } else {
            append("$hours")
            withStyle(unit) { append("小时") }
            append("$minutes")
            withStyle(unit) { append("分") }
        }
    }
}

@Composable
private fun formatMetricElevation(meters: Int, isAscent: Boolean): AnnotatedString {
    val unit = SpanStyle(fontSize = 11.sp, color = LocusTheme.colors.textSecondary)
    val formatter = remember { NumberFormat.getIntegerInstance(Locale.US) }
    return buildAnnotatedString {
        append(if (isAscent) "+" else "-")
        append(formatter.format(abs(meters)))
        withStyle(unit) { append(" m") }
    }
}

@Composable
private fun InlineStatLabel(
    icon: ImageVector,
    text: String,
    tint: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
        )
    }
}

@Composable
private fun CompactSelectionBox(
    checked: Boolean,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val bg by animateColorAsState(
        targetValue = if (checked) primary else Color.Transparent,
        label = "check_bg",
    )
    Box(
        modifier = modifier
            .size(21.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(
                width = 1.5.dp,
                color = if (checked) primary
                else LocusTheme.colors.textTertiary.copy(alpha = 0.6f),
                shape = RoundedCornerShape(6.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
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
