package com.subtitlemaker.app.convert

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/** 만든 파일을 갤러리(동영상: Movies/SubtitleApp)나 음악 앱(소리: Music/SubtitleApp)에 넣는다. */
object MediaSaver {
    enum class Kind { VIDEO, AUDIO }

    fun save(context: Context, file: File, name: String, mime: String, kind: Kind): Uri {
        val folder = if (kind == Kind.VIDEO) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_MUSIC
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = if (kind == Kind.VIDEO) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/SubtitleApp")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: throw IOException("저장하지 못했어요.")
            try {
                (resolver.openOutputStream(uri) ?: throw IOException("저장하지 못했어요.")).use { o -> file.inputStream().use { it.copyTo(o) } }
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            return uri
        }
        val dir = File(context.getExternalFilesDir(folder), "SubtitleApp").apply { mkdirs() }
        val target = File(dir, name)
        file.copyTo(target, overwrite = true)
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
        return Uri.fromFile(target)
    }

    fun folderLabel(kind: Kind) = if (kind == Kind.VIDEO) "갤러리의 Movies/SubtitleApp" else "음악 폴더 Music/SubtitleApp"
}
