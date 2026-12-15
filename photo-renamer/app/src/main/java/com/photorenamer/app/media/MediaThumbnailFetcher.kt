package com.photorenamer.app.media

import android.provider.MediaStore
import android.util.Size
import coil3.ImageLoader
import coil3.Uri
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import kotlinx.coroutines.runInterruptible

/**
 * 갤러리 사진의 작은 그림을 시스템에 달라고 해서 받는다(ContentResolver.loadThumbnail).
 * 시스템은 한 번 만든 작은 그림을 보관해 두므로, 수천만 화소 원본을 칸마다 풀어 줄이는 것보다 훨씬 빠르다.
 * 실패하면 예외를 던지고, 화면([com.photorenamer.app.ui.Thumbnail])이 원본을 읽는 기본 방식으로 다시 시도한다.
 */
class MediaThumbnailFetcher(private val uri: android.net.Uri, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val size = Size(options.size.width.pxOrElse { DEFAULT_SIDE }, options.size.height.pxOrElse { DEFAULT_SIDE })
        // 화면에서 사라진 칸의 요청은 스레드를 붙잡지 않고 바로 그만두게 한다.
        val bitmap = runInterruptible { options.context.contentResolver.loadThumbnail(uri, size, null) }
        return ImageFetchResult(image = bitmap.asImage(), isSampled = true, dataSource = DataSource.DISK)
    }

    /** 시스템 갤러리의 이미지 주소(content://media/…/images/media/번호)만 맡는다. */
    class Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != "content" || data.authority != MediaStore.AUTHORITY) return null
            val segments = data.path.orEmpty().trim('/').split('/')
            if (segments.size != 4 || segments[1] != "images" || segments[2] != "media") return null
            return MediaThumbnailFetcher(android.net.Uri.parse(data.toString()), options)
        }
    }

    private companion object {
        const val DEFAULT_SIDE = 256
    }
}
