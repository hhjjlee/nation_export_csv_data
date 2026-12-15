package com.photorenamer.app.ui.gallery

import com.photorenamer.app.media.Photo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 같은 날의 사진 한 묶음. */
data class DaySection(val date: LocalDate, val photos: List<Photo>)

/**
 * 최신순으로 늘어선 [photos]를 날짜별로 묶는다.
 * 날짜는 목록을 정렬하는 것과 같은 시각([Photo.shownMs])을 폰의 시간대([zone])로 본 날이다.
 */
fun daySections(photos: List<Photo>, zone: ZoneId): List<DaySection> {
    val sections = ArrayList<DaySection>()
    var date: LocalDate? = null
    var bucket = ArrayList<Photo>()
    for (photo in photos) {
        val day = Instant.ofEpochMilli(photo.shownMs).atZone(zone).toLocalDate()
        if (day != date) {
            date?.let { sections += DaySection(it, bucket) }
            date = day
            bucket = ArrayList()
        }
        bucket += photo
    }
    date?.let { sections += DaySection(it, bucket) }
    return sections
}

private val DAY_FORMAT = DateTimeFormatter.ofPattern("yyyy년 M월 d일 (E)", Locale.KOREAN)

/** 날짜 묶음의 제목. */
fun dayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "오늘"
    today.minusDays(1) -> "어제"
    else -> date.format(DAY_FORMAT)
}

/** [order]에서 [from]번째부터 [to]번째까지를, [from] 쪽에서 가까운 순서로. */
internal fun <T> span(order: List<T>, from: Int, to: Int): List<T> =
    if (from <= to) order.subList(from, to + 1) else order.subList(to, from + 1).asReversed()

/**
 * 끌어서 고르는 동안 목록을 한 번에 얼마나 움직일지(픽셀). 음수는 위로.
 * 손가락의 세로 위치 [y]가 높이 [height]인 목록의 위·아래 끝에서 [edge] 안으로 들어오면 움직이고,
 * 끝에 가까울수록 빨라져 [maxStep]까지 간다.
 */
fun edgeScrollStep(y: Float, height: Int, edge: Float, maxStep: Float): Float {
    val intoTop = edge - y
    val intoBottom = y - (height - edge)
    return when {
        intoTop > 0f -> -(intoTop / edge).coerceAtMost(1f) * maxStep
        intoBottom > 0f -> (intoBottom / edge).coerceAtMost(1f) * maxStep
        else -> 0f
    }
}
