package com.subtitlemaker.app.share

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.subtitlemaker.app.app
import com.subtitlemaker.app.pipeline.JobScheduler

/** 동영상 Uri로 작업을 만들고 처리 대기열에 넣는다. 여러 개면 고른 순서대로 하나씩 처리한다. */
object JobStarter {
    suspend fun start(context: Context, uri: Uri, displayName: String?): Long = startAll(context, listOf(uri to displayName)).first()

    suspend fun startAll(context: Context, videos: List<Pair<Uri, String?>>): List<Long> {
        val ids = videos.map { (uri, displayName) ->
            val name = displayName?.takeIf { it.isNotBlank() } ?: queryDisplayName(context, uri) ?: "동영상"
            context.app.store.create(name, uri.toString())
        }
        if (ids.isNotEmpty()) JobScheduler.kick(context)
        return ids
    }

    fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull()
}
