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
        val file: File? = null,
        val mime: String = "image/jpeg",
    )

    val rows = mutableListOf<Row>()

    /** false면 사용자의 허용 없이 고치려는 상황처럼 거부한다. */
    var writable = true

    /** true면 고쳤다고 하지 않고 0을 돌려준다. */
    var ignoreUpdates = false

    /** true면 실제 시스템처럼, 사용자가 허용 창에서 허용한 사진만 고칠 수 있다. */
    var requireConsent = false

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
        require(seg.size in 3..4 && seg[1] == "images" && seg[2] == "media") { "모르는 주소: $uri" }
        val id = seg.getOrNull(3)?.toLong()
        return rows.filter { (seg[0] == MediaStore.VOLUME_EXTERNAL || it.volume == seg[0]) && (id == null || it.id == id) }
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        var hit = match(uri)
        if (selection != null) {
            require(selection == "${MediaStore.MediaColumns.RELATIVE_PATH} = ?") { "모르는 조건: $selection" }
            hit = hit.filter { it.path == selectionArgs!![0] }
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
                            else -> error("모르는 열: $column")
                        }
                    },
                )
            }
        }
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int {
        if (!writable || (requireConsent && uri !in consented)) throw SecurityException("허용받지 않은 사진")
        if (ignoreUpdates) return 0
        val row = match(uri).singleOrNull() ?: return 0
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
        val file = match(uri).singleOrNull()?.file ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = throw UnsupportedOperationException()
}
