package com.subtitlemaker.app.export

/** 영상에 입힐 자막이 화면 밖으로 나가지 않게 줄을 나눈다(띄어쓰기 기준, 너무 긴 단어는 자른다). */
object SubtitleWrap {
    fun wrap(text: String, maxChars: Int): String {
        require(maxChars > 0)
        return text.lines().joinToString("\n") { line -> wrapLine(line.trim(), maxChars) }
    }

    private fun wrapLine(line: String, max: Int): String {
        if (line.length <= max) return line
        val out = mutableListOf<String>()
        var current = StringBuilder()
        for (word in line.split(' ').filter { it.isNotEmpty() }) {
            var w = word
            while (w.length > max) {
                if (current.isNotEmpty()) {
                    out += current.toString()
                    current = StringBuilder()
                }
                out += w.take(max)
                w = w.drop(max)
            }
            if (w.isEmpty()) continue
            if (current.isEmpty()) {
                current.append(w)
            } else if (current.length + 1 + w.length <= max) {
                current.append(' ').append(w)
            } else {
                out += current.toString()
                current = StringBuilder(w)
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out.joinToString("\n")
    }
}
