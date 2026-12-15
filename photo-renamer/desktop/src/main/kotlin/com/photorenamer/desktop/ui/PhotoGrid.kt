package com.photorenamer.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.photorenamer.app.media.Photo
import com.photorenamer.app.ui.gallery.DaySection
import com.photorenamer.app.ui.gallery.GalleryState
import com.photorenamer.app.ui.gallery.dayLabel
import com.photorenamer.desktop.AppGraph
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/** 날짜별로 묶은 사진 격자. 사진을 누르면 [onPhoto], 날짜 제목을 누르면 [onDay](그날 사진 전부)를 부른다. */
@Composable
fun PhotoGrid(
    sections: List<DaySection>,
    today: LocalDate,
    state: GalleryState,
    graph: AppGraph,
    onPhoto: (uri: String) -> Unit,
    onDay: (uris: List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()
    Box(modifier) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 148.dp),
            state = gridState,
            contentPadding = PaddingValues(start = 16.dp, end = 24.dp, top = 4.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            sections.forEach { section ->
                val uris = section.photos.map { it.uri }
                item(key = "day:${section.date}", span = { GridItemSpan(maxLineSpan) }) {
                    DayTitle(
                        label = dayLabel(section.date, today),
                        count = uris.size,
                        allSelected = state.isGroupSelected(uris),
                        onClick = { onDay(uris) },
                        modifier = Modifier.testTag("day:${section.date}"),
                    )
                }
                items(section.photos, key = { it.uri }) { photo ->
                    PhotoCell(photo, selected = photo.uri in state.selected, graph = graph, onClick = { onPhoto(photo.uri) })
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(gridState), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp))
    }
}

@Composable
private fun DayTitle(label: String, count: Int, allSelected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = if (allSelected) "이 날 사진 선택 해제" else "이 날 사진 모두 선택", onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text("${count}장", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.weight(1f))
        Text(
            if (allSelected) "이 날 해제" else "이 날 선택",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun PhotoCell(photo: Photo, selected: Boolean, graph: AppGraph, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val outline = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    Column(
        modifier = Modifier
            .testTag("photo:${photo.name}")
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .border(3.dp, outline, shape)
            .selectable(selected = selected, role = Role.Checkbox, onClick = onClick)
            .padding(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Thumb(photo.uri, photo.name, graph, Modifier.fillMaxSize())
            if (selected) CheckMark(Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Text(
            photo.name,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** 작은 그림 자리에 무엇을 보여 줄지. */
private sealed interface ThumbState {
    data object Loading : ThumbState

    class Picture(val bitmap: ImageBitmap) : ThumbState

    /** 내용이 클라우드에만 있어 열지 않은 사진. */
    data object Cloud : ThumbState

    /** 이 앱이 그릴 수 없는 형식(HEIC 등)이거나 깨진 파일. */
    data object None : ThumbState
}

/** 주소가 [uri]인 사진의 작은 그림. 다른 화면(미리보기·기록)에서도 쓴다. [name]은 그릴 수 없을 때 형식을 알려 주는 데 쓴다. */
@Composable
fun Thumb(uri: String, name: String, graph: AppGraph, modifier: Modifier = Modifier) {
    val thumb by produceState<ThumbState>(graph.thumbnails.cached(uri)?.let { ThumbState.Picture(it) } ?: ThumbState.Loading, uri) {
        if (value !is ThumbState.Loading) return@produceState
        val bitmap = graph.thumbnails.load(uri)
        value = when {
            bitmap != null -> ThumbState.Picture(bitmap)
            isCloudOnly(graph, uri) -> ThumbState.Cloud
            else -> ThumbState.None
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        when (val t = thumb) {
            ThumbState.Loading -> Unit
            is ThumbState.Picture -> Image(t.bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            ThumbState.Cloud -> ThumbNote("클라우드에만\n있는 사진")
            ThumbState.None -> ThumbNote(name.substringAfterLast('.', "").uppercase().ifEmpty { "미리 볼 수 없음" })
        }
    }
}

private suspend fun isCloudOnly(graph: AppGraph, uri: String): Boolean = try {
    withContext(graph.io) { graph.media.isOnlineOnly(uri) }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    false
}

@Composable
private fun ThumbNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(4.dp),
    )
}

/** 고른 사진에 붙는 체크 표시. 글꼴에 기대지 않고 직접 그린다. */
@Composable
fun CheckMark(modifier: Modifier = Modifier, size: Dp = 22.dp) {
    val fill = MaterialTheme.colorScheme.primary
    val stroke = MaterialTheme.colorScheme.onPrimary
    Canvas(modifier.size(size).clip(CircleShape).background(fill)) {
        val w = this.size.width
        val h = this.size.height
        val width = w * 0.11f
        drawLine(stroke, Offset(w * 0.27f, h * 0.52f), Offset(w * 0.44f, h * 0.68f), width, StrokeCap.Round)
        drawLine(stroke, Offset(w * 0.44f, h * 0.68f), Offset(w * 0.74f, h * 0.34f), width, StrokeCap.Round)
    }
}
