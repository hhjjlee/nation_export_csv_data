package com.photorenamer.app.ui

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.naming.DateSource
import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.testing.FakeMediaGateway
import com.photorenamer.app.testing.MainDispatcherRule
import com.photorenamer.app.testing.ReverseBase64Cipher
import com.photorenamer.app.testing.photo
import com.photorenamer.app.ui.gallery.Album
import com.photorenamer.app.ui.gallery.GalleryViewModel
import com.photorenamer.app.ui.gallery.Prepared
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class GalleryViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = ioScope) { File(tmp.root, "s.preferences_pb") }, ReverseBase64Cipher())
    }

    private val shots = "external_primary:Pictures/Screenshots/"
    private val cam = "external_primary:DCIM/Camera/"
    private fun ph(uri: String, name: String, folder: String, album: String) = photo(uri, name, folder).copy(albumName = album)

    /** 최신순: 스크린샷 1장, 카메라 2장. */
    private val media = FakeMediaGateway(
        listOf(
            ph("u1", "Screenshot_1.png", shots, "Screenshots"),
            ph("u2", "IMG_2.jpg", cam, "Camera"),
            ph("u3", "IMG_3.jpg", cam, "Camera"),
        ),
    )

    private val created = mutableListOf<GalleryViewModel>()
    private fun vm(gateway: FakeMediaGateway = media) = GalleryViewModel(gateway, settings).also { created += it }
    private fun loaded() = vm().also { it.refresh() }

    /**
     * 화면 로직이 설정을 지켜보는 일이 "완전히 끝날 때까지" 기다린 뒤 설정 저장소를 닫는다.
     * 취소만 하고 기다리지 않으면, 설정을 읽던 작업이 테스트용 메인 스레드가 사라진 뒤에 돌아와 다른 테스트를 깨뜨린다.
     */
    @After fun tearDown() = runBlocking {
        withTimeout(10_000) {
            created.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() }
            ioScope.coroutineContext.job.cancelAndJoin()
        }
    }

    // ── 목록 ───────────────────────────────────────────────────

    @Test fun refresh_loadsPhotosAndAlbums() = runTest {
        val vm = vm()
        assertTrue(vm.state.value.loading)

        vm.refresh()

        val s = vm.state.value
        assertFalse(s.loading)
        assertEquals(listOf("u1", "u2", "u3"), s.visible.map { it.uri })
        assertEquals(listOf(Album(shots, "Screenshots", 1), Album(cam, "Camera", 2)), s.albums)
        assertNull(s.album)
    }

    @Test fun showAlbum_showsOnlyThatFolder() = runTest {
        val vm = loaded()

        vm.showAlbum(cam)
        assertEquals(listOf("u2", "u3"), vm.state.value.visible.map { it.uri })

        vm.showAlbum(null)
        assertEquals(3, vm.state.value.visible.size)
    }

    /** 새로 읽기가 실패하면 앞서 보던 사진을 그대로 두지 않는다(다른 폴더의 사진이 새 제목 아래 남으면 안 된다). */
    @Test fun refresh_whenReadingFails_showsNoPhotos() = runTest {
        val vm = loaded()
        assertEquals(3, vm.state.value.photos.size)

        media.failList = IllegalStateException("권한 없음")
        vm.refresh()

        val s = vm.state.value
        assertTrue(s.photos.isEmpty())
        assertTrue(s.albums.isEmpty())
        assertTrue(s.selected.isEmpty())
        assertNull(s.album)
        assertTrue(vm.message.value!!.startsWith("사진을 불러오지 못했어요"))
    }

    @Test fun refresh_whenTheShownAlbumIsGone_goesBackToAll() = runTest {
        val vm = loaded()
        vm.showAlbum(shots)
        media.photos.remove("u1")

        vm.refresh()

        assertNull(vm.state.value.album)
        assertEquals(listOf("u2", "u3"), vm.state.value.visible.map { it.uri })
    }

    /** 이름을 바꾼 뒤 돌아오면 새 이름이 보여야 한다. */
    @Test fun refresh_showsNewNames() = runTest {
        val vm = loaded()
        media.rename("u2", "제주 바다_2026-12-10.jpg")

        vm.refresh()

        assertEquals("제주 바다_2026-12-10.jpg", vm.state.value.photos.first { it.uri == "u2" }.name)
    }

    @Test fun refresh_failure_showsAMessageInsteadOfCrashing() = runTest {
        val vm = vm()
        media.failList = SecurityException("권한 없음")

        vm.refresh()

        assertFalse(vm.state.value.loading)
        assertTrue(vm.state.value.photos.isEmpty())
        assertNotNull(vm.message.value)
    }

    // ── 선택 ───────────────────────────────────────────────────

    @Test fun toggle_selectsAndDeselects() = runTest {
        val vm = loaded()

        vm.toggle("u2")
        vm.toggle("u3")
        assertEquals(setOf("u2", "u3"), vm.state.value.selected)

        vm.toggle("u2")
        assertEquals(setOf("u3"), vm.state.value.selected)

        vm.clearSelection()
        assertTrue(vm.state.value.selected.isEmpty())
    }

    /** 실수로 수천 장을 보내 요금·시간이 드는 것을 막는다. */
    @Test fun toggle_beyondTheLimit_isRefusedWithAMessage() = runTest {
        val many = FakeMediaGateway((1..GalleryViewModel.MAX_SELECTION + 1).map { photo("u$it", "IMG_$it.jpg") })
        val vm = vm(many)
        vm.refresh()

        (1..GalleryViewModel.MAX_SELECTION + 1).forEach { vm.toggle("u$it") }

        assertEquals(GalleryViewModel.MAX_SELECTION, vm.state.value.selected.size)
        assertFalse("u${GalleryViewModel.MAX_SELECTION + 1}" in vm.state.value.selected)
        assertNotNull(vm.message.value)
    }

    @Test fun refresh_forgetsSelectedPhotosThatAreGone() = runTest {
        val vm = loaded()
        vm.toggle("u1")
        vm.toggle("u2")
        media.photos.remove("u1")

        vm.refresh()

        assertEquals(setOf("u2"), vm.state.value.selected)
    }

    // ── 여러 장 한 번에 선택 ───────────────────────────────────

    private val max = GalleryViewModel.MAX_SELECTION

    /** u1 … uN, 화면에 보이는 순서 그대로. */
    private fun manyLoaded(count: Int): GalleryViewModel {
        val vm = vm(FakeMediaGateway((1..count).map { photo("u$it", "IMG_$it.jpg") }))
        vm.refresh()
        return vm
    }

    private fun uris(range: IntProgression) = range.map { "u$it" }.toSet()

    @Test fun toggleAll_selectsEveryPhotoOfTheShownAlbum() = runTest {
        val vm = loaded()
        vm.showAlbum(cam)

        vm.toggleAll()

        assertEquals(setOf("u2", "u3"), vm.state.value.selected)
    }

    @Test fun toggleAll_whenAllAreSelected_deselectsOnlyThose() = runTest {
        val vm = loaded()
        vm.toggle("u1")
        vm.showAlbum(cam)
        vm.toggleAll()

        vm.toggleAll()

        assertEquals(setOf("u1"), vm.state.value.selected)
    }

    @Test fun toggleAll_beyondTheLimit_takesTheFirstOnesInOrder_andSaysSo() = runTest {
        val vm = manyLoaded(150)

        vm.toggleAll()

        assertEquals(uris(1..max), vm.state.value.selected)
        assertNotNull(vm.message.value)
    }

    @Test fun toggleAll_fillsUpToTheLimit_keepingWhatWasSelected() = runTest {
        val vm = manyLoaded(150)
        vm.toggle("u150")

        vm.toggleAll()

        assertEquals(uris(1 until max) + "u150", vm.state.value.selected)
    }

    /** 상한 때문에 "모두 선택됨"이 될 수 없는 묶음도, 한 번 더 누르면 풀 수 있어야 한다. */
    @Test fun toggleAll_whenTheLimitIsReached_deselectsWhatIsSelectedThere() = runTest {
        val vm = manyLoaded(150)
        vm.toggleAll()

        vm.toggleAll()

        assertTrue(vm.state.value.selected.isEmpty())
    }

    @Test fun toggleGroup_selectsAndDeselectsThatGroupOnly() = runTest {
        val vm = manyLoaded(10)
        vm.toggle("u9")

        vm.toggleGroup(listOf("u2", "u3", "u4"))
        assertEquals(setOf("u9", "u2", "u3", "u4"), vm.state.value.selected)

        vm.toggleGroup(listOf("u2", "u3", "u4"))
        assertEquals(setOf("u9"), vm.state.value.selected)
    }

    @Test fun toggleGroup_partlySelected_selectsTheRest() = runTest {
        val vm = manyLoaded(10)
        vm.toggle("u3")

        vm.toggleGroup(listOf("u2", "u3", "u4"))

        assertEquals(setOf("u2", "u3", "u4"), vm.state.value.selected)
    }

    @Test fun toggleGroup_ignoresPhotosThatAreNotShown() = runTest {
        val vm = loaded()
        vm.showAlbum(cam)

        vm.toggleGroup(listOf("u1", "u2", "없는 사진"))

        assertEquals(setOf("u2"), vm.state.value.selected)
    }

    @Test fun drag_selectsFromTheFirstPhotoToTheCurrentOne() = runTest {
        val vm = manyLoaded(10)

        vm.dragStart("u3")
        assertEquals(setOf("u3"), vm.state.value.selected)

        vm.dragTo("u6")
        assertEquals(uris(3..6), vm.state.value.selected)
    }

    @Test fun drag_backwards_selectsTowardsTheTop() = runTest {
        val vm = manyLoaded(10)

        vm.dragStart("u5")
        vm.dragTo("u2")

        assertEquals(uris(2..5), vm.state.value.selected)
    }

    /** 손가락을 되돌리면, 범위에서 빠진 사진은 끌기 전 상태로 돌아간다. */
    @Test fun drag_shrinking_putsPhotosBackAsTheyWere() = runTest {
        val vm = manyLoaded(10)
        vm.toggle("u5")

        vm.dragStart("u3")
        vm.dragTo("u7")
        assertEquals(uris(3..7), vm.state.value.selected)

        vm.dragTo("u4")
        assertEquals(setOf("u3", "u4", "u5"), vm.state.value.selected)
    }

    @Test fun drag_acrossTheStart_keepsOnlyTheNewSide() = runTest {
        val vm = manyLoaded(10)

        vm.dragStart("u5")
        vm.dragTo("u8")
        vm.dragTo("u3")

        assertEquals(uris(3..5), vm.state.value.selected)
    }

    @Test fun drag_usesTheOrderOfTheShownAlbum() = runTest {
        val mixed = FakeMediaGateway(
            listOf(
                ph("c1", "IMG_1.jpg", cam, "Camera"),
                ph("s1", "Screenshot_1.png", shots, "Screenshots"),
                ph("c2", "IMG_2.jpg", cam, "Camera"),
                ph("s2", "Screenshot_2.png", shots, "Screenshots"),
                ph("c3", "IMG_3.jpg", cam, "Camera"),
            ),
        )
        val vm = vm(mixed)
        vm.refresh()
        vm.showAlbum(cam)

        vm.dragStart("c1")
        vm.dragTo("c3")

        assertEquals(setOf("c1", "c2", "c3"), vm.state.value.selected)
    }

    @Test fun drag_beyondTheLimit_keepsTheOnesNearestTheStart_andSaysSoOnce() = runTest {
        val vm = manyLoaded(150)

        vm.dragStart("u1")
        vm.dragTo("u150")
        assertEquals(uris(1..max), vm.state.value.selected)
        assertNotNull(vm.message.value)

        vm.message.value = null
        vm.dragTo("u149")
        assertEquals(uris(1..max), vm.state.value.selected)
        assertNull(vm.message.value)
    }

    @Test fun drag_whenNothingMoreCanBeSelected_saysSoAndSelectsNothing() = runTest {
        val vm = manyLoaded(150)
        vm.toggleAll()
        vm.message.value = null

        vm.dragStart("u120")
        vm.dragTo("u125")

        assertEquals(uris(1..max), vm.state.value.selected)
        assertNotNull(vm.message.value)
    }

    @Test fun dragEnd_keepsTheSelection_andLaterMovesAreIgnored() = runTest {
        val vm = manyLoaded(10)
        vm.dragStart("u1")
        vm.dragTo("u3")

        vm.dragEnd()
        vm.dragTo("u9")
        assertEquals(uris(1..3), vm.state.value.selected)

        vm.dragStart("u6")
        vm.dragTo("u7")
        assertEquals(uris(1..3) + uris(6..7), vm.state.value.selected)
    }

    @Test fun range_selectsEverythingBetweenTheTwoPhotos() = runTest {
        val vm = manyLoaded(10)

        vm.startRange()
        assertNotNull(vm.state.value.range)
        vm.tap("u3")
        assertEquals("u3", vm.state.value.range?.start)
        assertTrue(vm.state.value.selected.isEmpty())

        vm.tap("u6")
        assertEquals(uris(3..6), vm.state.value.selected)
        assertNull(vm.state.value.range)
    }

    @Test fun range_worksWhenTheEndComesBeforeTheStart() = runTest {
        val vm = manyLoaded(10)
        vm.startRange()

        vm.tap("u6")
        vm.tap("u3")

        assertEquals(uris(3..6), vm.state.value.selected)
    }

    @Test fun range_ofOnePhoto_selectsIt() = runTest {
        val vm = manyLoaded(10)
        vm.startRange()

        vm.tap("u4")
        vm.tap("u4")

        assertEquals(setOf("u4"), vm.state.value.selected)
        assertNull(vm.state.value.range)
    }

    @Test fun range_addsToWhatWasSelected() = runTest {
        val vm = manyLoaded(10)
        vm.toggle("u9")
        vm.startRange()

        vm.tap("u3")
        vm.tap("u4")

        assertEquals(setOf("u9", "u3", "u4"), vm.state.value.selected)
    }

    @Test fun range_cancelled_changesNothing_andTapsToggleAgain() = runTest {
        val vm = manyLoaded(10)
        vm.startRange()
        vm.tap("u3")

        vm.cancelRange()
        assertNull(vm.state.value.range)
        assertTrue(vm.state.value.selected.isEmpty())

        vm.tap("u4")
        assertEquals(setOf("u4"), vm.state.value.selected)
    }

    @Test fun range_beyondTheLimit_keepsTheOnesNearestTheStart_andSaysSo() = runTest {
        val vm = manyLoaded(150)
        vm.startRange()

        vm.tap("u120")
        vm.tap("u1")

        assertEquals(uris(21..120), vm.state.value.selected)
        assertNotNull(vm.message.value)
    }

    @Test fun range_startThatDisappears_hasToBePickedAgain() = runTest {
        val vm = loaded()
        vm.startRange()
        vm.tap("u1")
        media.photos.remove("u1")

        vm.refresh()

        assertNotNull(vm.state.value.range)
        assertNull(vm.state.value.range?.start)
    }

    @Test fun range_startInAnotherAlbum_hasToBePickedAgain() = runTest {
        val vm = loaded()
        vm.startRange()
        vm.tap("u1")

        vm.showAlbum(cam)
        assertNull(vm.state.value.range?.start)

        vm.tap("u2")
        vm.tap("u3")
        assertEquals(setOf("u2", "u3"), vm.state.value.selected)
    }

    // ── 이름 짓기 준비 ─────────────────────────────────────────

    @Test fun prepare_withNothingSelected() = runTest {
        assertEquals(Prepared.Empty, loaded().prepare())
    }

    @Test fun prepare_withoutAKey_asksForOne() = runTest {
        val vm = loaded()
        vm.toggle("u1")

        assertEquals(Prepared.NeedKey(Engine.GEMINI), vm.prepare())
    }

    @Test fun prepare_checksTheKeyOfTheSelectedEngine() = runTest {
        settings.setApiKey(ApiKeyType.GEMINI, "g-dummy")
        settings.update { it.copy(engine = Engine.CLAUDE) }
        val vm = loaded()
        vm.toggle("u1")

        assertEquals(Prepared.NeedKey(Engine.CLAUDE), vm.prepare())
    }

    @Test fun prepare_handsOverSelectedPhotosInGalleryOrder_withCurrentSettings() = runTest {
        settings.setApiKey(ApiKeyType.GEMINI, "g-dummy")
        settings.update {
            it.copy(
                pattern = NamePattern.DATE_TITLE, dateStyle = DateStyle.COMPACT, extraInstruction = "제목은 영어로",
                titleRules = listOf("영수증은 금액을 붙인다"),
            )
        }
        val vm = loaded()
        vm.toggle("u3")
        vm.toggle("u1")

        val ready = vm.prepare() as Prepared.Ready

        assertEquals(listOf("u1", "u3"), ready.session.photos.map { it.uri })
        assertEquals(NameRules(NamePattern.DATE_TITLE, DateStyle.COMPACT, DateSource.FILE), ready.session.rules)
        assertEquals("제목은 영어로", ready.session.extraInstruction)
        assertEquals(listOf("영수증은 금액을 붙인다"), ready.session.titleRules)
    }

    /** PC 화면은 목록을 다 읽은 뒤에 이어서 할 일(받은 사진을 모두 고르기)이 있어, 읽는 일을 기다릴 수 있어야 한다. */
    @Test fun refresh_handsBackTheWork_soCallersCanWaitForTheList() = runTest {
        val vm = GalleryViewModel(media, settings)

        vm.refresh().join()

        assertEquals(3, vm.state.value.photos.size)
        vm.viewModelScope.coroutineContext.job.cancelAndJoin()
    }
}
