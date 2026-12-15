package com.photorenamer.desktop.files

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * PC에서 사진 한 장을 가리키는 주소([com.photorenamer.app.media.Photo.uri]에 들어가는 글).
 *
 * 폰에는 이름이 바뀌어도 그대로인 번호가 있지만 윈도우의 파일에는 그런 것이 없다. 그래서 목록을 읽은 때의
 * 폴더·이름과 함께, 이름이 바뀌어도 그대로인 표시(만든 시각 + 크기)를 적어 둔다. 나중에 이름이 달라져 있어도
 * 같은 폴더에서 표시가 같은 파일이 하나뿐이면 그 파일로 본다.
 */
data class FileRef(val folder: String, val name: String, val createdMs: Long, val size: Long) {
    fun encode(): String = "$SCHEME:$createdMs:$size:${enc(folder)}:${enc(name)}"

    companion object {
        private const val SCHEME = "pcfile"

        /** [encode]가 만든 글이 아니면 null. */
        fun decode(uri: String): FileRef? {
            val parts = uri.split(':')
            if (parts.size != 5 || parts[0] != SCHEME) return null
            val created = parts[1].toLongOrNull() ?: return null
            val size = parts[2].toLongOrNull() ?: return null
            val folder = dec(parts[3]) ?: return null
            val name = dec(parts[4]) ?: return null
            if (folder.isEmpty() || name.isEmpty()) return null
            return FileRef(folder, name, created, size)
        }

        // 한글·이모지·공백·구분 기호가 있어도 그대로 돌아오게 한다. 결과에는 ':'이 남지 않는다.
        private fun enc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8)

        private fun dec(s: String): String? = try {
            URLDecoder.decode(s, Charsets.UTF_8)
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
