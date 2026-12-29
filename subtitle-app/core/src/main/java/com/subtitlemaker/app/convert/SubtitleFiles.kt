package com.subtitlemaker.app.convert

import com.subtitlemaker.app.model.Segment

enum class SubtitleFormat(val ext: String, val mime: String, val label: String) {
    SRT("srt", "application/x-subrip", "SRT"),
    VTT("vtt", "text/vtt", "VTT (웹)"),
    ASS("ass", "text/x-ssa", "ASS"),
    SMI("smi", "application/smil", "SMI (한국 플레이어)"),
}

/** 자막 파일 읽기·쓰기: SRT·VTT·ASS(SSA)·SMI. 글은 [Segment.source]에 담고 여러 줄은 \n으로 잇는다. */
object SubtitleFiles {
    private val SRT_TIME = Regex("""(\d+):(\d{1,2}):(\d{1,2})[,.](\d{1,3})""")
    private val VTT_TIME = Regex("""(?:(\d+):)?(\d{1,2}):(\d{1,2})\.(\d{1,3})""")
    private val ARROW = Regex("""^\s*(\S+)\s*-->\s*(\S+)""")
    private val TAG = Regex("""<[^>]*>""")

    fun detect(text: String): SubtitleFormat {
        val head = text.trimStart('\uFEFF', ' ', '\n', '\r', '\t').take(200)
        return when {
            head.startsWith("WEBVTT") -> SubtitleFormat.VTT
            head.contains("<SAMI", ignoreCase = true) || head.contains("<SYNC", ignoreCase = true) -> SubtitleFormat.SMI
            head.startsWith("[Script Info]") || text.contains("\nDialogue:") || text.contains("[Events]") -> SubtitleFormat.ASS
            else -> SubtitleFormat.SRT
        }
    }

    fun parse(text: String): List<Segment> {
        val clean = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val raw = when (detect(clean)) {
            SubtitleFormat.SRT, SubtitleFormat.VTT -> parseCues(clean)
            SubtitleFormat.ASS -> parseAss(clean)
            SubtitleFormat.SMI -> parseSmi(clean)
        }
        return raw.filter { it.second > it.first && it.third.isNotBlank() }
            .sortedBy { it.first }
            .mapIndexed { i, (s, e, t) -> Segment(i, s, e, t) }
    }

    fun write(segments: List<Segment>, format: SubtitleFormat): String = buildString {
        when (format) {
            SubtitleFormat.SRT -> segments.forEachIndexed { i, s ->
                append(i + 1).append('\n').append(srtTime(s.startMs)).append(" --> ").append(srtTime(s.endMs)).append('\n')
                append(s.source.trim()).append("\n\n")
            }
            SubtitleFormat.VTT -> {
                append("WEBVTT\n\n")
                segments.forEach { s ->
                    append(srtTime(s.startMs).replace(',', '.')).append(" --> ").append(srtTime(s.endMs).replace(',', '.')).append('\n')
                    append(s.source.trim()).append("\n\n")
                }
            }
            SubtitleFormat.ASS -> {
                append("[Script Info]\nScriptType: v4.00+\nPlayResX: 1920\nPlayResY: 1080\nWrapStyle: 0\n\n")
                append("[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, ")
                append("Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n")
                append("Style: Default,Arial,64,&H00FFFFFF,&H000000FF,&H00000000,&H80000000,0,0,0,0,100,100,0,0,1,3,1,2,40,40,50,1\n\n")
                append("[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n")
                segments.forEach { s ->
                    append("Dialogue: 0,").append(assTime(s.startMs)).append(',').append(assTime(s.endMs))
                    append(",Default,,0,0,0,,").append(s.source.trim().replace("\n", "\\N")).append('\n')
                }
            }
            SubtitleFormat.SMI -> {
                append("<SAMI>\n<HEAD>\n<TITLE>Subtitle</TITLE>\n<STYLE TYPE=\"text/css\">\n<!--\nP { font-family: sans-serif; }\n")
                append(".KRCC { Name: Korean; lang: ko-KR; SAMIType: CC; }\n-->\n</STYLE>\n</HEAD>\n<BODY>\n")
                segments.forEachIndexed { i, s ->
                    append("<SYNC Start=").append(s.startMs).append("><P Class=KRCC>").append(escape(s.source.trim()).replace("\n", "<br>")).append('\n')
                    val next = segments.getOrNull(i + 1)
                    if (next == null || next.startMs > s.endMs) append("<SYNC Start=").append(s.endMs).append("><P Class=KRCC>&nbsp;\n")
                }
                append("</BODY>\n</SAMI>\n")
            }
        }
    }

    /** "movie.ko.srt" + VTT → "movie.ko.vtt". 확장자가 없으면 붙인다. */
    fun renamed(name: String, format: SubtitleFormat): String {
        val dot = name.lastIndexOf('.')
        val known = dot > 0 && name.substring(dot + 1).lowercase() in setOf("srt", "vtt", "ass", "ssa", "smi", "sami", "txt", "sub")
        return (if (known) name.substring(0, dot) else name) + "." + format.ext
    }

    private fun parseCues(text: String): List<Triple<Long, Long, String>> {
        val out = mutableListOf<Triple<Long, Long, String>>()
        val lines = text.split('\n')
        var i = 0
        while (i < lines.size) {
            val m = ARROW.find(lines[i])
            if (m == null) {
                i++
                continue
            }
            val start = cueTime(m.groupValues[1])
            val end = cueTime(m.groupValues[2])
            i++
            val body = mutableListOf<String>()
            while (i < lines.size && lines[i].isNotBlank() && ARROW.find(lines[i]) == null) body += lines[i++]
            if (start != null && end != null) out += Triple(start, end, body.joinToString("\n") { TAG.replace(it, "").trim() }.trim())
        }
        return out
    }

    private fun cueTime(t: String): Long? {
        SRT_TIME.matchEntire(t)?.let { m -> return ms(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4]) }
        VTT_TIME.matchEntire(t)?.let { m -> return ms(m.groupValues[1].ifEmpty { "0" }, m.groupValues[2], m.groupValues[3], m.groupValues[4]) }
        return null
    }

    private fun ms(h: String, m: String, s: String, frac: String) =
        ((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + frac.padEnd(3, '0').take(3).toLong()

    private fun parseAss(text: String): List<Triple<Long, Long, String>> {
        var fields = listOf("Layer", "Start", "End", "Style", "Name", "MarginL", "MarginR", "MarginV", "Effect", "Text")
        var inEvents = false
        val out = mutableListOf<Triple<Long, Long, String>>()
        for (line in text.split('\n')) {
            val l = line.trim()
            if (l.startsWith("[")) inEvents = l.equals("[Events]", ignoreCase = true)
            if (!inEvents) continue
            if (l.startsWith("Format:")) fields = l.removePrefix("Format:").split(',').map { it.trim() }
            if (!l.startsWith("Dialogue:")) continue
            val parts = l.removePrefix("Dialogue:").trim().split(',', limit = fields.size)
            fun f(name: String) = parts.getOrNull(fields.indexOfFirst { it.equals(name, ignoreCase = true) })?.trim()
            val start = f("Start")?.let(::assParse) ?: continue
            val end = f("End")?.let(::assParse) ?: continue
            val body = (parts.getOrNull(fields.indexOfFirst { it.equals("Text", ignoreCase = true) }) ?: "")
                .replace(Regex("""\{[^}]*\}"""), "").replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
            out += Triple(start, end, body.trim())
        }
        return out
    }

    private fun assParse(t: String): Long? {
        val m = Regex("""(\d+):(\d{1,2}):(\d{1,2})\.(\d{1,3})""").matchEntire(t) ?: return null
        val frac = m.groupValues[4]
        val fracMs = if (frac.length <= 2) frac.padEnd(2, '0').toLong() * 10 else frac.take(3).toLong()
        return ((m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()) * 60 + m.groupValues[3].toLong()) * 1000 + fracMs
    }

    private fun parseSmi(text: String): List<Triple<Long, Long, String>> {
        val syncs = Regex("""<SYNC[^>]*Start\s*=\s*["']?(\d+)[^>]*>""", RegexOption.IGNORE_CASE).findAll(text).toList()
        val out = mutableListOf<Triple<Long, Long, String>>()
        syncs.forEachIndexed { i, m ->
            val start = m.groupValues[1].toLong()
            val bodyEnd = syncs.getOrNull(i + 1)?.range?.first ?: Regex("""</BODY>""", RegexOption.IGNORE_CASE).find(text, m.range.last)?.range?.first ?: text.length
            val raw = text.substring(m.range.last + 1, bodyEnd)
            val body = raw.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
                .let { TAG.replace(it, "") }
                .let(::unescape)
                .split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
            if (body.isBlank()) return@forEachIndexed
            val end = syncs.getOrNull(i + 1)?.groupValues?.get(1)?.toLong() ?: (start + 3_000)
            out += Triple(start, end, body)
        }
        return out
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun unescape(s: String) = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")

    private fun srtTime(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        return "%02d:%02d:%02d,%03d".format(t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000)
    }

    private fun assTime(ms: Long): String {
        val t = ms.coerceAtLeast(0)
        return "%d:%02d:%02d.%02d".format(t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000 / 10)
    }
}
