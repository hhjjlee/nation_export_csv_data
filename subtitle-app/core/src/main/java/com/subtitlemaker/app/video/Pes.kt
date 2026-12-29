package com.subtitlemaker.app.video

import kotlin.math.abs

/** PES 머리의 재생 시각(PTS: 90kHz, 33비트). TS·PS 모두 같은 PES 머리를 쓴다. */
object Pes {
    const val CLOCK = 90_000L
    const val WRAP = 1L shl 33

    /** 시각 칸이 없는 스트림: 묶음 체계 머리, 스트림 지도, 채움, 비공개 스트림 2, ECM·EMM, DSM-CC, H.222 E, 목록. */
    private val NO_TIMESTAMP = setOf(0xBB, 0xBC, 0xBE, 0xBF, 0xF0, 0xF1, 0xF2, 0xF8, 0xFF)

    /**
     * [p]에서 시작하는 PES(00 00 01 stream_id …)의 PTS. 머리가 [end] 전에 잘렸거나, PTS가 없거나, 표시 비트가 틀려
     * 쓰레기로 보이면 null. MPEG-2 머리와 MPEG-1 머리(채움 바이트·버퍼 크기 칸)를 모두 읽는다.
     */
    fun pts(b: ByteArray, p: Int, end: Int): Long? {
        if (p < 0 || p + 9 > end || b[p].toInt() != 0 || b[p + 1].toInt() != 0 || b[p + 2].toInt() != 1) return null
        if ((b[p + 3].toInt() and 0xFF) in NO_TIMESTAMP) return null
        var i = p + 6
        if ((b[i].toInt() and 0xC0) == 0x80) {
            if ((b[i + 1].toInt() and 0x80) == 0) return null
            return timestamp(b, i + 3, end)
        }
        var stuffing = 0
        while (i < end && b[i] == 0xFF.toByte() && stuffing < 16) {
            i++
            stuffing++
        }
        if (i < end && (b[i].toInt() and 0xC0) == 0x40) i += 2
        if (i >= end || (b[i].toInt() and 0xE0) != 0x20) return null
        return timestamp(b, i, end)
    }

    private fun timestamp(b: ByteArray, i: Int, end: Int): Long? {
        if (i + 5 > end) return null
        val b0 = b[i].toInt() and 0xFF
        val b1 = b[i + 1].toInt() and 0xFF
        val b2 = b[i + 2].toInt() and 0xFF
        val b3 = b[i + 3].toInt() and 0xFF
        val b4 = b[i + 4].toInt() and 0xFF
        if (b0 and 1 == 0 || b2 and 1 == 0 || b4 and 1 == 0) return null
        return ((b0 shr 1 and 7).toLong() shl 30) or (b1.toLong() shl 22) or ((b2 shr 1).toLong() shl 15) or
            (b3.toLong() shl 7) or (b4 shr 1).toLong()
    }

    /** 33비트에서 한 바퀴 돌아 작아진 [pts]를, 앞서 펼친 시각 [near]에 가장 가까운 값으로 펼친다. */
    fun unwrap(pts: Long, near: Long): Long {
        val base = near - Math.floorMod(near, WRAP)
        return longArrayOf(base + pts - WRAP, base + pts, base + pts + WRAP).minBy { abs(it - near) }
    }

    fun toUs(ticks: Long): Long = ticks * 1000 / 90

    /**
     * 스트림마다 처음 시각([first])과 (펼친) 마지막 시각([last])의 차이 가운데 가장 긴 것(마이크로초). 하루를 넘거나
     * 0 이하이면 믿을 수 없어 뺀다. 남는 게 없으면 null.
     */
    fun spanUs(first: Map<Int, Long>, last: Map<Int, Long>): Long? = last.mapNotNull { (id, l) ->
        val f = first[id] ?: return@mapNotNull null
        toUs(Math.floorMod(l - f, WRAP)).takeIf { it in 1..MAX_SPAN_US }
    }.maxOrNull()

    private const val MAX_SPAN_US = 24 * 3600 * 1_000_000L
}
