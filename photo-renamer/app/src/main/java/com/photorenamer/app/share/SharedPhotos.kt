package com.photorenamer.app.share

import android.content.ContentResolver
import android.content.ContentUris
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.media.ImageTypes
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.naming.FileNames
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 다른 앱에서 넘겨받은 사진 한 장을 이 앱이 다룰 수 있는 [Photo]로 바꾼다. */
interface SharedPhotoResolver {
    /**
     * 갤러리에서 원본을 찾으면 그 사진을(이름을 바꿀 수 있다), 찾지 못하면 사본으로 저장할 사진([Photo.copy])을 돌려준다.
     * 이미지가 아니거나 열 수 없어서 받을 수 없으면 null.
     */
    suspend fun resolve(sharedUri: String): Photo?
}

/** 넘겨받은 주소가 시스템 갤러리의 어느 사진을 가리키는지 읽어 낸다. */
object SharedUris {
    /**
     * [uri]가 가리키는 갤러리 사진의 번호. 갤러리 주소가 아니면 null.
     * - 갤러리 사진 주소: content://media/<저장소>/images/media/<번호>
     * - 파일 목록 주소: content://media/<저장소>/file/<번호> (번호는 사진 목록과 같다. 사진인지는 조회해 봐야 안다.)
     * - 다른 앱의 주소 안에 갤러리 주소가 통째로 들어 있는 경우(구글 포토)
     *
     * 주소 앞의 사용자 번호(`0@media`)는 이 앱이 도는 사용자([ownUserId])와 같을 때만 받는다.
     * 다른 사용자(업무 프로필·보안 폴더)의 갤러리는 다른 갤러리이고, 같은 번호가 다른 사진일 수 있다.
     */
    fun galleryImageId(uri: Uri, ownUserId: Int): Long? =
        direct(uri, ownUserId) ?: uri.pathSegments.firstNotNullOfOrNull { segment ->
            if (segment.startsWith("content://")) direct(Uri.parse(segment), ownUserId) else null
        }

    private fun direct(uri: Uri, ownUserId: Int): Long? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.host != MediaStore.AUTHORITY) return null
        val user = uri.userInfo
        if (user != null && user.toIntOrNull() != ownUserId) return null
        val path = uri.pathSegments
        // 시스템 내장 이미지는 번호 체계가 다른 별도 목록이다.
        if (path.isEmpty() || path[0] == MediaStore.VOLUME_INTERNAL) return null
        return when {
            path.size == 4 && path[1] == "images" && path[2] == "media" -> path[3].toLongOrNull()
            path.size == 3 && path[1] == "file" -> path[2].toLongOrNull()
            else -> null
        }
    }
}

/**
 * 넘겨받은 사진의 원본을 시스템 갤러리에서 찾는다. **확실할 때만** 원본으로 보고, 조금이라도 불확실하면 사본으로 저장하게 한다
 * (넘겨받은 사진이 아닌 다른 사진의 이름을 바꾸는 일은 절대 없어야 한다).
 *
 * 1. 주소가 갤러리 사진을 가리키고([SharedUris]), 넘겨준 앱이 알려 준 파일 이름이 그 사진의 이름과 같으면 원본이다.
 *    조회는 이 앱이 평소 쓰는 주소로 다시 하므로, 이 앱이 볼 수 없는 사진은 원본이 될 수 없다.
 * 2. 아니면 이름(과 크기)이 같은 갤러리 사진 가운데 내용이 처음부터 끝까지 똑같은 것이 정확히 한 장일 때 그것이 원본이다.
 */
class MediaStoreSharedResolver(
    private val resolver: ContentResolver,
    private val media: MediaGateway,
    private val ownUserId: Int,
    /**
     * 갤러리 사진을 위치 정보를 지우지 않은 원본 그대로 읽을 수 있는지(위치 정보 접근 권한).
     * 없으면 시스템이 위치를 지운 내용을 줘서, 위치가 기록된 사진은 내용이 어긋나 보인다.
     */
    private val canReadOriginals: () -> Boolean,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val now: () -> Long = System::currentTimeMillis,
) : SharedPhotoResolver {
    /** 넘겨준 앱이 알려 준 정보. 알려 주지 않은 것은 null. */
    private class Described(val name: String?, val size: Long?)

    override suspend fun resolve(sharedUri: String): Photo? = withContext(Dispatchers.IO) {
        val shared = Uri.parse(sharedUri)
        val described = describe(shared)
        original(shared, described) ?: copy(shared, described)
    }

    private fun describe(shared: Uri): Described = try {
        resolver.query(shared, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getString)
            val size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getLong)
            Described(name?.takeIf { it.isNotBlank() }, size?.takeIf { it > 0 })
        }
    } catch (_: Exception) {
        null
    } ?: Described(null, null)

    private suspend fun original(shared: Uri, described: Described): Photo? {
        // 이름을 모르면 확인할 길이 없다.
        val name = described.name ?: return null
        SharedUris.galleryImageId(shared, ownUserId)?.let { id ->
            val all = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val found = gallery { media.find(ContentUris.withAppendedId(all, id).toString()) }
            if (found != null && found.name == name) return found
        }
        val candidates = gallery { media.findByName(name, described.size) }.orEmpty()
        if (candidates.isEmpty() || candidates.size > MAX_CANDIDATES) return null
        return candidates.filter { sameContent(shared, Uri.parse(it.uri)) }.singleOrNull()
    }

    /** 갤러리 조회. 사진 접근 권한이 없거나 저장소를 읽을 수 없으면 "못 찾음"으로 친다. */
    private suspend fun <T> gallery(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun sameContent(shared: Uri, candidate: Uri): Boolean = try {
        val asIs = if (canReadOriginals()) MediaStore.setRequireOriginal(candidate) else candidate
        val a = resolver.openInputStream(shared)
        val b = resolver.openInputStream(asIs)
        if (a == null || b == null) {
            a?.close()
            b?.close()
            false
        } else {
            a.use { x -> b.use { y -> sameBytes(x, y) } }
        }
    } catch (_: Exception) {
        false
    }

    /** 원본을 찾지 못한 사진을 "사본으로 저장할 사진"으로 만든다. 이미지가 아니거나 열 수 없으면 null. */
    private fun copy(shared: Uri, described: Described): Photo? {
        val kind = try {
            resolver.getType(shared)
        } catch (_: Exception) {
            null
        }
        // 경로가 섞여 와도 파일 이름만 쓴다.
        var name = described.name?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_NAME
        val extension = FileNames.split(name).second
        val isImage = kind?.startsWith("image/") == true
        when {
            extension.isEmpty() -> name += (if (isImage) extensionOf(kind) else null) ?: return null
            !isImage && ImageTypes.mimeOf(extension) == null -> return null
        }
        val taken = try {
            val input = resolver.openInputStream(shared) ?: return null
            input.use { takenTime(it) }
        } catch (_: Exception) {
            // 열 수 없는 사진은 분석도 저장도 할 수 없다.
            return null
        }
        return Photo(
            uri = shared.toString(), name = name, folderKey = CopyFolder.KEY, albumName = CopyFolder.ALBUM,
            // 사본의 날짜: 사진 안에 기록된 촬영 시각, 없으면 지금.
            takenMs = taken ?: now(), modifiedSec = 0, addedSec = 0, copy = true,
        )
    }

    private fun extensionOf(kind: String?): String? =
        ImageTypes.extensionOf(kind) ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(kind)?.takeIf { it.isNotBlank() }?.let { ".$it" }

    /** 사진 안에 기록된 촬영 시각. 기록이 없거나 읽을 수 없는 형식이면 null. */
    private fun takenTime(input: InputStream): Long? = try {
        val exif = ExifInterface(input)
        parseExifTime(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), zone)
            ?: parseExifTime(exif.getAttribute(ExifInterface.TAG_DATETIME), zone)
    } catch (_: Exception) {
        null
    } catch (_: StackOverflowError) {
        // 깨진 사진 정보가 읽는 코드를 끝없이 돌게 하는 경우.
        null
    }

    private companion object {
        /** 이름이 같은 사진이 이보다 많으면(예: 이름이 모두 image.jpg) 일일이 견주지 않는다. */
        const val MAX_CANDIDATES = 20
        const val DEFAULT_NAME = "넘겨받은 사진"
    }
}

/** 두 흐름의 내용이 처음부터 끝까지 똑같은지. 한 번에 얼마씩 읽히는지와는 상관없다. */
internal fun sameBytes(a: InputStream, b: InputStream): Boolean {
    val x = ByteArray(BUFFER)
    val y = ByteArray(BUFFER)
    while (true) {
        val n = fill(a, x)
        if (n != fill(b, y)) return false
        if (n == 0) return true
        for (i in 0 until n) if (x[i] != y[i]) return false
        if (n < BUFFER) return true
    }
}

private const val BUFFER = 64 * 1024

/** [buffer]를 채울 수 있는 만큼 채우고 채운 길이를 돌려준다. 끝에 닿았을 때만 덜 채워진다. */
private fun fill(stream: InputStream, buffer: ByteArray): Int {
    var filled = 0
    while (filled < buffer.size) {
        val read = stream.read(buffer, filled, buffer.size - filled)
        if (read < 0) break
        filled += read
    }
    return filled
}

private val EXIF_TIME = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss")

/** 사진 정보의 촬영 시각("2026:11:03 14:22:10", 시간대 없음)을 폰의 시간대로 읽는다. 비었거나 말이 안 되면 null. */
internal fun parseExifTime(text: String?, zone: ZoneId): Long? {
    val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return try {
        val time = LocalDateTime.parse(value, EXIF_TIME)
        if (time.year < 1970) null else time.atZone(zone).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}
