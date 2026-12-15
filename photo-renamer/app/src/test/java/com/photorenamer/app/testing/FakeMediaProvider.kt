package com.photorenamer.app.testing

import android.app.PendingIntent
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.FileNotFoundException

/**
 * 시스템 갤러리(MediaStore) 흉내. 기기 없이 [com.photorenamer.app.media.MediaStoreGateway]를 돌려 보려고 쓴다.
 * 실제 시스템처럼, 같은 폴더에 같은 이름이 있으면 덮어쓰지 않고 " (1)"을 붙인다.
 * 주소 모양: content://media/<저장소>/images/media[/<번호>]. 저장소가 external이면 모든 저장소를 뜻한다.
 *
 * 새 사진 등록(사본 저장)도 흉내 낸다: 등록 → 내용 쓰기 → "작성 완료"로 바꾸기. 실제 시스템처럼
 * 이미지가 아닌 종류는 거절하고, 이름의 확장자가 종류와 맞지 않으면 맞는 확장자를 덧붙이며,
 * 작성 중인 사진은 조회에 나오지 않는다. 앱이 직접 등록한 사진은 허용 창 없이 고치고 지울 수 있다.
 */
class FakeMediaProvider : ContentProvider() {
    class Row(
        val id: Long,
        var name: String?,
        val path: String,
        val volume: String = MediaStore.VOLUME_EXTERNAL_PRIMARY,
        val bucket: String? = path.trimEnd('/').substringAfterLast('/'),
        val taken: Long? = null,
        val modified: Long = 0,
        val added: Long = 0,
        var file: File? = null,
        val mime: String = "image/jpeg",
        /** 작성 중(아직 내용을 쓰는 중)이면 true. */
        var pending: Boolean = false,
        /** 이 앱이 직접 등록한 사진이면 true. */
        val own: Boolean = false,
        /** false면 이미지가 아닌 파일(문서 등)이다. 사진 목록에는 나오지 않고 파일 목록 주소로만 보인다. */
        val image: Boolean = true,
        /**
         * 위치 정보가 기록된 사진이면, 위치를 지운 내용. 실제 시스템처럼 "원본 그대로"를 요청하지 않은 앱에게는 이것을 준다.
         * (크기는 원본과 같다.)
         */
        val redacted: File? = null,
        /**
         * 이 앱의 사진 접근 범위 밖의 사진이면 true("선택한 사진만 허용"에서 빠졌거나 권한이 없다).
         * 목록 조회에는 나오지 않고, 다른 앱이 읽을 권한을 넘겨준 바로 그 주소([granted])로 물을 때만 보인다.
         */
        val hidden: Boolean = false,
    )

    val rows = mutableListOf<Row>()

    /** 다른 앱이 공유하면서 읽을 권한을 넘겨준 주소. 실제 시스템처럼 글자까지 같은 주소에만 통한다. */
    val granted = mutableSetOf<Uri>()

    /** false면 사용자의 허용 없이 고치려는 상황처럼 거부한다. */
    var writable = true

    /** true면 고쳤다고 하지 않고 0을 돌려준다. */
    var ignoreUpdates = false

    /** true면 실제 시스템처럼, 사용자가 허용 창에서 허용한 사진만 고칠 수 있다. */
    var requireConsent = false

    /** true면 새 사진의 내용을 쓰려 할 때 실패한다(저장 공간 부족 등). */
    var failWrite = false

    /** true면 "작성 완료"로 바꾸려 할 때 실패한다. */
    var failPublish = false

    /** true면 조회를 거부한다(사진 접근 권한이 없는 상황). */
    var denyQueries = false

    /** 앱이 수정 허용을 요청한 사진 묶음들(요청한 순서대로). */
    val consentRequests = mutableListOf<List<Uri>>()
    private val consented = mutableSetOf<Uri>()

    /** 사용자가 마지막 허용 창에서 [허용]을 누른 것으로 한다. */
    fun allowLastRequest() {
        consented += consentRequests.last()
    }

    /** MediaStore.createWriteRequest가 시스템에 보내는 요청을 받아, 허용 창을 띄울 수 있는 것(PendingIntent)을 돌려준다. */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "create_write_request") return null
        val clip = extras!!.getParcelable("clip_data", ClipData::class.java)!!
        consentRequests += (0 until clip.itemCount).map { clip.getItemAt(it).uri }
        val window = PendingIntent.getActivity(
            context, consentRequests.size, Intent("com.photorenamer.test.CONSENT"), PendingIntent.FLAG_IMMUTABLE,
        )
        return Bundle().apply { putParcelable("result", window) }
    }

    override fun onCreate() = true

    private fun match(uri: Uri): List<Row> {
        val seg = uri.pathSegments
        // 파일 목록 주소(content://media/<저장소>/file/<번호>): 이미지가 아닌 파일도 보인다.
        val files = seg.size in 2..3 && seg[1] == "file"
        require(files || (seg.size in 3..4 && seg[1] == "images" && seg[2] == "media")) { "모르는 주소: $uri" }
        val id = seg.getOrNull(if (files) 2 else 3)?.toLong()
        return rows.filter {
            (files || it.image) && (seg[0] == MediaStore.VOLUME_EXTERNAL || it.volume == seg[0]) && (id == null || it.id == id) &&
                (!it.hidden || uri in granted)
        }
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        if (denyQueries) throw SecurityException("사진 접근 권한 없음")
        // 작성 중인 사진은 조회에 나오지 않는다.
        var hit = match(uri).filter { !it.pending }
        val args = selectionArgs.orEmpty()
        when (selection) {
            null -> {}
            "${MediaStore.MediaColumns._ID} = ?" -> hit = hit.filter { it.id == args[0].toLong() }
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?" -> hit = hit.filter { it.path == args[0] }
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?" -> hit = hit.filter { it.name == args[0] }
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.SIZE} = ?" ->
                hit = hit.filter { it.name == args[0] && it.file?.length() == args[1].toLong() }
            else -> error("모르는 조건: $selection")
        }
        val columns = projection ?: arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        return MatrixCursor(columns).apply {
            hit.forEach { r ->
                addRow(
                    columns.map { column ->
                        when (column) {
                            MediaStore.MediaColumns._ID -> r.id
                            MediaStore.MediaColumns.DISPLAY_NAME -> r.name
                            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME -> r.bucket
                            MediaStore.MediaColumns.RELATIVE_PATH -> r.path
                            MediaStore.MediaColumns.VOLUME_NAME -> r.volume
                            MediaStore.MediaColumns.DATE_TAKEN -> r.taken
                            MediaStore.MediaColumns.DATE_MODIFIED -> r.modified
                            MediaStore.MediaColumns.DATE_ADDED -> r.added
                            MediaStore.MediaColumns.SIZE -> r.file?.length()
                            MediaStore.MediaColumns.MIME_TYPE -> r.mime
                            else -> error("모르는 열: $column")
                        }
                    },
                )
            }
        }
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
        val row = match(uri).singleOrNull() ?: return 0
        if (!row.own && (!writable || (requireConsent && uri !in consented))) throw SecurityException("허용받지 않은 사진")
        if (values?.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 0) {
            if (failPublish) throw IllegalStateException("작성 완료로 바꾸지 못함")
            row.pending = false
            return 1
        }
        if (ignoreUpdates) return 0
        val wanted = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: return 0
        row.name = unique(row, wanted)
        return 1
    }

    private fun unique(row: Row, wanted: String): String {
        fun taken(name: String) = rows.any { it !== row && it.volume == row.volume && it.path == row.path && it.name.equals(name, ignoreCase = true) }
        if (!taken(wanted)) return wanted
        val stem = wanted.substringBeforeLast('.')
        val ext = wanted.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var n = 1
        while (taken("$stem ($n)$ext")) n++
        return "$stem ($n)$ext"
    }

    override fun getType(uri: Uri): String? = match(uri).singleOrNull()?.mime

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val row = match(uri).singleOrNull() ?: throw FileNotFoundException(uri.toString())
        if (mode.startsWith("r") && !mode.contains('w')) {
            val asIs = uri.getQueryParameter("requireOriginal") == "1"
            val file = (if (asIs) row.file else row.redacted ?: row.file) ?: throw FileNotFoundException(uri.toString())
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        if (!row.own) throw SecurityException("허용받지 않은 사진")
        if (failWrite) throw FileNotFoundException("쓸 수 없음")
        val flags = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        return ParcelFileDescriptor.open(row.file!!, flags)
    }

    private var nextId = 50_000L

    /** 새 사진을 등록한다. 실제 시스템의 규칙 가운데 이 앱에 영향을 주는 것만 흉내 낸다. */
    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        val seg = uri.pathSegments
        require(seg.size == 3 && seg[1] == "images" && seg[2] == "media") { "모르는 주소: $uri" }
        val mime = values?.getAsString(MediaStore.MediaColumns.MIME_TYPE)
        require(mime != null && mime.startsWith("image/")) { "이미지가 아닌 종류는 등록할 수 없음: $mime" }
        var name = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: "${System.currentTimeMillis()}"
        // 이름의 확장자가 종류와 맞지 않으면 맞는 확장자를 덧붙인다.
        val fits = EXTENSIONS[mime].orEmpty()
        if (name.substringAfterLast('.', "").lowercase() !in fits) name += "." + (fits.firstOrNull() ?: "jpg")
        val id = nextId++
        val row = Row(
            id = id, name = null, path = values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH) ?: "Pictures/",
            volume = seg[0], file = File(context!!.cacheDir, "media-$id"), mime = mime,
            pending = values.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 1, own = true,
        )
        row.name = unique(row, name)
        rows += row
        return uri.buildUpon().appendPath(id.toString()).build()
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int {
        val row = match(uri).singleOrNull() ?: return 0
        if (!row.own) throw SecurityException("허용받지 않은 사진")
        row.file?.delete()
        rows -= row
        return 1
    }

    private companion object {
        val EXTENSIONS = mapOf(
            "image/jpeg" to listOf("jpg", "jpeg"),
            "image/png" to listOf("png"),
            "image/webp" to listOf("webp"),
            "image/gif" to listOf("gif"),
            "image/heic" to listOf("heic"),
        )
    }
}
