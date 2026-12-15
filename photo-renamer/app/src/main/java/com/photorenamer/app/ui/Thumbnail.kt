package com.photorenamer.app.ui

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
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
import coil3.request.CachePolicy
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
    val model = remember(uri, readOriginal) { thumbnailRequest(context, uri, readOriginal) }
    AsyncImage(
        model = model,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onError = { readOriginal = true },
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

/**
 * 작은 그림 요청. [readOriginal]이면 시스템이 보관하는 작은 그림 대신 원본을 읽어 줄인다.
 *
 * 갤러리 사진의 주소는 사진마다 하나라서 한 번 그린 그림을 기억해 두고 다시 쓰지만, 다른 앱이 넘겨준 주소는
 * 같은 주소로 다른 사진이 올 수 있어(늘 같은 임시 파일로 공유하는 앱) 기억해 두지 않는다.
 */
internal fun thumbnailRequest(context: Context, uri: String, readOriginal: Boolean): ImageRequest {
    val gallery = Uri.parse(uri).authority?.substringAfter('@') == MediaStore.AUTHORITY
    return ImageRequest.Builder(context)
        .data(uri)
        .apply { if (!readOriginal) fetcherFactory(MediaThumbnailFetcher.Factory()) }
        .memoryCachePolicy(if (gallery) CachePolicy.ENABLED else CachePolicy.DISABLED)
        .build()
}
