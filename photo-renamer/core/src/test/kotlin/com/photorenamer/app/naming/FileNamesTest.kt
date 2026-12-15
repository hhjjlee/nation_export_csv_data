package com.photorenamer.app.naming

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamesTest {
    // ── 제목 정리 ──────────────────────────────────────────────

    @Test fun clean_removesCharactersNotAllowedInFileNames() =
        assertEquals("ab 견적서", FileNames.cleanTitle("a/b: \"견적서\"?*<>|\\"))

    @Test fun clean_turnsLineBreaksAndTabsIntoSingleSpaces() =
        assertEquals("스타벅스 영수증 2장", FileNames.cleanTitle("스타벅스\n영수증\t  2장"))

    @Test fun clean_removesControlCharacters() = assertEquals("ab", FileNames.cleanTitle("a\u0000b\u007f"))

    @Test fun clean_trimsSpacesAndDotsAtBothEnds() = assertEquals("제목", FileNames.cleanTitle("  ..제목.. "))

    @Test fun clean_keepsDotsAndUnderscoresInside() = assertEquals("v1.2_최종", FileNames.cleanTitle("v1.2_최종"))

    @Test fun clean_returnsEmptyWhenNothingUsableIsLeft() = assertEquals("", FileNames.cleanTitle(" /:*?. "))

    @Test fun clean_cutsToMaxLength() =
        assertEquals("가".repeat(FileNames.TITLE_MAX), FileNames.cleanTitle("가".repeat(FileNames.TITLE_MAX + 10)))

    @Test fun clean_doesNotSplitEmojiWhenCutting() {
        val cleaned = FileNames.cleanTitle("😀".repeat(FileNames.TITLE_MAX + 5))
        assertEquals("😀".repeat(FileNames.TITLE_MAX), cleaned)
    }

    @Test fun clean_trimsAgainAfterCutting() {
        val raw = "가".repeat(FileNames.TITLE_MAX - 1) + " 나다라"
        assertEquals("가".repeat(FileNames.TITLE_MAX - 1), FileNames.cleanTitle(raw))
    }

    // ── 확장자 분리 ────────────────────────────────────────────

    @Test fun split_keepsExtensionExactlyAsWritten() = assertEquals("IMG_1234" to ".JPG", FileNames.split("IMG_1234.JPG"))

    @Test fun split_usesOnlyTheLastDot() = assertEquals("archive.tar" to ".gz", FileNames.split("archive.tar.gz"))

    @Test fun split_noExtension() = assertEquals("noext" to "", FileNames.split("noext"))

    @Test fun split_leadingDotIsNotAnExtension() = assertEquals(".hidden" to "", FileNames.split(".hidden"))

    @Test fun split_textAfterDotWithSpacesIsNotAnExtension() =
        assertEquals("Screenshot 2026.12.15 at 3" to "", FileNames.split("Screenshot 2026.12.15 at 3"))

    @Test fun split_tooLongSuffixIsNotAnExtension() = assertEquals("a.verylongsuffix" to "", FileNames.split("a.verylongsuffix"))

    @Test fun split_numbersOnlySuffixIsNotAnExtension() =
        assertEquals("Screenshot 2026.12.15" to "", FileNames.split("Screenshot 2026.12.15"))

    @Test fun split_trailingDotIsNotAnExtension() = assertEquals("name." to "", FileNames.split("name."))

    // ── 이름 조립 ──────────────────────────────────────────────

    private val date = LocalDate.of(2026, 12, 10)

    @Test fun compose_titleThenDate() =
        assertEquals("스타벅스 영수증_2026-12-10", FileNames.compose("스타벅스 영수증", date, NamePattern.TITLE_DATE, DateStyle.DASHED))

    @Test fun compose_dateThenTitle() =
        assertEquals("2026-12-10_스타벅스 영수증", FileNames.compose("스타벅스 영수증", date, NamePattern.DATE_TITLE, DateStyle.DASHED))

    @Test fun compose_titleOnly() =
        assertEquals("스타벅스 영수증", FileNames.compose("스타벅스 영수증", date, NamePattern.TITLE_ONLY, DateStyle.DASHED))

    @Test fun compose_compactDate() =
        assertEquals("영수증_20261210", FileNames.compose("영수증", date, NamePattern.TITLE_DATE, DateStyle.COMPACT))

    @Test fun compose_shortDate() =
        assertEquals("영수증_261210", FileNames.compose("영수증", date, NamePattern.TITLE_DATE, DateStyle.SHORT))

    // ── 길이 맞추기 ────────────────────────────────────────────

    @Test fun fit_leavesShortNamesAlone() = assertEquals("짧은 이름", FileNames.fit("짧은 이름", ".jpg"))

    @Test fun fit_cutsBaseSoNameWithExtensionStaysWithinByteLimit() {
        val fitted = FileNames.fit("가".repeat(200), ".jpeg")
        assertTrue((fitted + ".jpeg").toByteArray(Charsets.UTF_8).size <= FileNames.MAX_BYTES)
        assertTrue(fitted.isNotEmpty() && fitted.all { it == '가' })
    }

    @Test fun fit_doesNotLeaveHalfAnEmoji() {
        val fitted = FileNames.fit("😀".repeat(100), ".png")
        assertEquals(0, fitted.length % 2)
        assertTrue(fitted.codePoints().allMatch { it == 0x1F600 })
    }

    // ── 날짜 고르기 ────────────────────────────────────────────

    private val seoul = ZoneId.of("Asia/Seoul")
    private val today = LocalDate.of(2026, 12, 15)
    // 2026-12-10 23:30 UTC = 서울 2026-12-11 08:30
    private val takenMs = 1_796_945_400_000L

    @Test fun fileDate_usesDeviceTimeZone() =
        assertEquals(LocalDate.of(2026, 12, 11), FileNames.fileDate(takenMs, modifiedSec = 0, addedSec = 0, zone = seoul))

    @Test fun fileDate_prefersTakenThenModifiedThenAdded() {
        val dayMs = 86_400_000L
        assertEquals(LocalDate.of(2026, 12, 11), FileNames.fileDate(takenMs, (takenMs + 5 * dayMs) / 1000, 1, seoul))
        assertEquals(LocalDate.of(2026, 12, 16), FileNames.fileDate(null, (takenMs + 5 * dayMs) / 1000, 1, seoul))
        assertEquals(LocalDate.of(2026, 12, 16), FileNames.fileDate(0, 0, (takenMs + 5 * dayMs) / 1000, seoul))
    }

    private val fileDay = LocalDate.of(2026, 12, 11)

    @Test fun pickDate_fileSourceIgnoresDateWrittenInPhoto() =
        assertEquals(fileDay, FileNames.pickDate(DateSource.FILE, "2026-11-01", fileDay, today))

    @Test fun pickDate_contentFirstUsesDateWrittenInPhoto() =
        assertEquals(LocalDate.of(2026, 11, 1), FileNames.pickDate(DateSource.CONTENT_FIRST, "2026-11-01", fileDay, today))

    @Test fun pickDate_contentFirstFallsBackWhenMissingOrInvalid() {
        for (bad in listOf(null, "", "2026-13-45", "어제", "2026/11/01", "1800-01-01", "2099-01-01")) {
            assertEquals("입력: $bad", fileDay, FileNames.pickDate(DateSource.CONTENT_FIRST, bad, fileDay, today))
        }
    }
}
