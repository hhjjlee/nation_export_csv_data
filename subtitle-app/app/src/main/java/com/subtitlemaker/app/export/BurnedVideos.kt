package com.subtitlemaker.app.export

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** 자막 입힌 동영상이 갤러리(Movies/SubtitleApp)에 아직 있는지 본다. 사용자가 지웠으면 false, 알 수 없으면 null. */
object BurnedVideos {
    fun exists(context: Context, output: JobOutput?, displayName: String): Boolean? = try {
        val uri = output?.burnedUri?.let(Uri::parse)
        when {
            uri == null -> listOf(SrtFileName.video(displayName), SrtFileName.legacyVideo(displayName))
                .map { findByName(context, it) }.let { r -> if (true in r) true else if (null in r) null else false }
            uri.scheme == "file" -> uri.path?.let { File(it).exists() }
            else -> context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.moveToFirst() }
        }
    } catch (_: Exception) {
        null
    }

    /** 만든 기록이 없을 때(이전 버전에서 만든 것): 파일 이름으로 찾는다. */
    private fun findByName(context: Context, name: String): Boolean? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.query(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf(name, "${Environment.DIRECTORY_MOVIES}/SubtitleApp%"),
                null,
            )?.use { it.moveToFirst() }
        } else {
            File(File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "SubtitleApp"), name).exists()
        }
}
