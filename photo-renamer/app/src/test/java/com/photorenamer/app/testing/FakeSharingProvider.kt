package com.photorenamer.app.testing

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * 사진을 넘겨주는 "다른 앱" 흉내(메신저·파일 관리 앱·클라우드 앱 등).
 * 주소 전체를 열쇠로 삼아, 어떤 모양의 주소든 흉내 낼 수 있다.
 */
class FakeSharingProvider : ContentProvider() {
    class Item(
        val file: File,
        /** 넘겨준 앱이 알려 주는 파일 이름. 알려 주지 않으면 null. */
        val name: String?,
        val mime: String? = "image/jpeg",
        /** 크기를 알려 주는지. */
        val reportsSize: Boolean = true,
    )

    val items = HashMap<String, Item>()

    /** 사진을 하나 올려 두고 그 주소를 돌려준다. */
    fun put(uri: String, item: Item): String {
        items[uri] = item
        return uri
    }

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(columns)
        val item = items[uri.toString()] ?: return cursor
        cursor.addRow(
            columns.map { column ->
                when (column) {
                    OpenableColumns.DISPLAY_NAME -> item.name
                    OpenableColumns.SIZE -> if (item.reportsSize) item.file.length() else null
                    else -> null
                }
            },
        )
        return cursor
    }

    override fun getType(uri: Uri): String? = items[uri.toString()]?.mime

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val item = items[uri.toString()] ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(item.file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int =
        throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = throw UnsupportedOperationException()
}
