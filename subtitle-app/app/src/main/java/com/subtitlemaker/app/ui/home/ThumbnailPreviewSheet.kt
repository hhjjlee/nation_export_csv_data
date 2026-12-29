@file:OptIn(ExperimentalMaterial3Api::class)

package com.subtitlemaker.app.ui.home

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.subtitlemaker.app.data.Job
import com.subtitlemaker.app.data.Stage
import com.subtitlemaker.app.export.JobOutput
import com.subtitlemaker.app.ui.ThumbnailPlan
import com.subtitlemaker.app.ui.player.playerClock
import com.subtitlemaker.app.ui.thumb.Thumbnails
import java.io.File

/**
 * 썸네일을 누르면 뜨는 큰 미리보기: 큰 장면 + 장면 8장 띠. 장면을 누르면 그 자리부터 편집 화면을 연다(자막이 완성된 작업).
 * 자막 입힌 영상이 있으면 "원본 / 자막 입힌 영상"을 바꿔 볼 수 있고, 자막 입힌 영상의 장면은 그 영상을 다른 앱으로 연다.
 */
@Composable
internal fun ThumbnailPreviewSheet(
    job: Job,
    output: JobOutput?,
    burnedExists: Boolean,
    thumbnails: Thumbnails,
    onOpen: (startMs: Long?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val copy = job.videoPath?.takeIf { File(it).isFile }
    val original = copy ?: job.sourceUri.takeIf { it.isNotBlank() }
    val burned = output?.burnedUri?.takeIf { burnedExists }
    var showBurned by remember { mutableStateOf(original == null && burned != null) }
    val source = if (showBurned) burned else original
    val times = remember(job.durationMs) { ThumbnailPlan.stripTimesMs(job.durationMs, 8) }
    val strip by produceState<List<ImageBitmap?>?>(null, source) {
        value = source?.let { thumbnails.strip(it, job.durationMs) } ?: emptyList()
    }
    var bigAt by remember(source) { mutableStateOf(ThumbnailPlan.coverTimeMs(job.durationMs)) }
    val big by produceState<ImageBitmap?>(null, source, bigAt) {
        value = source?.let { thumbnails.frameAt(it, bigAt, 960) }
    }
    val done = job.stage == Stage.DONE

    fun openAt(ms: Long) {
        if (showBurned && burned != null) {
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(burned), "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(Intent.createChooser(intent, "자막 입힌 동영상 열기"))
            } catch (_: Exception) {
                // 열 앱이 없으면 아무것도 하지 않는다.
            }
        } else {
            onOpen(if (done) ms else null)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(job.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1E1E1E)).clickable { openAt(bigAt) },
                contentAlignment = Alignment.Center,
            ) {
                val b = big
                when {
                    b != null -> Image(b, "큰 장면", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    source == null -> Text("볼 수 있는 동영상이 없어요.", color = Color.White)
                    else -> CircularProgressIndicator()
                }
                Text(
                    playerClock(bigAt),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (burned != null && original != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !showBurned, onClick = { showBurned = false }, label = { Text("원본") })
                    FilterChip(selected = showBurned, onClick = { showBurned = true }, label = { Text("자막 입힌 영상") })
                }
            }
            if (times.isEmpty()) {
                Text("동영상 길이를 몰라서 장면 띠를 만들 수 없어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(
                    if (showBurned) "장면을 누르면 크게 보고, 큰 장면을 누르면 자막 입힌 동영상을 열어요."
                    else if (done) "장면을 누르면 크게 보고, 큰 장면을 누르면 그 자리부터 편집 화면이 열려요."
                    else "장면을 누르면 크게 볼 수 있어요.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val frames = strip
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(times) { i, t ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { bigAt = t }) {
                            Box(Modifier.width(112.dp).height(63.dp).clip(RoundedCornerShape(4.dp)).background(Color(0xFF2B2B2B))) {
                                frames?.getOrNull(i)?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                            }
                            Text(playerClock(t), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Button(onClick = { onOpen(null) }, modifier = Modifier.fillMaxWidth()) { Text("열기") }
        }
    }
}
