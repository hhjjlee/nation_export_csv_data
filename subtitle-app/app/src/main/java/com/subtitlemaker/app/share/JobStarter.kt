package com.subtitlemaker.app.share

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.subtitlemaker.app.app
import com.subtitlemaker.app.pipeline.JobScheduler

/** 동영상 Uri로 작업을 만들고 바로 백그라운드 처리를 건다. */
object JobStarter {
    suspend fun start(context: Context, uri: Uri, displayName: String?): Long {
        val name = displayName?.takeIf { it.isNotBlank() } ?: queryDisplayName(context, uri) ?: "동영상"
        val id = context.app.store.create(name, uri.toString())
        JobScheduler.enqueue(context, id)
        return id
    }

    fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }
    }.getOrNull()
}
