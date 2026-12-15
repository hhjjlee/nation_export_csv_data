package com.photorenamer.app.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 시스템 갤러리(MediaStore)로 사진을 조회하고 이름을 바꾼다.
 * 이름 변경은 호출 전에 MediaStore.createWriteRequest로 사용자의 허용을 받아 둔 사진에만 된다.
 */
class MediaStoreGateway(private val resolver: ContentResolver) : MediaGateway {

    override suspend fun listPhotos(): List<Photo> = withContext(Dispatchers.IO) {
        query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), null, null)
            // 최신순: 촬영 시각, 없으면(스크린샷·내려받은 이미지) 수정 시각.
            .sortedByDescending { it.takenMs ?: (it.modifiedSec * 1000) }
    }

    override suspend fun find(uri: String): Photo? = withContext(Dispatchers.IO) {
        query(Uri.parse(uri), null, null).firstOrNull()
    }

    override suspend fun namesInFolder(folderKey: String): Set<String> = withContext(Dispatchers.IO) {
        val volume = folderKey.substringBefore(SEPARATOR)
        val path = folderKey.substringAfter(SEPARATOR)
        val names = HashSet<String>()
        resolver.query(
            MediaStore.Images.Media.getContentUri(volume),
            arrayOf(MediaStore.Images.Media.DISPLAY_NAME),
            "${MediaStore.Images.Media.RELATIVE_PATH} = ?",
            arrayOf(path),
            null,
        )?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { names += it.lowercase(Locale.ROOT) }
        }
        names
    }

    override suspend fun rename(uri: String, newName: String): String = withContext(Dispatchers.IO) {
        val target = Uri.parse(uri)
        val before = displayName(target) ?: throw IllegalStateException("파일을 찾을 수 없음")
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
        val updated = resolver.update(target, values, null, null)
        // 시스템이 요청한 이름을 조금 바꿔 붙일 수 있으므로(같은 이름이 있으면 번호 등) 실제 이름을 다시 읽는다.
        val after = displayName(target) ?: throw IllegalStateException("이름을 바꾼 뒤 파일을 찾을 수 없음")
        check(updated > 0 && after != before) { "시스템이 이름을 바꾸지 않음" }
        after
    }

    private fun displayName(uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun query(collection: Uri, selection: String?, args: Array<String>?): List<Photo> {
        val out = ArrayList<Photo>()
        resolver.query(collection, PROJECTION, selection, args, null)?.use { c ->
            val id = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val name = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val bucket = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val path = c.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
            val volume = c.getColumnIndexOrThrow(MediaStore.Images.Media.VOLUME_NAME)
            val taken = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val modified = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
            val added = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            while (c.moveToNext()) {
                val displayName = c.getString(name)?.takeIf { it.isNotBlank() } ?: continue
                val volumeName = c.getString(volume) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
                val relativePath = c.getString(path).orEmpty()
                out += Photo(
                    // 저장소(내장·SD카드)를 명시한 주소여야 수정 허용 요청과 이름 변경에 그대로 쓸 수 있다.
                    uri = ContentUris.withAppendedId(MediaStore.Images.Media.getContentUri(volumeName), c.getLong(id)).toString(),
                    name = displayName,
                    folderKey = volumeName + SEPARATOR + relativePath,
                    albumName = c.getString(bucket)?.takeIf { it.isNotBlank() } ?: ROOT_ALBUM,
                    takenMs = if (c.isNull(taken)) null else c.getLong(taken).takeIf { it > 0 },
                    modifiedSec = c.getLong(modified),
                    addedSec = c.getLong(added),
                )
            }
        }
        return out
    }

    private companion object {
        const val SEPARATOR = ":"
        const val ROOT_ALBUM = "기타"
        val PROJECTION = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.RELATIVE_PATH,
            MediaStore.Images.Media.VOLUME_NAME,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.DATE_ADDED,
        )
    }
}
