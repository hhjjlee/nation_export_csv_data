package com.photorenamer.desktop.files

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 목록에 보여 줄 작은 그림. 최근에 쓴 [capacity]장만 기억한다.
 * 읽을 수 없는 파일(HEIC 등)과 클라우드에만 있는 파일은 null이다. 클라우드에만 있는 파일은 열면 내려받기가 시작되므로 열지 않는다.
 */
class Thumbnails(
    private val gateway: FolderGateway,
    private val meta: PhotoMetaReader,
    private val side: Int = 256,
    private val capacity: Int = 400,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    // 한꺼번에 수십 장을 읽어 PC가 버벅이지 않게 몇 장씩만 읽는다.
    private val readers = io.limitedParallelism(READERS)

    private val cache = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > capacity
    }

    /** 이미 만들어 둔 작은 그림. 없으면 null(파일을 읽지 않는다). */
    fun cached(uri: String): ImageBitmap? = synchronized(cache) { cache[uri] }

    suspend fun load(uri: String): ImageBitmap? {
        cached(uri)?.let { return it }
        return withContext(readers) {
            try {
                if (gateway.isOnlineOnly(uri)) return@withContext null
                val file = gateway.pathOf(uri) ?: return@withContext null
                val bitmap = Pictures.decode(file, side, meta.read(file).orientation).toComposeImageBitmap()
                synchronized(cache) { cache.getOrPut(uri) { bitmap } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } catch (e: OutOfMemoryError) {
                null
            }
        }
    }

    private companion object {
        const val READERS = 4
    }
}
