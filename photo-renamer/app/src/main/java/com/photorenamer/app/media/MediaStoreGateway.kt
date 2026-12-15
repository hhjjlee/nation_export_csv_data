package com.photorenamer.app.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 시스템 갤러리(MediaStore)로 사진을 조회하고 이름을 바꾸고, 갤러리에 없는 사진은 사본으로 저장한다.
 * 이름 변경은 호출 전에 MediaStore.createWriteRequest로 사용자의 허용을 받아 둔 사진에만 된다.
 * 사본 저장은 이 앱이 새 파일을 만드는 일이라 허용이나 권한이 따로 필요 없다.
 */
class MediaStoreGateway(private val resolver: ContentResolver) : MediaGateway {

    override suspend fun listPhotos(): List<Photo> = withContext(Dispatchers.IO) {
        query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), null, null)
            // 최신순: 촬영 시각, 없으면(스크린샷·내려받은 이미지) 수정 시각.
            .sortedByDescending { it.shownMs }
    }

    override suspend fun find(uri: String): Photo? = withContext(Dispatchers.IO) {
        query(Uri.parse(uri), null, null).firstOrNull()
    }

    override suspend fun findById(id: Long): Photo? = withContext(Dispatchers.IO) {
        // 사진 한 장의 주소로 묻지 않고 목록에 조건을 걸어 묻는다. 주소 하나에 붙은 읽기 권한은 목록 조회에는 통하지 않는다.
        query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), "${MediaStore.MediaColumns._ID} = ?", arrayOf(id.toString()))
            .firstOrNull()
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

    override suspend fun findByName(name: String, size: Long?): List<Photo> = withContext(Dispatchers.IO) {
        val all = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        if (size == null) {
            query(all, "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name))
        } else {
            query(all, "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.SIZE} = ?", arrayOf(name, size.toString()))
        }
    }

    override suspend fun saveCopy(sourceUri: String, name: String): Photo = withContext(Dispatchers.IO) {
        val source = Uri.parse(sourceUri)
        val kind = imageKind(source) ?: throw NotAnImage()
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeForName(name) ?: kind)
            put(MediaStore.MediaColumns.RELATIVE_PATH, CopyFolder.PATH)
            // "작성 중"으로 등록해 두면, 다 쓰기 전에는 다른 앱의 갤러리에 보이지 않는다.
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("갤러리에 새 사진을 만들지 못함")
        try {
            val input = resolver.openInputStream(source) ?: throw IOException("넘겨받은 사진을 열지 못함")
            input.use { from ->
                val output = resolver.openOutputStream(target) ?: throw IOException("새 사진에 쓰지 못함")
                output.use { to -> from.copyTo(to) }
            }
            resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            // 만들다 만 파일을 남기지 않는다.
            try {
                resolver.delete(target, null, null)
            } catch (_: Exception) {
            }
            throw e
        }
        // 시스템이 이름을 조금 바꿔 붙였을 수 있으므로(같은 이름이 있으면 번호 등) 실제 상태를 다시 읽는다.
        query(target, null, null).firstOrNull()
            ?: Photo(target.toString(), name, CopyFolder.KEY, CopyFolder.ALBUM, takenMs = null, modifiedSec = 0, addedSec = 0)
    }

    /** 이미지로 열리면 그 종류(MIME)를, 아니면 null을 돌려준다. 크기 정보만 읽고 그림 전체를 풀지는 않는다. */
    private fun imageKind(source: Uri): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val input = resolver.openInputStream(source) ?: throw IOException("넘겨받은 사진을 열지 못함")
        input.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return bounds.outMimeType?.takeIf { it.startsWith("image/") } ?: resolver.getType(source)?.takeIf { it.startsWith("image/") }
    }

    /**
     * 이름의 확장자에 해당하는 이미지 종류. 시스템은 이름의 확장자와 종류가 맞지 않으면 확장자를 덧붙이므로,
     * 미리보기에 보인 이름 그대로 저장되도록 확장자에 맞는 종류로 등록한다. 확장자로 알 수 없으면 null.
     */
    private fun mimeForName(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.takeIf { it.startsWith("image/") } ?: ImageTypes.mimeOf(ext)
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
