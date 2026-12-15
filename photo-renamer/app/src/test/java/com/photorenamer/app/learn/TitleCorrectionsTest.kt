package com.photorenamer.app.learn

import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.rename.ItemStatus
import com.photorenamer.app.rename.ProposalItem
import com.photorenamer.app.testing.photo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleCorrectionsTest {
    private val titleDate = NameRules(NamePattern.TITLE_DATE, DateStyle.DASHED)

    private fun item(
        uri: String, ai: String?, base: String, edited: Boolean = true, date: String = "2026-12-10",
    ) = ProposalItem(
        photo(uri, "IMG_$uri.jpg"), status = ItemStatus.READY, base = base, included = true, edited = edited,
        aiTitle = ai, dateText = date,
    )

    // ── 앱이 붙인 날짜를 빼고 사용자가 원한 제목만 남기기 ──

    @Test fun userTitle_dropsTheDateTheAppAdded() {
        assertEquals("스타벅스 영수증 4500원", TitleCorrections.userTitle("스타벅스 영수증 4500원_2026-12-10", "2026-12-10", titleDate))
        assertEquals(
            "스타벅스 영수증 4500원",
            TitleCorrections.userTitle("2026-12-10_스타벅스 영수증 4500원", "2026-12-10", NameRules(NamePattern.DATE_TITLE, DateStyle.DASHED)),
        )
    }

    @Test fun userTitle_dropsADateTheUserRetypedInTheSameSlot() {
        assertEquals("스타벅스 영수증", TitleCorrections.userTitle("스타벅스 영수증_2026-12-11", "2026-12-10", titleDate))
        assertEquals("제주 일출", TitleCorrections.userTitle("제주 일출_261211", "261210", NameRules(NamePattern.TITLE_DATE, DateStyle.SHORT)))
        assertEquals("제주 일출", TitleCorrections.userTitle("20261211_제주 일출", "20261210", NameRules(NamePattern.DATE_TITLE, DateStyle.COMPACT)))
    }

    @Test fun userTitle_dropsTheAppDateEvenWhenTheUserMovedIt() =
        assertEquals("스타벅스 영수증", TitleCorrections.userTitle("2026-12-10 스타벅스 영수증", "2026-12-10", titleDate))

    @Test fun userTitle_withoutADate_isTheWholeName() {
        assertEquals("스타벅스 영수증 4500원", TitleCorrections.userTitle("스타벅스 영수증 4500원", "2026-12-10", titleDate))
        assertEquals("영수증_스타벅스", TitleCorrections.userTitle("영수증_스타벅스", "", NameRules(NamePattern.TITLE_ONLY, DateStyle.DASHED)))
    }

    @Test fun userTitle_isCleanedLikeTheRealFileName() =
        assertEquals("스타벅스 영수증 4500원", TitleCorrections.userTitle("  스타벅스 영수증: 4500원 _2026-12-10", "2026-12-10", titleDate))

    // ── 고친 것 모으기 ──

    @Test fun collect_pairsTheAiTitleWithWhatTheUserWrote() = assertEquals(
        listOf(TitleCorrection("스타벅스 영수증", "스타벅스 영수증 4500원")),
        TitleCorrections.collect(listOf(item("u1", "스타벅스 영수증", "스타벅스 영수증 4500원_2026-12-10")), setOf("u1"), titleDate),
    )

    @Test fun collect_ignoresNamesTheUserDidNotTouch() = assertTrue(
        TitleCorrections.collect(listOf(item("u1", "스타벅스 영수증", "스타벅스 영수증_2026-12-10", edited = false)), setOf("u1"), titleDate).isEmpty(),
    )

    /** 날짜를 떼어 내며 다듬은 글이 AI의 제목과 조금 달라 보여도, 사용자가 손대지 않았으면 고친 것이 아니다. */
    @Test fun collect_ignoresUntouchedNames_evenWhenTrimmingMakesThemLookDifferent() = assertTrue(
        TitleCorrections.collect(listOf(item("u1", "스타벅스 영수증 -", "스타벅스 영수증 -_2026-12-10", edited = false)), setOf("u1"), titleDate).isEmpty(),
    )

    @Test fun collect_ignoresEditsThatOnlyChangedTheDate() = assertTrue(
        TitleCorrections.collect(
            listOf(
                item("u1", "스타벅스 영수증", "스타벅스 영수증_2026-12-11"),
                item("u2", "제주 일출", "제주 일출"),
                item("u3", "회의록", "2026-12-10_회의록"),
            ),
            setOf("u1", "u2", "u3"), titleDate,
        ).isEmpty(),
    )

    @Test fun collect_ignoresEditsThatOnlyChangedSpacingOrCase() = assertTrue(
        TitleCorrections.collect(listOf(item("u1", "App 설정 화면", "app  설정 화면_2026-12-10")), setOf("u1"), titleDate).isEmpty(),
    )

    /** AI가 답하기 전에 손으로 적은 이름은 "AI의 이름을 고친 것"이 아니다. */
    @Test fun collect_ignoresNamesTypedWithoutAnAiTitle() = assertTrue(
        TitleCorrections.collect(listOf(item("u1", null, "스타벅스 영수증")), setOf("u1"), titleDate).isEmpty(),
    )

    /** 실제로 이름이 바뀌었거나 사본이 저장된 사진만 센다(뺀 사진, 실패한 사진은 세지 않는다). */
    @Test fun collect_onlyCountsPhotosThatWereActuallyRenamedOrCopied() = assertEquals(
        listOf(TitleCorrection("제주 일출", "성산일출봉 일출")),
        TitleCorrections.collect(
            listOf(item("u1", "스타벅스 영수증", "영수증 스타벅스_2026-12-10"), item("u2", "제주 일출", "성산일출봉 일출_2026-12-10")),
            setOf("u2"), titleDate,
        ),
    )

    @Test fun collect_ignoresANameTheUserEmptied() = assertTrue(
        TitleCorrections.collect(listOf(item("u1", "스타벅스 영수증", "_2026-12-10")), setOf("u1"), titleDate).isEmpty(),
    )

    @Test fun collect_listsTheSameCorrectionOnce() = assertEquals(
        1,
        TitleCorrections.collect(
            listOf(item("u1", "스타벅스 영수증", "영수증 스타벅스_2026-12-10"), item("u2", "스타벅스 영수증", "영수증 스타벅스_2026-12-10")),
            setOf("u1", "u2"), titleDate,
        ).size,
    )

    @Test fun collect_sendsAtMostTheMaximum() {
        val items = (1..TitleCorrections.MAX + 15).map { item("u$it", "제목 $it", "고친 제목 ${it}_2026-12-10") }

        val found = TitleCorrections.collect(items, items.map { it.photo.uri }.toSet(), titleDate)

        assertEquals(TitleCorrections.MAX, found.size)
        assertEquals(TitleCorrection("제목 1", "고친 제목 1"), found.first())
    }
}
