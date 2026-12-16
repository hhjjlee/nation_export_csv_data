package com.subtitlemaker.app.gif

/**
 * 한 장의 색을 GIF가 담을 수 있는 수(최대 256)로 줄인다. 색이 그보다 적으면 그대로 쓰고(화질 손실 없음),
 * 많으면 색 공간을 픽셀 수가 비슷하게 나뉘도록 쪼갠다(median cut).
 */
internal object ColorQuantizer {
    fun palette(pixels: IntArray, maxColors: Int): GifPalette {
        exactColors(pixels, maxColors)?.let { return GifPalette(it, exact = true) }
        return GifPalette(medianCut(pixels, maxColors), exact = false)
    }

    /** 색이 [maxColors]개 이하면 나온 순서대로, 넘으면 null. */
    private fun exactColors(pixels: IntArray, maxColors: Int): IntArray? {
        val slots = IntArray(SET_SIZE) { -1 }
        val found = IntArray(maxColors)
        var n = 0
        for (p in pixels) {
            val c = p and 0xFFFFFF
            var i = slot(c)
            while (slots[i] >= 0 && slots[i] != c) i = (i + 1) and (SET_SIZE - 1)
            if (slots[i] < 0) {
                if (n == maxColors) return null
                slots[i] = c
                found[n++] = c
            }
        }
        return found.copyOf(n)
    }

    private fun medianCut(pixels: IntArray, maxColors: Int): IntArray {
        // 색을 채널마다 5비트(32단계)로 묶어 센다.
        val count = IntArray(BINS)
        val sumR = IntArray(BINS)
        val sumG = IntArray(BINS)
        val sumB = IntArray(BINS)
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val k = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            count[k]++
            sumR[k] += r
            sumG[k] += g
            sumB[k] += b
        }
        val bins = IntArray(BINS)
        var n = 0
        for (k in 0 until BINS) if (count[k] > 0) bins[n++] = k

        // 상자: bins[lo until hi].
        val lo = IntArray(maxColors)
        val hi = IntArray(maxColors)
        hi[0] = n
        var boxes = 1
        while (boxes < maxColors) {
            var best = -1
            var bestScore = -1L
            var bestAxis = 0
            for (i in 0 until boxes) {
                if (hi[i] - lo[i] < 2) continue
                val (axis, range) = longestAxis(bins, lo[i], hi[i])
                var pop = 0L
                for (j in lo[i] until hi[i]) pop += count[bins[j]]
                val score = pop * range
                if (score > bestScore) {
                    bestScore = score
                    best = i
                    bestAxis = axis
                }
            }
            if (best < 0) break
            val from = lo[best]
            val to = hi[best]
            sortByAxis(bins, from, to, bestAxis)
            var total = 0L
            for (j in from until to) total += count[bins[j]]
            var acc = 0L
            var cut = from + 1
            for (j in from until to - 1) {
                acc += count[bins[j]]
                cut = j + 1
                if (acc * 2 >= total) break
            }
            lo[boxes] = cut
            hi[boxes] = to
            hi[best] = cut
            boxes++
        }
        return IntArray(boxes) { i ->
            var c = 0L
            var r = 0L
            var g = 0L
            var b = 0L
            for (j in lo[i] until hi[i]) {
                val k = bins[j]
                c += count[k]
                r += sumR[k]
                g += sumG[k]
                b += sumB[k]
            }
            (((r / c).toInt()) shl 16) or (((g / c).toInt()) shl 8) or (b / c).toInt()
        }
    }

    private fun coord(bin: Int, axis: Int): Int = (bin shr (10 - 5 * axis)) and 31

    /** 상자에서 색이 가장 넓게 퍼진 채널(0 빨강, 1 초록, 2 파랑)과 그 폭. */
    private fun longestAxis(bins: IntArray, from: Int, to: Int): Pair<Int, Int> {
        var bestAxis = 0
        var bestRange = -1
        for (axis in 0..2) {
            var mn = 31
            var mx = 0
            for (j in from until to) {
                val v = coord(bins[j], axis)
                if (v < mn) mn = v
                if (v > mx) mx = v
            }
            if (mx - mn > bestRange) {
                bestRange = mx - mn
                bestAxis = axis
            }
        }
        return bestAxis to bestRange
    }

    private fun sortByAxis(bins: IntArray, from: Int, to: Int, axis: Int) {
        // 정렬 열쇠를 위쪽 비트에 얹어 정렬한 뒤 아래 15비트(색 묶음 번호)만 되돌린다.
        for (j in from until to) bins[j] = (coord(bins[j], axis) shl 15) or bins[j]
        bins.sort(from, to)
        for (j in from until to) bins[j] = bins[j] and (BINS - 1)
    }

    private fun slot(color: Int): Int = (color * -0x61c88647) ushr (32 - SET_BITS)

    private const val BINS = 32768
    private const val SET_BITS = 10
    private const val SET_SIZE = 1 shl SET_BITS
}

/** 줄인 색 목록([colors], RGB)과 픽셀을 그 번호로 바꾸는 법. */
internal class GifPalette(val colors: IntArray, private val exact: Boolean) {
    /** 색 표 크기는 2의 [bits]제곱(GIF 규칙). 색이 하나여도 2칸은 쓴다. */
    val bits: Int = generateSequence(1) { it + 1 }.first { (1 shl it) >= colors.size }

    private val exactSlots = if (exact) IntArray(SET_SIZE) { -1 } else IntArray(0)
    private val exactIndex = if (exact) ByteArray(SET_SIZE) else ByteArray(0)
    private val nearest = if (exact) ShortArray(0) else ShortArray(BINS) { -1 }

    init {
        if (exact) {
            colors.forEachIndexed { index, c ->
                var i = slot(c)
                while (exactSlots[i] >= 0) i = (i + 1) and (SET_SIZE - 1)
                exactSlots[i] = c
                exactIndex[i] = index.toByte()
            }
        }
    }

    /**
     * [pixels](가로 [width])의 색 번호를 [out]에 쓴다. [dither]면 줄인 색으로 생긴 오차를 옆·아래 픽셀에 나눠 줘
     * 색 띠가 덜 보이게 한다(Floyd–Steinberg). 색을 줄이지 않았으면(원래 256색 이하) 디더는 하지 않는다.
     */
    fun map(pixels: IntArray, width: Int, out: ByteArray, dither: Boolean) {
        if (exact) {
            for (p in pixels.indices) out[p] = exactIndexOf(pixels[p] and 0xFFFFFF)
            return
        }
        if (!dither) {
            for (p in pixels.indices) {
                val c = pixels[p]
                out[p] = nearestIndex((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF).toByte()
            }
            return
        }
        val height = pixels.size / width
        // 오차는 16배 한 값으로 들고 다닌다(양옆에 한 칸씩 여유).
        var cur = IntArray((width + 2) * 3)
        var next = IntArray((width + 2) * 3)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val c = pixels[y * width + x]
                val e = (x + 1) * 3
                val r = (((c shr 16) and 0xFF) + cur[e] / 16).coerceIn(0, 255)
                val g = (((c shr 8) and 0xFF) + cur[e + 1] / 16).coerceIn(0, 255)
                val b = ((c and 0xFF) + cur[e + 2] / 16).coerceIn(0, 255)
                val index = nearestIndex(r, g, b)
                out[y * width + x] = index.toByte()
                val chosen = colors[index]
                val er = r - ((chosen shr 16) and 0xFF)
                val eg = g - ((chosen shr 8) and 0xFF)
                val eb = b - (chosen and 0xFF)
                spread(cur, e + 3, er, eg, eb, 7)
                spread(next, e - 3, er, eg, eb, 3)
                spread(next, e, er, eg, eb, 5)
                spread(next, e + 3, er, eg, eb, 1)
            }
            val t = cur
            cur = next
            next = t
            next.fill(0)
        }
    }

    private fun spread(row: IntArray, at: Int, er: Int, eg: Int, eb: Int, weight: Int) {
        row[at] += er * weight
        row[at + 1] += eg * weight
        row[at + 2] += eb * weight
    }

    private fun exactIndexOf(color: Int): Byte {
        var i = slot(color)
        while (exactSlots[i] != color) i = (i + 1) and (SET_SIZE - 1)
        return exactIndex[i]
    }

    /** 가장 가까운 색의 번호. 비슷한 색(채널마다 8단계 묶음)은 한 번만 찾고 기억해 둔다. */
    private fun nearestIndex(r: Int, g: Int, b: Int): Int {
        val k = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
        val cached = nearest[k].toInt()
        if (cached >= 0) return cached
        // 묶음의 가운데 색으로 찾는다(누가 먼저 왔는지에 따라 결과가 달라지지 않게).
        val cr = (r and 0xF8) + 4
        val cg = (g and 0xF8) + 4
        val cb = (b and 0xF8) + 4
        var best = 0
        var bestDistance = Int.MAX_VALUE
        for (i in colors.indices) {
            val c = colors[i]
            val dr = cr - ((c shr 16) and 0xFF)
            val dg = cg - ((c shr 8) and 0xFF)
            val db = cb - (c and 0xFF)
            val d = dr * dr + dg * dg + db * db
            if (d < bestDistance) {
                bestDistance = d
                best = i
            }
        }
        nearest[k] = best.toShort()
        return best
    }

    private fun slot(color: Int): Int = (color * -0x61c88647) ushr (32 - SET_BITS)

    private companion object {
        const val BINS = 32768
        const val SET_BITS = 10
        const val SET_SIZE = 1 shl SET_BITS
    }
}
