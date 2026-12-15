package com.photorenamer.app.ui

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.photorenamer.app.media.MediaThumbnailFetcher

/**
 * 사진의 작은 그림. 불러오는 동안이나 열 수 없을 때는 빈 칸으로 둔다.
 * 먼저 시스템이 보관하는 작은 그림을 쓰고, 그게 안 되면 원본을 읽어 줄이는 기본 방식으로 한 번 더 시도한다.
 */
@Composable
fun Thumbnail(uri: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var readOriginal by remember(uri) { mutableStateOf(false) }
    val model = remember(uri, readOriginal) {
        if (readOriginal) uri else ImageRequest.Builder(context).data(uri).fetcherFactory(MediaThumbnailFetcher.Factory()).build()
    }
    AsyncImage(
        model = model,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onError = { readOriginal = true },
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    )
}
