package com.example.locushelper.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.locushelper.ui.theme.LocusTheme

/** Amber warning palette for remote-only attachments (new_design.md §3). */
object RouteWarningTokens {
    val Container = Color(0xFFFFF4E5)
    val Border = Color(0xFFF3D4A5)
    val Content = Color(0xFF9A5000)
    val Accent = Color(0xFFC26A00)
    val SubtleText = Color(0xFF7A5630)
}

/**
 * Attachment totals split into local media and remote-only links (new_design.md §1).
 * `total = local + remote` so the summary card reads 38 = 0 + 38 at a glance.
 */
data class AttachmentStats(
    val localCount: Int = 0,
    val remoteCount: Int = 0,
) {
    val totalCount: Int get() = localCount + remoteCount
    val hasRemoteWarning: Boolean get() = remoteCount > 0
    val isAllRemote: Boolean get() = localCount == 0 && remoteCount > 0
}

/**
 * One track row of the remote-attachment breakdown. [color] reuses the map track
 * color so the sheet and the expanded file list stay visually linked.
 *
 * [attachments] carries the SOURCE FILE's stats, not per-track stats: attachments and
 * remote links are collected at file level (new_design.md §1.2 warning), so per-track
 * counts would double-count. Breakdown rows therefore show no per-track numbers; the
 * totals live in the summary card and the file-level warning bar.
 */
data class TrackAttachmentItemUi(
    val id: String,
    val name: String,
    val color: Color,
    val summaryText: String,
    val attachments: AttachmentStats,
)

/**
 * Card-level badge for groups whose source file carries remote media links only.
 * Clicking opens the explanation sheet (new_design.md §3.4).
 */
@Composable
fun RemoteAttachmentBadge(
    remoteLinkCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = if (remoteLinkCount > 0) "$remoteLinkCount 个外链" else "仅外链附件"
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = RouteWarningTokens.Container,
        border = BorderStroke(0.75.dp, RouteWarningTokens.Border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.LinkOff,
                contentDescription = null,
                tint = RouteWarningTokens.Accent,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = label,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                color = RouteWarningTokens.Content,
                maxLines = 1,
            )
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = "查看原因",
                tint = RouteWarningTokens.Accent.copy(alpha = 0.8f),
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/**
 * Section header with a jump anchor: only when there is more than one group and
 * some carry the remote-only warning (new_design.md §3.3).
 */
@Composable
fun GroupSectionHeader(
    totalCount: Int,
    warningGroupCount: Int,
    onJumpToFirstWarning: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "路线分组",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onBackground,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (totalCount > 1 && warningGroupCount > 0) {
                Surface(
                    onClick = onJumpToFirstWarning,
                    shape = CircleShape,
                    color = RouteWarningTokens.Container,
                    border = BorderStroke(0.75.dp, RouteWarningTokens.Border),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LinkOff,
                            contentDescription = null,
                            tint = RouteWarningTokens.Accent,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = "$warningGroupCount 组仅外链",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = RouteWarningTokens.Content,
                        )
                    }
                }
            }
            Text(
                text = "共 $totalCount 组",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** V2 info sheet (new_design.md §1.2): dynamic title, a 3-column summary card,
 *  and a per-track breakdown that reuses the map track colors. [totalStats] carries
 *  the file-level totals; [tracks] only lists which tracks are affected, so file-level
 *  counts are never repeated per track. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun RemoteAttachmentInfoSheet(
    groupTitle: String,
    totalStats: AttachmentStats,
    tracks: List<TrackAttachmentItemUi>,
    onDismiss: () -> Unit,
) {
    val affectedTracks = tracks.filter { it.attachments.hasRemoteWarning }

    val sheetTitle = if (totalStats.isAllRemote) {
        "附件均为远程链接"
    } else {
        "部分附件仅包含远程链接"
    }

    val sheetDesc = if (totalStats.isAllRemote) {
        "以下文件未携带本地图片或视频，导入 Locus 后可能因离线或网络防盗链限制无法显示。轨迹线条和地点标注不受影响，仍可正常导入。"
    } else {
        "其中 ${totalStats.remoteCount} 个附件仅包含远程链接，导入 Locus 后可能无法显示；其余 ${totalStats.localCount} 个本地媒体可正常导入。轨迹与地点不受影响。"
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 顶部图标 + 动态标题
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(RouteWarningTokens.Container),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = null,
                        tint = RouteWarningTokens.Accent,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column {
                    Text(
                        text = sheetTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = groupTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 说明正文
            Text(
                text = sheetDesc,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 22.sp,
            )

            // 3 列统计卡片：中性浅底 + 竖分割线，远程外链用琥珀色强调
            AttachmentSummaryCard(stats = totalStats)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "受影响轨迹明细",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${affectedTracks.size} / ${tracks.size} 条含外链",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 每条轨迹单独列出（数字超限时可滚动）
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp),
                shape = RoundedCornerShape(14.dp),
                color = RouteWarningTokens.Container.copy(alpha = 0.55f),
                border = BorderStroke(0.75.dp, RouteWarningTokens.Border),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    affectedTracks.forEachIndexed { index, track ->
                        TrackAttachmentBreakdownRow(track = track)
                        if (index != affectedTracks.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = RouteWarningTokens.Border.copy(alpha = 0.65f),
                            )
                        }
                    }
                }
            }

            // 明确的底部收尾按钮
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF006B58)),
            ) {
                Text(
                    text = "知道了",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
    }
}

/** Neutral 3-column summary card: 附件总数 / 本地媒体 / 远程外链. */
@Composable
private fun AttachmentSummaryCard(stats: AttachmentStats) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFFF6F7F6), // 干净中性底，不抢琥珀色明细的风头
        border = BorderStroke(0.75.dp, Color(0xFFE6EAE8)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SummaryMetric(
                value = stats.totalCount,
                label = "附件总数",
                valueColor = Color(0xFF1F2925),
                modifier = Modifier.weight(1f),
            )
            VerticalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                thickness = 0.75.dp,
                color = Color(0xFFDDE3E0),
            )
            SummaryMetric(
                value = stats.localCount,
                label = "本地媒体",
                valueColor = if (stats.localCount > 0) Color(0xFF006B58) else Color(0xFF9AA4A0),
                modifier = Modifier.weight(1f),
            )
            VerticalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                thickness = 0.75.dp,
                color = Color(0xFFDDE3E0),
            )
            SummaryMetric(
                value = stats.remoteCount,
                label = "远程外链",
                valueColor = RouteWarningTokens.Accent,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun SummaryMetric(
    value: Int,
    label: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value.toString(),
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = valueColor,
        )
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = Color(0xFF5F6B66),
        )
    }
}

/** Per-track row in the sheet breakdown. Counts stay at file level (see
 *  [TrackAttachmentItemUi]), so the row shows the track's name, map color and
 *  distance summary instead of repeating the file totals. */
@Composable
private fun TrackAttachmentBreakdownRow(track: TrackAttachmentItemUi) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 复用地图上对应的轨迹颜色圆点
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(track.color),
        )

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.name,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = RouteWarningTokens.Content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.summaryText,
                fontSize = 11.sp,
                color = RouteWarningTokens.SubtleText,
            )
        }

        // 文件级计数已体现在上方统计卡片，行内胶囊只标「含外链」，不重复数字
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = RouteWarningTokens.Container,
            border = BorderStroke(0.75.dp, RouteWarningTokens.Border),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.LinkOff,
                    contentDescription = null,
                    tint = RouteWarningTokens.Accent,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "含外链",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = RouteWarningTokens.Content,
                )
            }
        }
    }
}

/** File-extension badge: GPX / KML / KMZ each get their own soft color pair. */
@Composable
fun FileFormatBadge(
    extension: String,
    modifier: Modifier = Modifier,
) {
    val ext = extension.uppercase().take(3)
    val (bg, fg) = when (ext) {
        "KMZ" -> Color(0xFFE4F3F0) to Color(0xFF0B6B5F)
        "KML" -> Color(0xFFEAF1FA) to Color(0xFF255B94)
        "GPX" -> Color(0xFFEEF5E4) to Color(0xFF476A1F)
        else -> MaterialTheme.colorScheme.surfaceVariant to LocusTheme.colors.textSecondary
    }
    androidx.compose.foundation.layout.Box(
        modifier = modifier
            .size(width = 44.dp, height = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = ext,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
            ),
            color = fg,
        )
    }
}

/** Lightweight stat pill (object/point/track counts). */
@Composable
fun MetaChip(
    text: String,
    icon: ImageVector? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = LocusTheme.colors.textSecondary,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
        )
    }
}

/** Fixed bottom action bar; adapts to the gesture navigation area. */
@Composable
fun DockedBottomBar(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = LocusTheme.colors.card,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(thickness = 1.dp, color = LocusTheme.colors.divider)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                content = content,
            )
        }
    }
}

/** Primary action button: flat, 52dp, 14dp corners. */
@Composable
fun LocusPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp),
        shape = RoundedCornerShape(14.dp),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 0.dp,
        ),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
        )
        if (trailingIcon != null) {
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
