package com.subtitlemaker.app.cut

/** 조각을 늘어놓는 기준. */
enum class CutSort(val label: String) {
    NAME("파일 이름"),
    TAKEN("찍은·만든 날짜"),
    MODIFIED("수정한 날짜"),
    SIZE("크기"),
    LENGTH("길이"),
    PICKED("고른 순서"),
}

object CutSorter {
    /**
     * [by] 기준으로 조각을 늘어놓는다. 같은 동영상에서 나온 조각들은 늘 시간 순서로 붙어 있다
     * (거꾸로 정렬해도 동영상끼리의 순서만 뒤집힌다). 길이는 조각마다 따로 잰다.
     */
    fun sort(clips: List<CutClip>, sources: List<CutSource>, by: CutSort, descending: Boolean): List<CutClip> {
        if (by == CutSort.LENGTH) {
            val c = compareBy<CutClip> { it.lengthMs }
            return clips.sortedWith(if (descending) c.reversed() else c)
        }
        val groups = clips.groupBy { it.source }.mapValues { (_, list) -> list.sortedBy { it.startMs } }
        val keyOrder: Comparator<Int> = when (by) {
            CutSort.NAME -> Comparator { a, b -> natural.compare(name(sources, a), name(sources, b)) }
            CutSort.TAKEN -> compareBy { src(sources, it)?.let { s -> if (s.takenAt > 0) s.takenAt else s.modifiedAt } ?: 0 }
            CutSort.MODIFIED -> compareBy { src(sources, it)?.modifiedAt ?: 0 }
            CutSort.SIZE -> compareBy { src(sources, it)?.sizeBytes ?: 0 }
            else -> compareBy { it }
        }
        // 같으면 고른 순서로(안정).
        val full = keyOrder.thenBy { it }
        val ordered = groups.keys.sortedWith(if (descending) Comparator { a, b -> keyOrder.compare(b, a).let { if (it != 0) it else a.compareTo(b) } } else full)
        return ordered.flatMap { groups.getValue(it) }
    }

    fun reverse(clips: List<CutClip>): List<CutClip> = clips.reversed()

    private fun src(sources: List<CutSource>, i: Int) = sources.getOrNull(i)
    private fun name(sources: List<CutSource>, i: Int) = sources.getOrNull(i)?.name.orEmpty()

    /** 사람처럼 비교: 대소문자 무시, 숫자는 수로("2" < "10"). 같으면 앞 0이 적은 쪽 먼저. */
    val natural: Comparator<String> = Comparator { a, b ->
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val ei = digitsEnd(a, i)
                val ej = digitsEnd(b, j)
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return@Comparator na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return@Comparator c
                i = ei
                j = ej
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return@Comparator c
                i++
                j++
            }
        }
        val rest = (a.length - i) - (b.length - j)
        if (rest != 0) rest else a.compareTo(b)
    }

    private fun digitsEnd(s: String, from: Int): Int {
        var k = from
        while (k < s.length && s[k].isDigit()) k++
        return k
    }
}

/** 동영상 안에 적힌 찍은 날짜(MediaMetadataRetriever의 "20230512T143000.000Z" 꼴)를 읽는다. 모르거나 빈 값(1904·1970년)이면 0. */
object MediaDate {
    private val PATTERN = Regex("""^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})""")

    fun parse(text: String?): Long {
        val m = PATTERN.find(text?.trim().orEmpty()) ?: return 0
        val (y, mo, d, h, mi, s) = m.destructured
        if (y.toInt() <= 1970) return 0
        return try {
            java.time.LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt())
                .toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
        } catch (_: java.time.DateTimeException) {
            0
        }
    }
}
