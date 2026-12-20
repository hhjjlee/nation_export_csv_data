package com.subtitlemaker.app.cut

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns

/** 정렬에 쓰는 동영상 정보(크기·수정한 때·찍은 때). 읽지 못한 값은 0. 느리므로 IO 스레드에서. */
object SourceInfo {
    fun fill(context: Context, source: CutSource): CutSource {
        val uri = Uri.parse(source.uri)
        val size = query(context, uri, OpenableColumns.SIZE)
        val modified = query(context, uri, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        val taken = try {
            MediaMetadataRetriever().run {
                try {
                    setDataSource(context, uri)
                    MediaDate.parse(extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
                } finally {
                    release()
                }
            }
        } catch (_: Exception) {
            0L
        }
        return source.copy(sizeBytes = size, modifiedAt = modified, takenAt = taken)
    }

    /** 이미 읽어 둔 정보가 있는지. */
    fun known(source: CutSource): Boolean = source.sizeBytes > 0 || source.modifiedAt > 0 || source.takenAt > 0

    private fun query(context: Context, uri: Uri, column: String): Long = try {
        context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        } ?: 0L
    } catch (_: Exception) {
        0L
    }
}
