package com.example.locushelper.ui.review

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Landscape
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.stats.RouteShapeAnalyzer
import com.example.locushelper.data.stats.RouteStatsCalculator
import com.example.locushelper.ui.components.AttachmentStats
import com.example.locushelper.ui.components.RemoteAttachmentBadge
import com.example.locushelper.ui.components.TrackAttachmentItemUi
import com.example.locushelper.ui.theme.LocusTheme
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Rich route-group card (new_design.md): track-shape thumbnail + 2x2 metrics in the
 * collapsed state; elevation profile and 轨迹与文件/途经地点 tabs when expanded.
 * All values are pre-computed here so the composables only render.
 */
data class RouteCardUi(
    val id: String,
    val title: String,
    val routeTypeLabel: String?,
    val trackFiles: List<TrackFileItemUi>,
    val waypoints: List<WaypointItemUi>,
    val trackPreviews: List<List<LatLonPoint>>,
    val elevationSamplesM: List<Int>,
    val distanceKm: Double?,
    val durationMinutes: Int?,
    val elevationGainM: Int?,
    val elevationLossM: Int?,
    val isSelected: Boolean,
    /** File-level attachment totals of the source file (same for every track). */
    val remoteLinkCount: Int = 0,
    val localMediaCount: Int = 0,
)

data class TrackFileItemUi(
    val fileName: String,
    val formatTag: String,
    val trackName: String,
    val distanceKm: Double,
    val elevationGainM: Int,
    /** True when the source file's media are remote URLs only (no local files). */
    val hasRemoteOnlyAttachments: Boolean = false,
)

data class WaypointItemUi(
    val name: String,
    val elevationM: Int?,
    val source: GeoObject.Waypoint,
)

data class LatLonPoint(val lat: Double, val lon: Double)

/** Keeps N points spread over the whole polyline; the silhouette stays identical. */
fun downsamplePoints(points: List<LatLonPoint>, maxPoints: Int = 80): List<LatLonPoint> =
    downsampleIndices(points.size, maxPoints).map(points::get)

fun downsampleIndices(size: Int, maxPoints: Int): List<Int> {
    if (size <= maxPoints) return List(size) { it }
    val step = (size - 1).toDouble() / (maxPoints - 1)
    return List(maxPoints) { i -> (i * step).toInt().coerceIn(0, size - 1) }
}

private fun linePoints(line: GeoObject): List<GeoPoint> = when (line) {
    is GeoObject.Track -> line.segments.flatMap { it.points }
    is GeoObject.Route -> line.points
    is GeoObject.Waypoint -> emptyList()
}

/** Projects a review group into the rich card state; pure and cheap (downsampled). */
fun ReviewState.GroupUi.toRouteCardUi(): RouteCardUi {
    val linePointLists = lines.map(::linePoints)
    val withEle = linePointLists.flatten().filter { it.ele != null }
    return RouteCardUi(
        id = id,
        title = name.ifBlank { "未命名路线" },
        routeTypeLabel = shape?.let(RouteShapeAnalyzer::displayLabel),
        trackFiles = lines.mapIndexed { index, line ->
            val s = RouteStatsCalculator.calculate(listOf(line))
            TrackFileItemUi(
                fileName = sourceName,
                formatTag = sourceName.substringAfterLast('.', "").uppercase(Locale.ROOT)
                    .ifEmpty { "GPX" },
                trackName = line.name ?: "轨迹 ${index + 1}",
                distanceKm = (s.distanceMeters ?: 0.0) / 1000,
                elevationGainM = s.elevationGainMeters?.roundToInt() ?: 0,
                hasRemoteOnlyAttachments = remoteMediaUrls.isNotEmpty(),
            )
        },
        waypoints = points.map { wp ->
            WaypointItemUi(
                name = wp.name ?: "未命名地点",
                elevationM = wp.point.ele?.roundToInt(),
                source = wp,
            )
        },
        trackPreviews = linePointLists.map { pts ->
            downsamplePoints(pts.map { LatLonPoint(it.lat, it.lon) })
        },
        elevationSamplesM = downsampleIndices(withEle.size, 60).map { withEle[it].ele!!.roundToInt() },
        distanceKm = stats.distanceMeters?.div(1000),
        durationMinutes = stats.durationSeconds?.div(60)?.toInt(),
        elevationGainM = stats.elevationGainMeters?.takeIf { it >= 5.0 }?.roundToInt(),
        elevationLossM = stats.elevationLossMeters?.takeIf { it >= 5.0 }?.roundToInt(),
        isSelected = selected,
        remoteLinkCount = remoteMediaUrls.size,
        localMediaCount = attachments.size,
    )
}

/**
 * Builds the V2 attachment breakdown rows for the info sheet / expanded file section:
 * one [TrackAttachmentItemUi] per track, with the same color as the thumbnail dot.
 */
@Composable
fun RouteCardUi.toAttachmentTrackItems(): List<TrackAttachmentItemUi> =
    trackFiles.mapIndexed { index, file ->
        val fileStats = AttachmentStats(
            localCount = localMediaCount,
            remoteCount = remoteLinkCount,
        )
        TrackAttachmentItemUi(
            id = "$id-$index",
            name = file.trackName,
            color = trackColorAt(index),
            summaryText = statText(file),
            attachments = fileStats,
        )
    }

// 2nd/3rd track accents are fixed so thumbnail lines and file-list dots always match;
// the 1st track uses the theme primary.
private val SecondTrackColor = Color(0xFF38BDF8)
private val ThirdTrackColor = Color(0xFFA78BFA)

/**
 * Collapsed: checkbox + title + type chip + source-file summary / thumbnail + 2x2
 * metrics / footer. Expanded: elevation profile + tabbed details. Whole-card tap
 * toggles selection; inner controls consume their own clicks.
 */
@Composable
fun RouteGroupRichCard(
    item: RouteCardUi,
    isExpanded: Boolean,
    onToggleSelect: () -> Unit,
    onEditClick: () -> Unit,
    onToggleExpand: () -> Unit,
    onUnassignWaypoint: (GeoObject.Waypoint) -> Unit,
    onShowRemoteAttachmentSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocusTheme.colors
    val containerColor by animateColorAsState(
        targetValue = if (item.isSelected) colors.cardSelected else colors.card,
        label = "card_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (item.isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        else colors.border,
        label = "card_border",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        label = "chevron",
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize() // smooth expand/collapse of the card body
            .clickable(onClick = onToggleSelect),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(if (item.isSelected) 1.25.dp else 1.dp, borderColor),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 12.dp, top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                SelectionCheckBox(selected = item.isSelected, modifier = Modifier.padding(top = 2.dp))

                Spacer(modifier = Modifier.width(10.dp))

                // Clean title on top; meta info (type chip / format / file hint) on a
                // second light row, so a long source file name never repeats the title.
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(modifier = Modifier.height(5.dp))

                    val distinctFiles = remember(item.trackFiles) {
                        item.trackFiles.map { it.fileName }.distinct()
                    }
                    val distinctFormats = remember(item.trackFiles) {
                        item.trackFiles.map { it.formatTag.uppercase(Locale.ROOT) }.distinct()
                    }
                    val singleFileName = distinctFiles.singleOrNull()
                    val extraFileHint = when {
                        distinctFiles.size > 1 -> "${distinctFiles.size} 个来源文件"
                        singleFileName != null &&
                            normalizeForCompare(singleFileName) != normalizeForCompare(item.title) ->
                            singleFileName
                        else -> null
                    }

                    // FlowRow: tags wrap on narrow screens instead of squeezing each pill.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        item.routeTypeLabel?.let {
                            Surface(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(5.dp),
                            ) {
                                Text(
                                    text = it,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }

                        if (distinctFormats.isNotEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                                shape = RoundedCornerShape(5.dp),
                            ) {
                                Text(
                                    text = distinctFormats.joinToString("/"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }

                        if (extraFileHint != null) {
                            Text(
                                text = extraFileHint,
                                color = colors.textTertiary.copy(alpha = 0.8f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }

                        if (item.trackFiles.any { it.hasRemoteOnlyAttachments }) {
                            RemoteAttachmentBadge(
                                remoteLinkCount = item.remoteLinkCount,
                                onClick = onShowRemoteAttachmentSheet,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(
                    onClick = onEditClick,
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = colors.textSecondary,
                    ),
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "重命名分组",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            val hasMetrics = item.distanceKm != null || item.durationMinutes != null ||
                item.elevationGainM != null || item.elevationLossM != null
            if (hasMetrics) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TrackShapeThumbnail(
                        tracks = item.trackPreviews,
                        modifier = Modifier
                            .width(92.dp)
                            .fillMaxHeight(),
                    )
                    CompactMetricsGrid(
                        distanceKm = item.distanceKm,
                        durationMinutes = item.durationMinutes,
                        elevationGainM = item.elevationGainM,
                        elevationLossM = item.elevationLossM,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            HorizontalDivider(
                color = if (item.isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                else colors.divider,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas.copy(alpha = 0.45f))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    FooterMeta(Icons.Rounded.Route, "${item.trackFiles.size} 条轨迹")
                    FooterMeta(Icons.Rounded.Place, "${item.waypoints.size} 个地点")
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onToggleExpand)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (isExpanded) "收起详情" else "展开详情",
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = chevronRotation },
                    )
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(tween(240)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(150)),
            ) {
                ExpandedDetailsSection(
                    trackFiles = item.trackFiles,
                    waypoints = item.waypoints,
                    elevationSamplesM = item.elevationSamplesM,
                    onUnassignWaypoint = onUnassignWaypoint,
                )
            }
        }
    }
}

/** File name vs title comparison: ignore extension, spaces, colons, dots, hyphens. */
private fun normalizeForCompare(text: String): String = text
    .substringBeforeLast(".")
    .replace(Regex("[\\s:_·\\-]"), "")
    .lowercase()

/**
 * Pure-Canvas track silhouette: cos(latitude) longitude correction, one polyline per
 * track (colors match the expanded file list), start/end dots. No map SDK involved.
 */
@Composable
fun TrackShapeThumbnail(
    tracks: List<List<LatLonPoint>>,
    modifier: Modifier = Modifier,
) {
    val colors = LocusTheme.colors
    val trackColors = listOf(
        MaterialTheme.colorScheme.primary,
        SecondTrackColor,
        ThirdTrackColor,
    )
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = colors.canvas,
        border = BorderStroke(1.dp, colors.border),
    ) {
        val validTracks = remember(tracks) { tracks.filter { it.size >= 2 } }
        if (validTracks.isEmpty()) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Icon(
                    imageVector = Icons.Rounded.Route,
                    contentDescription = null,
                    tint = colors.textTertiary.copy(alpha = 0.5f),
                    modifier = Modifier.size(24.dp),
                )
            }
            return@Surface
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val paddingPx = 12.dp.toPx()
            val drawWidth = (size.width - paddingPx * 2).coerceAtLeast(1f)
            val drawHeight = (size.height - paddingPx * 2).coerceAtLeast(1f)

            val gridCount = 4
            for (row in 1..gridCount) {
                for (col in 1..gridCount) {
                    drawCircle(
                        color = colors.textTertiary.copy(alpha = 0.22f),
                        radius = 1.dp.toPx(),
                        center = Offset(
                            x = size.width * col / (gridCount + 1),
                            y = size.height * row / (gridCount + 1),
                        ),
                    )
                }
            }

            val allPoints = validTracks.flatten()
            val minLat = allPoints.minOf { it.lat }
            val maxLat = allPoints.maxOf { it.lat }
            val minLon = allPoints.minOf { it.lon }
            val maxLon = allPoints.maxOf { it.lon }

            val centerLat = (minLat + maxLat) / 2.0
            val lonScaleFactor = cos(Math.toRadians(centerLat)).coerceAtLeast(0.1)
            val geoWidth = ((maxLon - minLon) * lonScaleFactor).coerceAtLeast(1e-6)
            val geoHeight = (maxLat - minLat).coerceAtLeast(1e-6)

            val scale = min(drawWidth / geoWidth.toFloat(), drawHeight / geoHeight.toFloat())
            val offsetX = paddingPx + (drawWidth - geoWidth.toFloat() * scale) / 2f
            val offsetY = paddingPx + (drawHeight - geoHeight.toFloat() * scale) / 2f

            fun LatLonPoint.toOffset() = Offset(
                x = offsetX + ((lon - minLon) * lonScaleFactor).toFloat() * scale,
                // Canvas Y grows downward; latitude must be flipped.
                y = size.height - (offsetY + (lat - minLat).toFloat() * scale),
            )

            validTracks.forEachIndexed { index, track ->
                val color = trackColors[index % trackColors.size]
                val path = Path().apply {
                    val first = track.first().toOffset()
                    moveTo(first.x, first.y)
                    for (i in 1 until track.size) {
                        val pt = track[i].toOffset()
                        lineTo(pt.x, pt.y)
                    }
                }
                drawPath(
                    path,
                    color.copy(alpha = 0.2f),
                    style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    path,
                    color,
                    style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            val startPt = validTracks.first().first().toOffset()
            val endPt = validTracks.last().last().toOffset()
            drawCircle(colors.canvas, 4.dp.toPx(), endPt)
            drawCircle(colors.dangerFg, 2.6.dp.toPx(), endPt)
            drawCircle(colors.canvas, 4.dp.toPx(), startPt)
            drawCircle(colors.successFg, 2.6.dp.toPx(), startPt)
        }
    }
}

@Composable
private fun CompactMetricsGrid(
    distanceKm: Double?,
    durationMinutes: Int?,
    elevationGainM: Int?,
    elevationLossM: Int?,
    modifier: Modifier = Modifier,
) {
    val colors = LocusTheme.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            distanceKm?.let {
                CompactMetricCell(
                    icon = Icons.Rounded.Straighten,
                    iconTint = MaterialTheme.colorScheme.primary,
                    label = "距离",
                    value = formatDistance(it),
                    modifier = Modifier.weight(1f),
                )
            }
            durationMinutes?.let {
                CompactMetricCell(
                    icon = Icons.Rounded.Schedule,
                    iconTint = colors.textSecondary,
                    label = "耗时",
                    value = formatDuration(it),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            elevationGainM?.let {
                CompactMetricCell(
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    iconTint = colors.successFg,
                    label = "累计爬升",
                    value = formatElevation(it, isAscent = true),
                    valueColor = colors.successFg,
                    modifier = Modifier.weight(1f),
                )
            }
            elevationLossM?.let {
                CompactMetricCell(
                    icon = Icons.AutoMirrored.Rounded.TrendingDown,
                    iconTint = colors.warningFg,
                    label = "累计下降",
                    value = formatElevation(it, isAscent = false),
                    valueColor = colors.warningFg,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun CompactMetricCell(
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
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = iconTint,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = label,
                    color = colors.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = value,
                color = valueColor,
                style = TextStyle(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SelectionCheckBox(selected: Boolean, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val bg by animateColorAsState(
        targetValue = if (selected) primary else Color.Transparent,
        label = "check_bg",
    )
    Box(
        modifier = modifier
            .size(20.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(
                width = 1.5.dp,
                color = if (selected) primary else LocusTheme.colors.textTertiary.copy(alpha = 0.6f),
                shape = RoundedCornerShape(6.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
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
private fun FooterMeta(icon: ImageVector, text: String) {
    val colors = LocusTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(text = text, color = colors.textSecondary, fontSize = 12.sp)
    }
}

/**
 * Expanded panel: mini elevation profile + segmented tabs. The waypoint list shows the
 * first 4 with a "查看全部" expander instead of an inner scrollable, so it never fights
 * the outer LazyColumn for gestures.
 */
@Composable
private fun ExpandedDetailsSection(
    trackFiles: List<TrackFileItemUi>,
    waypoints: List<WaypointItemUi>,
    elevationSamplesM: List<Int>,
    onUnassignWaypoint: (GeoObject.Waypoint) -> Unit,
) {
    val colors = LocusTheme.colors
    var selectedTab by remember { mutableIntStateOf(0) }
    var showAllWaypoints by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = {}) // consume taps so they don't toggle selection
            .background(colors.canvas.copy(alpha = 0.45f))
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
    ) {
        if (elevationSamplesM.size >= 2) {
            ElevationProfileCard(samplesM = elevationSamplesM)
            Spacer(modifier = Modifier.height(10.dp))
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = colors.canvas,
            border = BorderStroke(1.dp, colors.border),
        ) {
            Row(modifier = Modifier.padding(3.dp)) {
                SegmentedTabButton(
                    title = "轨迹与文件 (${trackFiles.size})",
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.weight(1f),
                )
                SegmentedTabButton(
                    title = "途经地点 (${waypoints.size})",
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (selectedTab == 0) {
            if (trackFiles.isEmpty()) {
                EmptyDetailHint("暂无轨迹文件信息")
            } else {
                // All tracks usually share one source file: show the file once at the
                // top, then clean single-line track rows without repeated names/badges.
                val allFromSingleFile = remember(trackFiles) {
                    trackFiles.map { it.fileName }.distinct().size == 1
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (allFromSingleFile) {
                        SourceFileBar(file = trackFiles.first())
                    }
                    trackFiles.forEachIndexed { index, file ->
                        val color = trackColorAt(index)
                        if (allFromSingleFile) {
                            SingleFileTrackRow(file = file, trackColor = color)
                        } else {
                            TrackFileDetailRow(file = file, trackColor = color)
                        }
                    }
                }
            }
        } else {
            if (waypoints.isEmpty()) {
                EmptyDetailHint("该分组暂未包含地点标记")
            } else {
                val maxDefaultShow = 4
                val visibleList = if (showAllWaypoints || waypoints.size <= maxDefaultShow) {
                    waypoints
                } else {
                    waypoints.take(maxDefaultShow)
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    visibleList.forEachIndexed { idx, wp ->
                        WaypointDetailRow(
                            index = idx + 1,
                            waypoint = wp,
                            onUnassign = { onUnassignWaypoint(wp.source) },
                        )
                    }

                    if (waypoints.size > maxDefaultShow) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { showAllWaypoints = !showAllWaypoints }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (showAllWaypoints) "收起部分地点"
                                else "查看全部 ${waypoints.size} 个地点",
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun trackColorAt(index: Int): Color = listOf(
    MaterialTheme.colorScheme.primary,
    SecondTrackColor,
    ThirdTrackColor,
)[index % 3]

/** Pure-Canvas mini elevation area chart with min/max labels. */
@Composable
private fun ElevationProfileCard(samplesM: List<Int>) {
    val colors = LocusTheme.colors
    val minEle = remember(samplesM) { samplesM.min() }
    val maxEle = remember(samplesM) { samplesM.max() }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Landscape,
                        contentDescription = null,
                        tint = colors.successFg,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "海拔剖面",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                    )
                }

                Text(
                    text = "最低 ${minEle}m · 最高 ${maxEle}m",
                    color = colors.textTertiary,
                    style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp),
            ) {
                val span = (maxEle - minEle).coerceAtLeast(1).toFloat()
                val stepX = size.width / (samplesM.size - 1).coerceAtLeast(1)
                val topPad = 4.dp.toPx()
                val bottomPad = 2.dp.toPx()
                val usableH = (size.height - topPad - bottomPad).coerceAtLeast(1f)

                val linePath = Path()
                val fillPath = Path()

                samplesM.forEachIndexed { idx, ele ->
                    val x = idx * stepX
                    val y = topPad + usableH * (1f - (ele - minEle) / span)
                    if (idx == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, size.height)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (idx == samplesM.lastIndex) {
                        fillPath.lineTo(x, size.height)
                        fillPath.close()
                    }
                }

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            colors.successFg.copy(alpha = 0.28f),
                            Color.Transparent,
                        ),
                    ),
                )
                drawPath(
                    path = linePath,
                    color = colors.successFg,
                    style = Stroke(
                        width = 1.8.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
            }
        }
    }
}

@Composable
private fun SegmentedTabButton(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocusTheme.colors
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
    ) {
        Box(
            modifier = Modifier.padding(vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = title,
                color = if (selected) colors.textPrimary else colors.textTertiary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

/** Shared source file bar shown once above single-file track rows. */
@Composable
private fun SourceFileBar(file: TrackFileItemUi) {
    val colors = LocusTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Description,
            contentDescription = null,
            tint = colors.textTertiary.copy(alpha = 0.7f),
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = file.fileName,
            color = colors.textSecondary,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(4.dp),
        ) {
            Text(
                text = file.formatTag,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp),
            )
        }
    }
}

/** Minimal single-line track row used when all tracks come from the same file. */
@Composable
private fun SingleFileTrackRow(file: TrackFileItemUi, trackColor: Color) {
    val colors = LocusTheme.colors
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(trackColor),
            )
            Spacer(modifier = Modifier.width(10.dp))
            // Never truncate the track name; wrap to as many lines as needed.
            Text(
                text = file.trackName,
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = statText(file),
                color = colors.textSecondary,
                style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
            )
        }
    }
}

private fun statText(file: TrackFileItemUi): String {
    val gain = NumberFormat.getIntegerInstance(Locale.US).format(file.elevationGainM)
    return String.format(Locale.US, "%.1f km · +%s m", file.distanceKm, gain)
}

@Composable
private fun TrackFileDetailRow(file: TrackFileItemUi, trackColor: Color) {
    val colors = LocusTheme.colors
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Same color as the matching line in the thumbnail above.
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(trackColor),
            )

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                // Never truncate the track name; wrap to as many lines as needed.
                Text(
                    text = file.trackName,
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = file.fileName,
                    color = colors.textTertiary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(horizontalAlignment = Alignment.End) {
                Surface(
                    color = trackColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text(
                        text = file.formatTag,
                        color = trackColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = statText(file),
                    color = colors.textSecondary,
                    style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun WaypointDetailRow(
    index: Int,
    waypoint: WaypointItemUi,
    onUnassign: () -> Unit,
) {
    val colors = LocusTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "$index",
                color = MaterialTheme.colorScheme.primary,
                style = TextStyle(
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = waypoint.name,
            color = colors.textPrimary,
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )

        if (waypoint.elevationM != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "${waypoint.elevationM} m",
                color = colors.textSecondary,
                style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
            )
        }

        IconButton(onClick = onUnassign, modifier = Modifier.size(24.dp)) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "移出分组",
                tint = colors.textTertiary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
private fun EmptyDetailHint(text: String) {
    val colors = LocusTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = colors.textTertiary, fontSize = 12.sp)
    }
}

// ---- number + muted unit formatters (new_design.md unitSpan treatment) ----

@Composable
private fun unitStyle() = SpanStyle(
    fontSize = 11.sp,
    fontWeight = FontWeight.Normal,
    color = LocusTheme.colors.textSecondary,
)

@Composable
private fun formatDistance(km: Double): AnnotatedString {
    val unit = unitStyle()
    return buildAnnotatedString {
        if (km < 1) {
            append("${(km * 1000).roundToInt()}")
            withStyle(unit) { append(" m") }
        } else {
            append(String.format(Locale.US, "%.1f", km))
            withStyle(unit) { append(" km") }
        }
    }
}

@Composable
private fun formatDuration(totalMinutes: Int): AnnotatedString {
    val unit = unitStyle()
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    return buildAnnotatedString {
        if (totalMinutes < 1) {
            append("<1")
            withStyle(unit) { append(" 分钟") }
        } else if (h == 0) {
            append("$m")
            withStyle(unit) { append(" 分钟") }
        } else {
            append("$h")
            withStyle(unit) { append("小时") }
            append("$m")
            withStyle(unit) { append("分") }
        }
    }
}

@Composable
private fun formatElevation(meters: Int, isAscent: Boolean): AnnotatedString {
    val unit = unitStyle()
    val formatter = remember { NumberFormat.getIntegerInstance(Locale.US) }
    return buildAnnotatedString {
        append(if (isAscent) "+" else "-")
        append(formatter.format(abs(meters)))
        withStyle(unit) { append(" m") }
    }
}
