package com.subtitlemaker.app.play

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import com.subtitlemaker.app.app
import com.subtitlemaker.app.cut.CutLook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** 플레이어에서 볼 동영상 하나. [jobId]: 이 동영상의 자막 작업을 알고 있으면(작업 화면에서 열었을 때). */
data class PlayItem(val uri: Uri, val name: String, val jobId: Long? = null)

/** 플레이어가 틀 목록과 처음 틀 차례. [startMs]: 처음 동영상을 이 자리부터(없으면 지난번 보던 자리). */
data class PlayRequest(val items: List<PlayItem>, val index: Int, val startMs: Long? = null)

/** 어느 화면에서든 플레이어를 여는 곳. [launch]가 true가 되면 앱이 플레이어 화면으로 간다. */
object PlaySession {
    val request = MutableStateFlow<PlayRequest?>(null)
    val launch = MutableStateFlow(false)

    fun open(items: List<PlayItem>, index: Int = 0, startMs: Long? = null) {
        if (items.isEmpty()) return
        request.value = PlayRequest(items, index.coerceIn(0, items.lastIndex), startMs)
        launch.value = true
    }
}

/** 플레이어가 기억하는 것: 동영상마다 보던 자리, 마지막으로 쓴 화질 보정 값. */
class PlayPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("player", Context.MODE_PRIVATE)

    fun book(): ResumeBook = ResumeBook.decode(sp.getString("resume", null))

    fun mark(key: String, positionMs: Long, durationMs: Long) {
        sp.edit().putString("resume", book().put(key, positionMs, durationMs, System.currentTimeMillis()).encode()).apply()
    }

    fun look(): CutLook = CutLook(sp.getInt("brightness", 0), sp.getInt("contrast", 0), sp.getInt("saturation", 0), sp.getInt("sharpness", 0)).clamped()

    fun saveLook(look: CutLook) {
        sp.edit().putInt("brightness", look.brightness).putInt("contrast", look.contrast)
            .putInt("saturation", look.saturation).putInt("sharpness", look.sharpness).apply()
    }

    var sort: LibrarySort
        get() = runCatching { LibrarySort.valueOf(sp.getString("sort", null) ?: "") }.getOrDefault(LibrarySort.RECENT)
        set(value) = sp.edit().putString("sort", value.name).apply()
}

/** 기기에 있는 동영상 목록(미디어 저장소)과 작은 그림. */
object MediaLibrary {
    val permission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun granted(context: Context): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    suspend fun load(context: Context): List<LibraryVideo> = withContext(Dispatchers.IO) {
        val base = if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL) else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
            "duration",
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_MODIFIED,
        )
        val out = ArrayList<LibraryVideo>()
        runCatching {
            context.contentResolver.query(base, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    out += LibraryVideo(
                        uri = ContentUris.withAppendedId(base, c.getLong(0)).toString(),
                        name = name,
                        folder = c.getString(2) ?: "기타",
                        durationMs = c.getLong(3),
                        sizeBytes = c.getLong(4),
                        addedAt = c.getLong(5) * 1000,
                    )
                }
            }
        }
        out
    }

    private val cache = LruCache<String, ImageBitmap>(80)

    /** 목록에 보일 작은 그림. 미디어 저장소의 동영상은 저장소가 만들어 둔 것을, 그 밖은 1초쯤의 장면을 쓴다. */
    suspend fun thumbnail(context: Context, uri: String): ImageBitmap? {
        cache.get(uri)?.let { return it }
        val parsed = Uri.parse(uri)
        val fromStore = if (Build.VERSION.SDK_INT >= 29 && parsed.authority == MediaStore.AUTHORITY) {
            withContext(Dispatchers.IO) { runCatching { context.contentResolver.loadThumbnail(parsed, Size(320, 180), null).asImageBitmap() }.getOrNull() }
        } else null
        val image = fromStore ?: context.app.thumbnails.frameAt(parsed.path?.takeIf { parsed.scheme == "file" } ?: uri, 1_000)
        if (image != null) cache.put(uri, image)
        return image
    }
}
