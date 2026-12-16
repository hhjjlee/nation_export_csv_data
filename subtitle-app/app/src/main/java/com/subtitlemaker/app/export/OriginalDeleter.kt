package com.subtitlemaker.app.export

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 원본 동영상을 갤러리(MediaStore)를 거쳐 지운다. 다른 앱이 만든 파일이라 안드로이드가 확인 창을 띄운다.
 * 갤러리 주소로 바꿀 수 없는 원본(파일 관리자의 자체 주소 등)은 null을 주고, 화면이 "직접 지워 주세요"라고 알린다.
 */
class OriginalDeleter(context: Context) {
    private val app = context.applicationContext
    private val resolver get() = app.contentResolver
    private val videos: Uri
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    /** 지울 수 있는 갤러리 주소. 못 찾으면 null. */
    suspend fun locate(sourceUri: String): Uri? = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(sourceUri)
            when (OriginalDeletion.kindOf(sourceUri)) {
                OriginalKind.MEDIA -> uri.takeIf { stillExistsNow(it) }
                OriginalKind.DOCUMENT -> fromDocument(uri) ?: byNameAndSize(uri)
                OriginalKind.BY_NAME_AND_SIZE -> byNameAndSize(uri)
                OriginalKind.FILE -> uri.path?.let(::byPath)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** 원본을 읽을 수 없다(사용자가 이미 지웠다 등). */
    suspend fun sourceGone(sourceUri: String): Boolean = withContext(Dispatchers.IO) {
        val uri = Uri.parse(sourceUri)
        if (uri.scheme == "file") return@withContext uri.path?.let { !java.io.File(it).exists() } ?: false
        try {
            resolver.openFileDescriptor(uri, "r")?.use { false } ?: true
        } catch (_: java.io.FileNotFoundException) {
            true
        } catch (_: Exception) {
            false // 권한이 없어졌을 뿐일 수 있어 지워졌다고 단정하지 않는다.
        }
    }

    /** 30+: 여러 개를 한 번에 묻는 창. 29: 첫 항목의 확인 창(나머지는 다음 차례에). 28 이하: null(바로 지운다). */
    fun request(uris: List<Uri>): IntentSender? {
        if (uris.isEmpty()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return MediaStore.createDeleteRequest(resolver, uris).intentSender
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            for (u in uris) {
                try {
                    resolver.delete(u, null, null)
                } catch (e: RecoverableSecurityException) {
                    return e.userAction.actionIntent.intentSender
                } catch (_: Exception) {
                    // 지울 수 없는 것은 건너뛴다(뒤에서 남아 있는지 다시 본다).
                }
            }
        }
        return null
    }

    /** 28 이하(또는 확인이 필요 없을 때): 바로 지운다. 지운 개수. */
    suspend fun deleteDirect(uris: List<Uri>): Int = withContext(Dispatchers.IO) {
        uris.count { u -> runCatching { resolver.delete(u, null, null) > 0 }.getOrDefault(false) }
    }

    suspend fun stillExists(uri: Uri): Boolean = withContext(Dispatchers.IO) { stillExistsNow(uri) }

    private fun stillExistsNow(uri: Uri): Boolean = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() } ?: false
    } catch (_: Exception) {
        false
    }

    private fun fromDocument(uri: Uri): Uri? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { MediaStore.getMediaUri(app, uri) }.getOrNull()?.let { if (stillExistsNow(it)) return it }
        }
        // 갤러리 문서 주소("video:12")는 번호로 바로 바꿀 수 있다.
        if (uri.authority == "com.android.providers.media.documents") {
            val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
            val (type, num) = id.split(':').let { it.getOrNull(0) to it.getOrNull(1)?.toLongOrNull() }
            if (type == "video" && num != null) return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, num).takeIf(::stillExistsNow)
        }
        return null
    }

    /** 원본의 이름·크기로 갤러리에서 찾는다. 이 앱이 만든 Movies/SubtitleApp은 빼고, 딱 하나일 때만. */
    private fun byNameAndSize(uri: Uri): Uri? {
        val (name, size) = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            c.getString(0) to (if (c.isNull(1)) -1L else c.getLong(1))
        } ?: return null
        if (name.isNullOrBlank() || size <= 0) return null
        val hits = mutableListOf<Uri>()
        val cols = buildList {
            add(MediaStore.MediaColumns._ID)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.RELATIVE_PATH) else add(MediaStore.MediaColumns.DATA)
        }.toTypedArray()
        resolver.query(
            videos, cols,
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.SIZE} = ?",
            arrayOf(name, size.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val where = c.getString(1).orEmpty()
                if (where.contains("${Environment.DIRECTORY_MOVIES}/SubtitleApp")) continue
                hits += ContentUris.withAppendedId(videos, c.getLong(0))
            }
        }
        return hits.singleOrNull()
    }

    @Suppress("DEPRECATION")
    private fun byPath(path: String): Uri? = resolver.query(videos, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DATA} = ?", arrayOf(path), null)
        ?.use { c -> if (c.moveToFirst()) ContentUris.withAppendedId(videos, c.getLong(0)) else null }
}
