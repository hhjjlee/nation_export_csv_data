package com.photorenamer.app.ui

import com.photorenamer.app.testing.SEOUL
import com.photorenamer.app.testing.photo
import com.photorenamer.app.ui.gallery.dayLabel
import com.photorenamer.app.ui.gallery.daySections
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DaySectionsTest {
    private fun seoulMs(day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(2026, 12, day, hour, minute).atZone(SEOUL).toInstant().toEpochMilli()

    @Test fun groupsPhotosByTheDayTheyWereTaken() {
        val photos = listOf(
            photo("a", "a.jpg", takenMs = seoulMs(15, 9)),
            photo("b", "b.jpg", takenMs = seoulMs(15, 8)),
            photo("c", "c.jpg", takenMs = seoulMs(14, 23, 59)),
        )

        val sections = daySections(photos, SEOUL)

        assertEquals(listOf(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 14)), sections.map { it.date })
        assertEquals(listOf(listOf("a", "b"), listOf("c")), sections.map { s -> s.photos.map { it.uri } })
    }

    /** 자정 앞뒤의 사진은 폰의 시간대에 따라 다른 날이 된다. */
    @Test fun usesThePhonesTimeZone() {
        val photos = listOf(
            photo("late", "late.jpg", takenMs = seoulMs(11, 0, 30)),
            photo("early", "early.jpg", takenMs = seoulMs(10, 23, 30)),
        )

        assertEquals(2, daySections(photos, SEOUL).size)
        assertEquals(listOf(LocalDate.of(2026, 12, 10)), daySections(photos, ZoneId.of("UTC")).map { it.date })
    }

    /** 스크린샷·내려받은 이미지는 촬영 시각이 없다. 목록을 정렬하는 것과 같은 수정 시각을 쓴다. */
    @Test fun withoutAShootingTime_usesTheModifiedTime() {
        val shot = photo("s", "Screenshot.png", takenMs = null).copy(modifiedSec = seoulMs(13, 10) / 1000)

        assertEquals(listOf(LocalDate.of(2026, 12, 13)), daySections(listOf(shot), SEOUL).map { it.date })
    }

    @Test fun noPhotos_noSections() {
        assertTrue(daySections(emptyList(), SEOUL).isEmpty())
    }

    @Test fun label_isRelativeForTodayAndYesterday() {
        val today = LocalDate.of(2026, 12, 15)

        assertEquals("오늘", dayLabel(today, today))
        assertEquals("어제", dayLabel(today.minusDays(1), today))
    }

    @Test fun label_forOtherDays_showsTheDateWithTheWeekday() {
        val today = LocalDate.of(2026, 12, 15)

        assertEquals("2026년 12월 13일 (일)", dayLabel(LocalDate.of(2026, 12, 13), today))
        assertEquals("2025년 1월 1일 (수)", dayLabel(LocalDate.of(2025, 1, 1), today))
    }
}
