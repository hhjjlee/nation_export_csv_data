package com.subtitlemaker.app.video

import java.util.Locale

/** 파일 앞부분의 표지로 실제 형식을 알아낸다. MP4가 아닌 파일의 오류 설명에 "그럼 무엇인지"를 보여 주는 데 쓴다. */
object ContainerSniffer {
    const val HEAD_BYTES = 16
    private const val SNIFF_BYTES = 64

    /**
     * TS 패킷 배열이나 앞부분 표지로 알아낸 형식 이름. 모르면 null. TS를 먼저 본다: TS 앞에 다른 데이터(그림 머리 등)가
     * 붙어 있으면 맨 앞 표지만으로는 다른 형식으로 잘못 보이기 때문이다. 앞에 다른 데이터가 붙은 PS는 마지막에 찾는다.
     */
    fun name(r: ByteReader): String? {
        MpegTs.layout(r)?.let { l ->
            val details = mutableListOf<String>()
            if (l.packetSize != 188) details += "${l.packetSize}바이트 패킷"
            // 192바이트 패킷은 동기 바이트 앞에 4바이트 시각 정보가 붙는 것이 정상이다.
            val lead = l.firstSync - (l.packetSize - 188)
            if (lead > 0) details += "앞에 다른 데이터 ${lead}바이트"
            return if (details.isEmpty()) "MPEG-TS" else "MPEG-TS(${details.joinToString(", ")})"
        }
        val b = ByteArray(SNIFF_BYTES)
        val n = readFully(r, b)
        signature(b.copyOf(n))?.let { return it }
        return MpegPs.find(r)?.let { "MPEG-PS(앞에 다른 데이터 ${it}바이트)" }
    }

    /** 앞 [count]바이트를 "47 40 00 10" 꼴로. 빈 파일이면 "". */
    fun hex(r: ByteReader, count: Int = HEAD_BYTES): String {
        val b = ByteArray(count)
        val n = readFully(r, b)
        return (0 until n).joinToString(" ") { String.format(Locale.ROOT, "%02X", b[it].toInt() and 0xFF) }
    }

    private fun signature(h: ByteArray): String? {
        fun at(o: Int, vararg v: Int) = h.size >= o + v.size && v.indices.all { (h[o + it].toInt() and 0xFF) == v[it] }
        fun ascii(o: Int, s: String) = at(o, *s.map { it.code }.toIntArray())
        val b0 = if (h.isNotEmpty()) h[0].toInt() and 0xFF else -1
        val b1 = if (h.size > 1) h[1].toInt() and 0xFF else -1
        return when {
            at(0, 0x1A, 0x45, 0xDF, 0xA3) -> "Matroska/WebM"
            ascii(0, "RIFF") && ascii(8, "AVI ") -> "AVI"
            ascii(0, "RIFF") && ascii(8, "WAVE") -> "WAV"
            ascii(0, "RIFF") -> "RIFF"
            ascii(0, "FLV") && at(3, 0x01) -> "FLV"
            at(0, 0x30, 0x26, 0xB2, 0x75, 0x8E, 0x66, 0xCF, 0x11) -> "ASF/WMV"
            at(0, 0x00, 0x00, 0x01, 0xBA) -> "MPEG-PS"
            at(0, 0x00, 0x00, 0x01, 0xB3) -> "MPEG 영상"
            ascii(0, "OggS") -> "Ogg"
            ascii(0, "fLaC") -> "FLAC"
            ascii(0, ".RMF") -> "RealMedia"
            ascii(0, "ID3") -> "MP3"
            b0 == 0xFF && b1 >= 0 && (b1 and 0xF6) == 0xF0 -> "AAC(ADTS)"
            b0 == 0xFF && b1 >= 0 && (b1 and 0xE0) == 0xE0 -> "MP3"
            ascii(0, "#EXTM3U") -> "재생 목록(M3U8)"
            at(0, 0x89, 0x50, 0x4E, 0x47) -> "PNG 그림"
            at(0, 0xFF, 0xD8, 0xFF) -> "JPEG 그림"
            ascii(0, "GIF8") -> "GIF 그림"
            ascii(0, "PK") && at(2, 0x03, 0x04) -> "ZIP 압축 파일"
            ascii(0, "Rar!") -> "RAR 압축 파일"
            at(0, 0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> "7z 압축 파일"
            ascii(0, "%PDF") -> "PDF 문서"
            else -> text(h)
        }
    }

    /** 글자로 된 파일(웹 문서 등): 다운로드 대신 안내 페이지가 저장된 경우. */
    private fun text(h: ByteArray): String? {
        var i = 0
        if (h.size >= 3 && (h[0].toInt() and 0xFF) == 0xEF && (h[1].toInt() and 0xFF) == 0xBB && (h[2].toInt() and 0xFF) == 0xBF) i = 3
        while (i < h.size && h[i].toInt().toChar() in " \t\r\n") i++
        val s = String(h, i, h.size - i, Charsets.ISO_8859_1).lowercase(Locale.ROOT)
        return when {
            s.startsWith("<!doctype html") || s.startsWith("<html") || s.startsWith("<head") -> "웹 문서(HTML)"
            s.startsWith("<?xml") -> "XML 문서"
            s.startsWith("{") || s.startsWith("[") -> "텍스트(JSON)"
            else -> null
        }
    }

    private fun readFully(r: ByteReader, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = r.readAt(total.toLong(), buf, total, buf.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }
}
