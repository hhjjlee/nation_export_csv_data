package com.subtitlemaker.app.convert

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/** 사용자가 고른 폴더(문서 트리) 안의 파일 목록과 이름 바꾸기. 하위 폴더는 다루지 않는다. */
object FolderFiles {
    data class Entry(val uri: Uri, val name: String, val mime: String, val canRename: Boolean)

    /** 바꾼 결과: 성공한 것(새 주소, 예전 이름)과 실패 메시지. */
    data class Outcome(val done: List<Pair<Entry, String>>, val failures: List<String>)

    private val SUBTITLE_EXT = setOf("srt", "vtt", "ass", "ssa", "smi", "sami", "sub", "txt")

    fun isVideo(e: Entry) = e.mime.startsWith("video/") || e.name.substringAfterLast('.', "").lowercase() in
        setOf("mp4", "mkv", "avi", "wmv", "mov", "m4v", "webm", "flv", "asf", "ts", "3gp", "mpg", "mpeg", "rm", "rmvb")

    fun isSubtitle(e: Entry) = e.name.substringAfterLast('.', "").lowercase() in SUBTITLE_EXT

    fun list(context: Context, tree: Uri): List<Entry> {
        val parent = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_FLAGS,
        )
        val out = mutableListOf<Entry>()
        context.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val mime = c.getString(2) ?: ""
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val flags = c.getInt(3)
                out += Entry(
                    DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)),
                    c.getString(1) ?: continue,
                    mime,
                    flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME != 0,
                )
            }
        } ?: throw IOException("폴더를 읽지 못했어요.")
        return out
    }

    /**
     * [plan]의 (파일, 새 이름)대로 바꾼다. 서로 이름을 맞바꾸는 경우(a→b, b→a)에도 겹치지 않게
     * 먼저 모두 임시 이름으로 바꾼 뒤 새 이름으로 바꾼다.
     */
    fun rename(context: Context, plan: List<Pair<Entry, String>>, onProgress: (Float) -> Unit): Outcome {
        val r = context.contentResolver
        val failures = mutableListOf<String>()
        val temp = mutableListOf<Triple<Entry, Uri, String>>()
        val todo = plan.filter { (e, n) -> e.name != n }
        val steps = (todo.size * 2).coerceAtLeast(1)
        var step = 0
        todo.forEachIndexed { i, (e, n) ->
            val tmpName = "~ren${System.currentTimeMillis() % 100000}_$i.${e.name.substringAfterLast('.', "tmp")}"
            val moved = runCatching { DocumentsContract.renameDocument(r, e.uri, tmpName) }.getOrNull()
            if (moved == null) failures += "${e.name}: 이름을 바꿀 수 없는 파일이에요." else temp += Triple(e, moved, n)
            step++
            onProgress(step.toFloat() / steps)
        }
        val done = mutableListOf<Pair<Entry, String>>()
        for ((e, tmp, n) in temp) {
            val final = runCatching { DocumentsContract.renameDocument(r, tmp, n) }.getOrNull()
            if (final != null) {
                done += e.copy(uri = final, name = n) to e.name
            } else {
                // 새 이름이 안 되면 원래 이름으로 되돌린다.
                val back = runCatching { DocumentsContract.renameDocument(r, tmp, e.name) }.getOrNull()
                failures += "${e.name}: '$n'(으)로 바꾸지 못했어요" + if (back == null) " (임시 이름으로 남았어요)" else ""
            }
            step++
            onProgress(step.toFloat() / steps)
        }
        return Outcome(done, failures)
    }
}
