package com.subtitlemaker.app.export

import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 갤러리(MediaStore)를 거쳐 동영상 파일 이름을 바꾼다. 원본은 다른 앱이 만든 파일이라 안드로이드가 허락을 묻고,
 * 이 앱이 만든 자막 입힌 동영상(Movies/SubtitleApp)은 묻지 않고 바꾼다.
 */
class OriginalRenamer(context: Context) {
    private val app = context.applicationContext
    private val resolver get() = app.contentResolver

    /** 원본의 갤러리 주소(지우기와 같은 방법으로 찾는다). 못 찾으면 null. */
    suspend fun locate(sourceUri: String): Uri? = OriginalDeleter(app).locate(sourceUri)

    /** 30+: 여러 개를 한 번에 묻는 창. 29: [first]를 바꾸려다 막히면 그 확인 창. 그 밖에는 null(바로 바꾼다). */
    fun request(uris: List<Uri>, first: Pair<Uri, String>?): IntentSender? {
        if (uris.isEmpty()) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return MediaStore.createWriteRequest(resolver, uris).intentSender
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && first != null) {
            try {
                updateName(first.first, first.second)
            } catch (e: RecoverableSecurityException) {
                return e.userAction.actionIntent.intentSender
            } catch (_: Exception) {
            }
        }
        return null
    }

    /** 이름을 바꾸고 정말 바뀌었는지 본다. */
    suspend fun rename(uri: Uri, newName: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                updateName(uri, newName)
            } else {
                renameByPath(uri, newName)
            }
            nameOf(uri) == newName
        } catch (_: Exception) {
            false
        }
    }

    /** 이 앱이 만든 자막 입힌 동영상의 이름을 바꾼다. 바뀐 뒤의 주소(같거나 새 파일 주소), 못 바꾸면 null. */
    suspend fun renameOwn(uriString: String, newName: String): String? = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                val f = File(uri.path ?: return@withContext null)
                val target = File(f.parentFile, newName)
                if (!f.renameTo(target)) return@withContext null
                MediaScannerConnection.scanFile(app, arrayOf(f.absolutePath, target.absolutePath), null, null)
                Uri.fromFile(target).toString()
            } else {
                updateName(uri, newName)
                uriString.takeIf { nameOf(uri) == newName }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun updateName(uri: Uri, newName: String) {
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }, null, null)
    }

    /** 28 이하: 갤러리의 DISPLAY_NAME만 바꾸면 파일은 그대로라 실제 파일을 옮기고 기록을 고친다. */
    @Suppress("DEPRECATION")
    private fun renameByPath(uri: Uri, newName: String) {
        val path = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: return
        val f = File(path)
        val target = File(f.parentFile, newName)
        if (target.exists() || !f.renameTo(target)) return
        resolver.update(
            uri,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, target.absolutePath)
                put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
            },
            null, null,
        )
    }

    private fun nameOf(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }
}
