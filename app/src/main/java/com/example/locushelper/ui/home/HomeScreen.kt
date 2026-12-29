package com.example.locushelper.ui.home

import android.content.Context
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.locushelper.LocusAutomationService
import com.example.locushelper.data.GpxImportPreparer.FileStatus
import com.example.locushelper.data.GpxImportPreparer.PreparedFile
import com.example.locushelper.ui.components.DockedBottomBar
import com.example.locushelper.ui.components.FileFormatBadge
import com.example.locushelper.ui.components.LocusPrimaryButton
import com.example.locushelper.ui.components.MetaChip
import com.example.locushelper.ui.review.ImportViewModel
import com.example.locushelper.ui.theme.LocusTheme

/** Home: pick files, show parse results, hand over to the review screen. */
@Composable
fun HomeScreen(
    viewModel: ImportViewModel,
    onStartReview: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> viewModel.onFilesSelected(uris) }

    val hasFiles = state.files.isNotEmpty() || state.preparing

    Scaffold(
        containerColor = LocusTheme.colors.canvas,
        bottomBar = {
            if (hasFiles) {
                DockedBottomBar {
                    LocusPrimaryButton(
                        text = if (state.preparing) "解析中…" else "开始整理（${state.files.size} 个文件）",
                        enabled = state.hasParsedFiles && !state.preparing,
                        onClick = onStartReview,
                        trailingIcon = Icons.AutoMirrored.Rounded.ArrowForward,
                    )
                }
            }
        },
    ) { padding ->
        if (!hasFiles) {
            HomeEmptyState(
                onPickFiles = { filePicker.launch(arrayOf("*/*")) },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        } else {
            FileListContent(
                viewModel = viewModel,
                onPickFiles = { filePicker.launch(arrayOf("*/*")) },
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        }
    }
}

/** Landing state before any file is picked: topo-rings anchor, 3-step flow, pick button. */
@Composable
private fun HomeEmptyState(
    onPickFiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocusTheme.colors
    val primary = MaterialTheme.colorScheme.primary

    Column(
        modifier = modifier.padding(horizontal = 24.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Route,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column {
                Text(
                    text = "Locus Helper",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                )
                Text(
                    text = "离线轨迹整理与批量导入工具",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textTertiary,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Box(
            modifier = Modifier
                .size(196.dp)
                .align(Alignment.CenterHorizontally),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                drawCircle(
                    color = primary.copy(alpha = 0.14f),
                    radius = size.minDimension * 0.48f,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash),
                )
                drawCircle(
                    color = primary.copy(alpha = 0.06f),
                    radius = size.minDimension * 0.36f,
                    center = center,
                )
                drawCircle(
                    color = primary.copy(alpha = 0.12f),
                    radius = size.minDimension * 0.36f,
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
                drawCircle(
                    color = primary.copy(alpha = 0.55f),
                    radius = 4.dp.toPx(),
                    center = Offset(size.width * 0.78f, size.height * 0.24f),
                )
                drawCircle(
                    color = primary.copy(alpha = 0.30f),
                    radius = 3.dp.toPx(),
                    center = Offset(size.width * 0.18f, size.height * 0.68f),
                )
            }
            Surface(
                modifier = Modifier.size(72.dp),
                shape = CircleShape,
                color = colors.card,
                shadowElevation = 6.dp,
                border = BorderStroke(1.dp, colors.border),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = null,
                        tint = primary,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            text = "从选择文件开始",
            style = MaterialTheme.typography.headlineSmall,
            color = colors.textPrimary,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "将本地轨迹文件自动整理成路线分组，\n一键批量导入至 Locus Map",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )

        Spacer(Modifier.height(18.dp))

        Row(
            modifier = Modifier.align(Alignment.CenterHorizontally),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("GPX", "KML", "KMZ").forEach { format ->
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.border),
                ) {
                    Text(
                        text = format,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(28.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = colors.card,
            border = BorderStroke(1.dp, colors.border),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                WorkflowStep(index = "1", label = "选择轨迹")
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(16.dp),
                )
                WorkflowStep(index = "2", label = "整理分组")
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = colors.textTertiary,
                    modifier = Modifier.size(16.dp),
                )
                WorkflowStep(index = "3", label = "导入 Locus")
            }
        }

        Spacer(Modifier.weight(1.2f))

        LocusPrimaryButton(
            text = "选择轨迹文件",
            onClick = onPickFiles,
            leadingIcon = Icons.Rounded.Add,
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(bottom = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.VerifiedUser,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "全程本地离线处理，绝不修改原文件",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
private fun WorkflowStep(index: String, label: String) {
    val colors = LocusTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(colors.primarySoft),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = index,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textPrimary,
        )
    }
}

/** File list page: header + add button, file cards, collapsible import settings. */
@Composable
private fun FileListContent(
    viewModel: ImportViewModel,
    onPickFiles: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences(LocusAutomationService.PREFS_NAME, Context.MODE_PRIVATE)
    }
    var autoConfirm by remember {
        mutableStateOf(prefs.getBoolean(LocusAutomationService.KEY_AUTO_CONFIRM, false))
    }
    val accessibilityEnabled = remember {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: ""
        enabled.contains(context.packageName)
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "Locus Helper",
                        style = MaterialTheme.typography.headlineSmall,
                        color = LocusTheme.colors.textPrimary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${state.okFileCount} / ${state.files.size} 个文件已就绪",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocusTheme.colors.textSecondary,
                    )
                }
                FilledTonalButton(
                    onClick = onPickFiles,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = LocusTheme.colors.primarySoft,
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "添加文件",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        if (state.preparing) {
            item(key = "preparing") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text("正在解析第 ${state.files.size + 1} 个文件…")
                }
            }
        }

        items(state.files, key = { it.uri }) { file ->
            FileCard(
                file = file,
                onRemove = { viewModel.removeFile(file.uri) },
            )
        }

        item(key = "settings") {
            Spacer(Modifier.height(4.dp))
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
    }
}

@Composable
private fun FileCard(
    file: PreparedFile,
    onRemove: () -> Unit,
) {
    val colors = LocusTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.card,
        border = BorderStroke(1.dp, colors.border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FileFormatBadge(
                extension = file.displayName.substringAfterLast('.', ""),
            )

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = file.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 6.dp),
                    )
                    IconButton(
                        onClick = onRemove,
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "移除文件",
                            tint = colors.textTertiary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                when (val status = file.status) {
                    is FileStatus.Parsed -> Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MetaChip(
                            text = "${status.objectCount} 个地理对象",
                            icon = Icons.Rounded.Layers,
                        )
                    }
                    is FileStatus.Empty -> Text(
                        "没有地理对象，已跳过",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textTertiary,
                    )
                    is FileStatus.Failed -> Text(
                        "解析失败：${status.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.dangerFg,
                    )
                }
            }
        }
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
    var expanded by remember { mutableStateOf(true) }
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
                Text(
                    text = "导入设置",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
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
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
