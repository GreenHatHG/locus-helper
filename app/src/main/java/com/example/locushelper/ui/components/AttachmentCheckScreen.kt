package com.example.locushelper.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.locushelper.ui.review.ImportViewModel.AttachmentCheck

private object AttachmentCheckColors {
    val Primary = Color(0xFF006B58)
    val PrimaryContainer = Color(0xFFE3F1EC)
    val OnPrimaryContainer = Color(0xFF004F40)
    val Background = Color(0xFFF6F8F7)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceMuted = Color(0xFFEDF2F0)
    val Border = Color(0xFFE3E9E6)
    val TextPrimary = Color(0xFF151C1A)
    val TextSecondary = Color(0xFF5A6661)
    val TextTertiary = Color(0xFF727F7A)
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AttachmentCheckScreen(
    state: AttachmentCheck,
    onDownload: () -> Unit,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
    onBack: () -> Unit,
) {
    val complete = state.downloaded == state.total
    BackHandler(onBack = if (state.downloading) onCancel else onBack)
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = AttachmentCheckColors.Background,
        topBar = {
            TopAppBar(
                title = { Text("附件检查", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AttachmentCheckColors.TextPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !state.downloading) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = AttachmentCheckColors.TextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = AttachmentCheckColors.Background,
                    scrolledContainerColor = AttachmentCheckColors.Surface,
                ),
            )
        },
        bottomBar = {
            AttachmentCheckBottomBar(state, complete, onDownload, onContinue, onCancel)
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(20.dp))
            HeroSummarySection(state.total, state.files.size, complete)
            if (state.downloading || state.attemptTotal > 0) {
                Spacer(Modifier.height(20.dp))
                DownloadProgress(state)
            }
            if (state.failures.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    color = AttachmentCheckColors.Surface, border = BorderStroke(1.dp, AttachmentCheckColors.Border),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${state.failures.size} 个附件未完成", color = Color(0xFFB3261E), fontWeight = FontWeight.SemiBold)
                        state.failures.values.groupingBy { it }.eachCount().forEach { (reason, count) ->
                            Text("$count 个 · $reason", fontSize = 12.sp, color = AttachmentCheckColors.TextSecondary)
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            SectionLabel(if (state.files.size > 1) "待处理文件（${state.files.size}）" else "待处理文件", Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            AttachmentFilesCard(state.files.map { AttachmentFileItem(it.name, it.count) })
            Spacer(Modifier.height(20.dp))
            SectionLabel("导入说明", Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            ImportNoticeCard()
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun HeroSummarySection(totalCount: Int, fileCount: Int, complete: Boolean) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
            Surface(
                Modifier.size(74.dp), shape = RoundedCornerShape(24.dp), color = AttachmentCheckColors.PrimaryContainer,
                border = BorderStroke(1.dp, AttachmentCheckColors.Primary.copy(alpha = 0.08f)),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.CloudDownload, null, Modifier.size(34.dp), tint = AttachmentCheckColors.Primary)
                }
            }
            if (totalCount > 0) {
                Surface(
                    Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = 2.dp), shape = CircleShape,
                    color = AttachmentCheckColors.Primary, border = BorderStroke(2.5.dp, AttachmentCheckColors.Background),
                ) {
                    Text(if (totalCount > 99) "99+" else "$totalCount", Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(if (complete) "附件已下载" else "发现 $totalCount 个远程图片附件", fontSize = 22.sp,
            fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp, color = AttachmentCheckColors.TextPrimary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text("Locus 不能显示在线图片，只能显示本地图片。", fontSize = 14.sp, lineHeight = 20.sp,
            color = AttachmentCheckColors.TextSecondary, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

private data class AttachmentFileItem(val fileName: String, val imageCount: Int)

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 4.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.2.sp, color = AttachmentCheckColors.TextTertiary)
}

@Composable
private fun AttachmentFilesCard(files: List<AttachmentFileItem>) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = AttachmentCheckColors.Surface,
        border = BorderStroke(1.dp, AttachmentCheckColors.Border)) {
        Column {
            files.forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(AttachmentCheckColors.PrimaryContainer.copy(alpha = 0.7f)),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Description, null, Modifier.size(22.dp), tint = AttachmentCheckColors.Primary)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(item.fileName, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium, lineHeight = 20.sp,
                        color = AttachmentCheckColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(10.dp))
                    Surface(shape = RoundedCornerShape(999.dp), color = AttachmentCheckColors.PrimaryContainer) {
                        Text("${item.imageCount} 张", Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AttachmentCheckColors.OnPrimaryContainer)
                    }
                }
                if (index < files.lastIndex) HorizontalDivider(Modifier.padding(start = 72.dp, end = 16.dp), thickness = 0.8.dp, color = AttachmentCheckColors.Border)
            }
        }
    }
}

@Composable
private fun ImportNoticeCard() {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = AttachmentCheckColors.SurfaceMuted) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            NoticeItemRow(Icons.Outlined.Image, "随本次导入使用", "下载成功的图片会自动关联到轨迹与地点")
            NoticeItemRow(Icons.Outlined.Map, "跳过不影响轨迹", "轨迹与地点信息完整保留，原文件不会被修改")
            NoticeItemRow(Icons.Outlined.Lock, "仅支持 HTTPS 图片", "为保障网络安全，非 HTTPS 链接将自动忽略")
        }
    }
}

@Composable
private fun NoticeItemRow(icon: ImageVector, title: String, description: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp).size(28.dp).clip(CircleShape).background(AttachmentCheckColors.Surface), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(15.dp), tint = AttachmentCheckColors.Primary)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AttachmentCheckColors.TextPrimary)
            Spacer(Modifier.height(1.dp))
            Text(description, fontSize = 12.sp, lineHeight = 17.sp, color = AttachmentCheckColors.TextSecondary)
        }
    }
}

@Composable
private fun DownloadProgress(state: AttachmentCheck) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = AttachmentCheckColors.Surface,
        border = BorderStroke(1.dp, AttachmentCheckColors.Border)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.downloading) {
                LinearProgressIndicator(progress = { state.processed.toFloat() / state.attemptTotal.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(), color = AttachmentCheckColors.Primary, trackColor = AttachmentCheckColors.PrimaryContainer)
            }
            Text("本轮已处理 ${state.processed} / ${state.attemptTotal} 个", fontSize = 12.sp, color = AttachmentCheckColors.TextSecondary)
        }
    }
}

@Composable
private fun AttachmentCheckBottomBar(
    state: AttachmentCheck,
    complete: Boolean,
    onDownload: () -> Unit,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(Modifier.fillMaxWidth(), color = AttachmentCheckColors.Surface) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(thickness = 0.8.dp, color = AttachmentCheckColors.Border)
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Button(
                    onClick = if (complete) onContinue else onDownload, enabled = !state.downloading && !state.cancelling,
                    modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AttachmentCheckColors.Primary, contentColor = Color.White),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
                ) {
                    if (!complete) {
                        Icon(Icons.Rounded.CloudDownload, null, Modifier.size(19.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(when {
                        state.cancelling -> "正在取消…"
                        state.downloading -> "正在下载…"
                        complete -> "继续整理"
                        state.failures.isNotEmpty() -> "重试未完成项 · ${state.total - state.downloaded} 张"
                        state.downloaded > 0 -> "下载剩余附件 · ${state.total - state.downloaded} 张"
                        else -> "下载全部 · ${state.total} 张"
                    }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                if (!complete || state.downloading) {
                    Spacer(Modifier.height(6.dp))
                    TextButton(onClick = if (state.downloading) onCancel else onContinue, enabled = !state.cancelling,
                        modifier = Modifier.fillMaxWidth().height(42.dp), shape = RoundedCornerShape(12.dp)) {
                        Text(if (state.downloading) "取消下载" else "跳过，继续整理", fontSize = 14.sp,
                            fontWeight = FontWeight.Medium, color = AttachmentCheckColors.Primary)
                    }
                }
            }
        }
    }
}
