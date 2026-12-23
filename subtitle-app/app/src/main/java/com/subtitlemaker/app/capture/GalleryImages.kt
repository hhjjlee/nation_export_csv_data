package com.subtitlemaker.app.capture

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** 캡처한 그림과 GIF를 갤러리의 Pictures/SubtitleApp 폴더에 저장한다. */
class GalleryImages(private val context: Context) {

    /** [write]가 쓴 내용을 [name]으로 저장한다. 쓰다가 실패하거나 그만두면 쓰다 만 파일은 지운다. */
    fun save(name: String, mime: String, write: (OutputStream) -> Unit): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: throw IOException("갤러리에 저장하지 못했어요.")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("갤러리에 저장하지 못했어요.")).buffered().use(write)
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            } catch (e: Throwable) {
                resolver.delete(uri, null, null)
                throw e
            }
            return uri
        }
        // Android 9 이하: 권한 없이 쓸 수 있는 앱 전용 Pictures 폴더에 둔다.
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), FOLDER).apply { mkdirs() }
        val target = unused(dir, name)
        try {
            target.outputStream().buffered().use(write)
        } catch (e: Throwable) {
            target.delete()
            throw e
        }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
        return Uri.fromFile(target)
    }

    /** 같은 이름이 있으면 "이름 (2).png"처럼 번호를 붙인다. */
    private fun unused(dir: File, name: String): File {
        val first = File(dir, name)
        if (!first.exists()) return first
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (true) {
            val f = File(dir, "$base ($n)$ext")
            if (!f.exists()) return f
            n++
        }
    }

    companion object {
        const val FOLDER = "SubtitleApp"

        /** 안내 글에 쓰는 저장 자리. */
        const val WHERE = "갤러리의 Pictures/SubtitleApp 폴더"
    }
}
