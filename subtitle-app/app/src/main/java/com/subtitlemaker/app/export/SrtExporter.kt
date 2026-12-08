package com.subtitlemaker.app.export

import android.content.Context
import android.net.Uri
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.srt.Srt
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SrtExporter(private val context: Context) {
    /** UTF-8(BOM 포함 — 일부 플레이어가 BOM이 없으면 한글을 깨뜨린다)로 [uri]에 쓴다. */
    suspend fun write(uri: Uri, segments: List<Segment>, mode: SubtitleMode) = withContext(Dispatchers.IO) {
        val text = Srt.format(segments.sortedBy { it.startMs }, mode)
        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("파일을 열 수 없어요.")
        out.use {
            it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            it.write(text.toByteArray(Charsets.UTF_8))
        }
    }
}
