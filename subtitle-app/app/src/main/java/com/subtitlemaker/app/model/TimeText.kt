package com.subtitlemaker.app.model

import com.subtitlemaker.app.srt.Srt

/** 편집 화면의 시간 입력. "01:02:03,500", "1:02.5", "7.25" 모두 받는다. */
object TimeText {
    fun format(ms: Long): String = Srt.timestamp(ms)

    fun parse(input: String): Long? {
        val s = input.trim()
        if (s.isEmpty()) return null
        val parts = s.split(':')
        if (parts.size > 3) return null
        val secPart = parts.last()
        val pieces = secPart.split('.', ',')
        if (pieces.size > 2) return null
        val seconds = pieces[0].digits() ?: return null
        val millis = if (pieces.size == 2) {
            val frac = pieces[1]
            if (frac.isEmpty() || frac.length > 3) return null
            (frac.padEnd(3, '0').digits() ?: return null)
        } else {
            0L
        }
        val minutes = if (parts.size >= 2) parts[parts.size - 2].digits() ?: return null else 0L
        val hours = if (parts.size == 3) parts[0].digits() ?: return null else 0L
        if (parts.size >= 2 && seconds >= 60) return null
        if (parts.size == 3 && minutes >= 60) return null
        return ((hours * 60 + minutes) * 60 + seconds) * 1000 + millis
    }

    private fun String.digits(): Long? = if (isNotEmpty() && all { it in '0'..'9' }) toLongOrNull() else null
}
