package com.photorenamer.app.rename

import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.media.Photo
import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.naming.DateSource
import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.testing.FakeImageSource
import com.photorenamer.app.testing.FakeMediaGateway
import com.photorenamer.app.testing.FakeNamer
import com.photorenamer.app.testing.SEOUL
import com.photorenamer.app.testing.photo
import com.photorenamer.app.testing.result
import com.photorenamer.app.testing.seoulNoonMs
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProposalEngineTest {
    private val p1 = photo("u1", "IMG_1.JPG", takenMs = seoulNoonMs(2026, 12, 10))
    private val p2 = photo("u2", "Screenshot_2.png", takenMs = seoulNoonMs(2026, 12, 11))
    private val titles = mapOf("u1" to "스타벅스 영수증", "u2" to "카카오뱅크 이체 확인")
    private val images = FakeImageSource()

    private fun engine(
        namer: FakeNamer,
        media: FakeMediaGateway = FakeMediaGateway(listOf(p1, p2)),
        rules: NameRules = NameRules(),
        extra: String = "",
        concurrency: Int = 3,
        titleRules: List<String> = emptyList(),
    ) = ProposalEngine(namer, images, media, rules, extra, SEOUL, { LocalDate.of(2026, 12, 15) }, concurrency, titleRules)

    private fun ProposalEngine.item(uri: String) = state.value.items.first { it.photo.uri == uri }

    // ── 분석 ───────────────────────────────────────────────────

    @Test fun analyze_buildsNamesFromTitleAndFileDate() = runTest {
        val e = engine(FakeNamer { result(titles.getValue(it)) })

        e.analyze(listOf(p1, p2))

        val s = e.state.value
        assertEquals(listOf("스타벅스 영수증_2026-12-10", "카카오뱅크 이체 확인_2026-12-11"), s.items.map { it.base })
        assertTrue(s.items.all { it.status == ItemStatus.READY && it.included })
        assertEquals(
            mapOf("u1" to "스타벅스 영수증_2026-12-10.JPG", "u2" to "카카오뱅크 이체 확인_2026-12-11.png"),
            s.finalNames,
        )
        assertFalse(s.analyzing)
        assertEquals(2, s.done)
        assertEquals(TokenUsage(200, 20), s.usage)
    }

    @Test fun analyze_passesExtraInstructionToEngine() = runTest {
        val namer = FakeNamer { result("제목") }
        engine(namer, extra = "영수증은 금액도 넣어 줘").analyze(listOf(p1))
        assertEquals(listOf("영수증은 금액도 넣어 줘"), namer.instructions)
    }

    /** 사용자가 저장해 둔 이름 규칙은 사진마다 AI에게 함께 전달한다. */
    @Test fun analyze_passesTheSavedTitleRulesToEngine() = runTest {
        val namer = FakeNamer { result("제목") }
        engine(namer, titleRules = listOf("영수증은 금액을 붙인다")).analyze(listOf(p1, p2))
        assertEquals(listOf(listOf("영수증은 금액을 붙인다"), listOf("영수증은 금액을 붙인다")), namer.titleRules)
    }

    @Test fun retry_passesTheSavedTitleRulesToo() = runTest {
        var first = true
        val namer = FakeNamer { if (first) { first = false; throw ApiError.Server(503) } else result("제목") }
        val e = engine(namer, titleRules = listOf("영수증은 금액을 붙인다"))
        e.analyze(listOf(p1))

        e.retry("u1")

        assertEquals(listOf("영수증은 금액을 붙인다"), namer.titleRules.last())
    }

    // ── 나중에 "고친 이름"을 가려내기 위해 기억해 두는 것 ──

    @Test fun analyze_remembersTheAiTitleAndTheDateTheAppAdded() = runTest {
        val e = engine(FakeNamer { result(titles.getValue(it)) })

        e.analyze(listOf(p1))

        assertEquals("스타벅스 영수증", e.item("u1").aiTitle)
        assertEquals("2026-12-10", e.item("u1").dateText)
    }

    @Test fun analyze_withTheTitleOnlyPattern_remembersNoDate() = runTest {
        val e = engine(FakeNamer { result("스타벅스 영수증") }, rules = NameRules(pattern = NamePattern.TITLE_ONLY))

        e.analyze(listOf(p1))

        assertEquals("", e.item("u1").dateText)
    }

    @Test fun edit_keepsTheAiTitle() = runTest {
        val e = engine(FakeNamer { result(titles.getValue(it)) })
        e.analyze(listOf(p1))

        e.edit("u1", "스타벅스 영수증 4500원_2026-12-10")

        assertEquals("스타벅스 영수증", e.item("u1").aiTitle)
    }

    /** 실패한 사진에 이름을 손으로 적은 뒤 다시 시도해 AI가 답해도, 그 이름은 "AI의 이름을 고친 것"이 아니다. */
    @Test fun aiAnswerThatArrivesAfterTheUserTyped_isNotRememberedAsAnAiTitle() = runTest {
        var first = true
        val e = engine(FakeNamer { if (first) { first = false; throw ApiError.Server(503) } else result("스타벅스 영수증") })
        e.analyze(listOf(p1))
        e.edit("u1", "가족 사진")

        e.retry("u1")

        assertEquals("가족 사진", e.item("u1").base)
        assertNull(e.item("u1").aiTitle)
    }

    @Test fun analyze_ignoresDateWrittenInPhoto_byDefault() = runTest {
        val e = engine(FakeNamer { result("계약서", date = "2026-11-01") })
        e.analyze(listOf(p1))
        assertEquals("계약서_2026-12-10", e.item("u1").base)
    }

    @Test fun analyze_usesDateWrittenInPhoto_whenSettingSaysSo() = runTest {
        val e = engine(FakeNamer { result("계약서", date = "2026-11-01") }, rules = NameRules(dateSource = DateSource.CONTENT_FIRST))
        e.analyze(listOf(p1))
        assertEquals("계약서_2026-11-01", e.item("u1").base)
    }

    @Test fun analyze_followsPatternAndDateStyle() = runTest {
        val e = engine(FakeNamer { result("영수증") }, rules = NameRules(NamePattern.DATE_TITLE, DateStyle.COMPACT))
        e.analyze(listOf(p1))
        assertEquals("20261210_영수증", e.item("u1").base)
    }

    @Test fun analyze_oneFailureDoesNotStopTheOthers() = runTest {
        val e = engine(FakeNamer { if (it == "u1") throw ApiError.Blocked("SAFETY") else result(titles.getValue(it)) })

        e.analyze(listOf(p1, p2))

        val failed = e.item("u1")
        assertEquals(ItemStatus.FAILED, failed.status)
        assertFalse(failed.included)
        assertNotNull(failed.error)
        assertEquals(ItemStatus.READY, e.item("u2").status)
        assertEquals(setOf("u2"), e.state.value.finalNames.keys)
        assertFalse(e.state.value.analyzing)
    }

    @Test fun analyze_unreadableImageFailsOnlyThatItem() = runTest {
        images.unreadable = setOf("u1")
        val namer = FakeNamer { result(titles.getValue(it)) }
        val e = engine(namer)

        e.analyze(listOf(p1, p2))

        assertEquals(ItemStatus.FAILED, e.item("u1").status)
        assertEquals(listOf("u2"), namer.calls)
        assertEquals(ItemStatus.READY, e.item("u2").status)
    }

    @Test fun analyze_wrongKeyStopsTheRemainingRequests() = runTest {
        val photos = (1..5).map { photo("u$it", "IMG_$it.jpg") }
        val namer = FakeNamer { throw ApiError.Auth(401) }
        val e = engine(namer, media = FakeMediaGateway(photos), concurrency = 1)

        e.analyze(photos)

        assertEquals(1, namer.calls.size)
        assertTrue(e.state.value.authFailed)
        assertTrue(e.state.value.items.all { it.status == ItemStatus.FAILED && it.error != null })
    }

    @Test fun analyze_neverRunsMoreThanTheConcurrencyLimitAtOnce() = runTest {
        val photos = (1..6).map { photo("u$it", "IMG_$it.jpg") }
        val namer = FakeNamer { delay(100); result("제목") }

        engine(namer, media = FakeMediaGateway(photos), concurrency = 2).analyze(photos)

        assertEquals(6, namer.calls.size)
        assertEquals(2, namer.maxActive)
    }

    @Test fun analyze_sameTitleInOneFolderGetsNumbers() = runTest {
        val a = photo("u1", "IMG_1.jpg")
        val b = photo("u2", "IMG_2.jpg")
        val e = engine(FakeNamer { result("영수증") }, media = FakeMediaGateway(listOf(a, b)), concurrency = 1)

        e.analyze(listOf(a, b))

        assertEquals(mapOf("u1" to "영수증_2026-12-10.jpg", "u2" to "영수증_2026-12-10 (2).jpg"), e.state.value.finalNames)
    }

    @Test fun analyze_avoidsNamesAlreadyInTheFolder() = runTest {
        val other = photo("u9", "스타벅스 영수증_2026-12-10.jpg")
        val e = engine(FakeNamer { result(titles.getValue(it)) }, media = FakeMediaGateway(listOf(p1, other)))

        e.analyze(listOf(p1))

        assertEquals("스타벅스 영수증_2026-12-10 (2).JPG", e.state.value.finalNames["u1"])
    }

    @Test fun analyze_showsProgressWhileRunning() = runTest {
        val e = engine(FakeNamer { delay(100); result(titles.getValue(it)) }, concurrency = 1)
        val job = launch { e.analyze(listOf(p1, p2)) }

        runCurrent()
        assertTrue(e.state.value.analyzing)
        assertEquals(listOf(ItemStatus.ANALYZING, ItemStatus.WAITING), e.state.value.items.map { it.status })

        advanceUntilIdle()
        job.join()
        assertFalse(e.state.value.analyzing)
    }

    // ── 다시 시도 ──────────────────────────────────────────────

    @Test fun retry_reanalyzesAFailedItem() = runTest {
        var first = true
        val e = engine(FakeNamer { if (first) { first = false; throw ApiError.Server(503) } else result("스타벅스 영수증") })
        e.analyze(listOf(p1))
        assertEquals(ItemStatus.FAILED, e.item("u1").status)

        e.retry("u1")

        val item = e.item("u1")
        assertEquals(ItemStatus.READY, item.status)
        assertTrue(item.included)
        assertNull(item.error)
        assertEquals("스타벅스 영수증_2026-12-10.JPG", e.state.value.finalNames["u1"])
    }

    @Test fun retry_thatSucceedsClearsTheWrongKeyFlag() = runTest {
        var ok = false
        val e = engine(FakeNamer { if (ok) result("영수증") else throw ApiError.Auth(401) })
        e.analyze(listOf(p1))
        assertTrue(e.state.value.authFailed)

        ok = true
        e.retry("u1")

        assertFalse(e.state.value.authFailed)
        assertEquals(ItemStatus.READY, e.item("u1").status)
    }

    @Test fun retry_ofAnItemThatDidNotFail_doesNothing() = runTest {
        val namer = FakeNamer { result(titles.getValue(it)) }
        val e = engine(namer)
        e.analyze(listOf(p1, p2))

        e.retry("u1")

        assertEquals(2, namer.calls.size)
    }

    @Test fun retryFailed_reanalyzesOnlyTheFailedItems() = runTest {
        var broken = true
        val namer = FakeNamer { if (it == "u2" && broken) throw ApiError.RateLimited(null) else result(titles.getValue(it)) }
        val e = engine(namer)
        e.analyze(listOf(p1, p2))
        assertEquals(ItemStatus.FAILED, e.item("u2").status)

        broken = false
        e.retryFailed()

        assertEquals(listOf("u1", "u2", "u2"), namer.calls)
        assertTrue(e.state.value.items.all { it.status == ItemStatus.READY && it.included })
    }

    /** 키가 여전히 틀렸는데 실패한 사진 수만큼 요청을 보내면 안 된다. */
    @Test fun retryFailed_whileKeyIsStillWrong_sendsOnlyOneRequest() = runTest {
        val namer = FakeNamer { throw ApiError.Auth(401) }
        val e = engine(namer, concurrency = 1)
        e.analyze(listOf(p1, p2))
        assertEquals(1, namer.calls.size)

        e.retryFailed()

        assertEquals(2, namer.calls.size)
        assertTrue(e.state.value.authFailed)
        assertTrue(e.state.value.items.all { it.status == ItemStatus.FAILED })
        assertFalse(e.state.value.analyzing)
    }

    @Test fun retryFailed_afterKeyIsFixed_analyzesEveryFailedItem() = runTest {
        var keyOk = false
        val e = engine(FakeNamer { if (keyOk) result(titles.getValue(it)) else throw ApiError.Auth(401) }, concurrency = 1)
        e.analyze(listOf(p1, p2))

        keyOk = true
        e.retryFailed()

        assertFalse(e.state.value.authFailed)
        assertEquals(listOf(ItemStatus.READY, ItemStatus.READY), e.state.value.items.map { it.status })
    }

    @Test fun retryFailed_showsTheItemsAsInProgress() = runTest {
        var broken = true
        val e = engine(FakeNamer { if (broken) throw ApiError.Server(500) else { delay(1_000); result("제목") } })
        e.analyze(listOf(p1, p2))
        assertFalse(e.state.value.analyzing)

        broken = false
        val job = launch { e.retryFailed() }
        runCurrent()

        assertTrue(e.state.value.analyzing)
        assertTrue(e.state.value.items.none { it.status == ItemStatus.FAILED })
        advanceUntilIdle()
        job.join()
        assertFalse(e.state.value.analyzing)
    }

    // ── 사용자 수정 ────────────────────────────────────────────

    @Test fun edit_replacesTheName() = runTest {
        val e = engine(FakeNamer { result(titles.getValue(it)) })
        e.analyze(listOf(p1, p2))

        e.edit("u1", "내가 지은 이름")

        assertEquals("내가 지은 이름", e.item("u1").base)
        assertEquals("내가 지은 이름.JPG", e.state.value.finalNames["u1"])
    }

    @Test fun edit_blankTextExcludesTheItem() = runTest {
        val e = engine(FakeNamer { result(titles.getValue(it)) })
        e.analyze(listOf(p1, p2))

        e.edit("u1", "  ")

        assertFalse(e.item("u1").included)
        assertEquals(setOf("u2"), e.state.value.finalNames.keys)
    }

    @Test fun edit_letsUserNameAFailedItemByHand() = runTest {
        val e = engine(FakeNamer { throw ApiError.Blocked("SAFETY") })
        e.analyze(listOf(p1))

        e.edit("u1", "가족 사진")

        assertTrue(e.item("u1").included)
        assertEquals("가족 사진.JPG", e.state.value.finalNames["u1"])
    }

    @Test fun edit_madeDuringAnalysisIsNotOverwrittenByTheLateAnswer() = runTest {
        val e = engine(FakeNamer { delay(100); result(titles.getValue(it)) })
        val job = launch { e.analyze(listOf(p1, p2)) }
        runCurrent()

        e.edit("u1", "먼저 적은 이름")
        advanceUntilIdle()
        job.join()

        assertEquals("먼저 적은 이름", e.item("u1").base)
        assertEquals(ItemStatus.READY, e.item("u1").status)
        assertEquals("먼저 적은 이름.JPG", e.state.value.finalNames["u1"])
    }

    @Test fun setIncluded_falseTakesItemOutOfTheRename() = runTest {
        val e = engine(FakeNamer { result(titles.getValue(it)) })
        e.analyze(listOf(p1, p2))

        e.setIncluded("u1", false)

        assertEquals(setOf("u2"), e.state.value.finalNames.keys)
        e.setIncluded("u1", true)
        assertEquals(setOf("u1", "u2"), e.state.value.finalNames.keys)
    }

    @Test fun setIncluded_cannotIncludeAnItemWithoutAName() = runTest {
        val e = engine(FakeNamer { throw ApiError.Blocked("SAFETY") })
        e.analyze(listOf(p1))

        e.setIncluded("u1", true)

        assertFalse(e.item("u1").included)
    }

    @Test fun plans_listIncludedItemsInOrderWithTheirCurrentAndFinalNames() = runTest {
        val e = engine(FakeNamer { result(titles.getValue(it)) })
        e.analyze(listOf(p1, p2))
        e.setIncluded("u2", false)

        assertEquals(listOf(PlannedRename("u1", "IMG_1.JPG", "스타벅스 영수증_2026-12-10.JPG")), e.plans())
    }

    @Test fun includedItemWhoseNameWouldNotChangeIsLeftOutOfPlans() = runTest {
        val same: Photo = photo("u1", "영수증_2026-12-10.jpg")
        val e = engine(FakeNamer { result("영수증") }, media = FakeMediaGateway(listOf(same)))

        e.analyze(listOf(same))

        assertTrue(e.item("u1").included)
        assertTrue(e.plans().isEmpty())
    }


    // ── 사본으로 저장할 사진 (다른 앱에서 넘겨받았는데 갤러리에 원본이 없는 사진) ──

    private val shared = Photo(
        uri = "content://other.app/1", name = "KakaoTalk_1.jpg", folderKey = CopyFolder.KEY, albumName = CopyFolder.ALBUM,
        takenMs = seoulNoonMs(2026, 11, 3), modifiedSec = 0, addedSec = 0, copy = true,
    )

    @Test fun copy_isNamedLikeAnyOtherPhoto_usingItsOwnDate() = runTest {
        val e = engine(FakeNamer { result("모임 안내") })

        e.analyze(listOf(shared))

        assertEquals(mapOf(shared.uri to "모임 안내_2026-11-03.jpg"), e.state.value.finalNames)
        assertEquals(listOf(PlannedRename(shared.uri, "KakaoTalk_1.jpg", "모임 안내_2026-11-03.jpg", copy = true)), e.plans())
    }

    /** 사본의 이름은 "저장될 폴더"에 이미 있는 이름과 견준다. */
    @Test fun copy_isNumberedAgainstTheFolderItWillBeSavedIn() = runTest {
        val already = Photo("g9", "모임 안내_2026-11-03.jpg", CopyFolder.KEY, CopyFolder.ALBUM, null, 0, 0)
        val e = engine(FakeNamer { result("모임 안내") }, media = FakeMediaGateway(listOf(p1, already)))

        e.analyze(listOf(shared))

        assertEquals(mapOf(shared.uri to "모임 안내_2026-11-03 (2).jpg"), e.state.value.finalNames)
    }

    @Test fun originalsAndCopies_canBeInTheSameBatch() = runTest {
        val e = engine(FakeNamer { result(if (it == "u1") "스타벅스 영수증" else "모임 안내") })

        e.analyze(listOf(p1, shared))

        assertEquals(listOf(false, true), e.plans().map { it.copy })
    }

    /** 확인 버튼과 안내 문구가 쓰는 수: 이름을 바꿀 사진, 사본으로 저장할 사진, 원본이 없는 사진. */
    @Test fun state_countsRenamesAndCopiesSeparately() = runTest {
        val e = engine(FakeNamer { result(if (it == "u1") "스타벅스 영수증" else "모임 안내") })
        val shared2 = shared.copy(uri = "content://other.app/2", name = "KakaoTalk_2.png")

        e.analyze(listOf(p1, shared, shared2))

        assertEquals(1, e.state.value.renameCount)
        assertEquals(2, e.state.value.copyCount)
        assertEquals(2, e.state.value.copyItems)

        // 뺀 사진은 저장할 수에서 빠지지만, "원본이 없는 사진"이라는 사실은 그대로다.
        e.setIncluded(shared2.uri, false)

        assertEquals(1, e.state.value.renameCount)
        assertEquals(1, e.state.value.copyCount)
        assertEquals(2, e.state.value.copyItems)
    }
}
