package com.subtitlemaker.app.capture

/** 화면에서 복사해 온 장면이 쓸 만한지 본다. */
object FrameCheck {
    /** 이 값 이하인 색은 검정으로 본다(압축 잡음). */
    private const val DARK = 8

    /**
     * [pixels](ARGB)가 빈 화면인지: 전부 투명하거나 전부 검정이면 장면이 아니라 복사가 안 된 것으로 본다.
     * 정말 검은 장면일 수도 있으므로, 빈 화면이면 다른 방법으로 한 번 더 읽어 보는 데만 쓴다.
     */
    fun isBlank(pixels: IntArray): Boolean = pixels.all { p ->
        val a = p ushr 24
        a == 0 || (((p shr 16) and 0xFF) <= DARK && ((p shr 8) and 0xFF) <= DARK && (p and 0xFF) <= DARK)
    }

    /** [width]×[height] 화면에서 색을 뽑아 볼 자리들(가로세로 [grid]칸의 가운데). */
    fun samplePoints(width: Int, height: Int, grid: Int = 12): List<Pair<Int, Int>> {
        if (width <= 0 || height <= 0) return emptyList()
        val xs = (0 until grid).map { ((it + 0.5) * width / grid).toInt().coerceIn(0, width - 1) }.distinct()
        val ys = (0 until grid).map { ((it + 0.5) * height / grid).toInt().coerceIn(0, height - 1) }.distinct()
        return ys.flatMap { y -> xs.map { x -> x to y } }
    }
}
