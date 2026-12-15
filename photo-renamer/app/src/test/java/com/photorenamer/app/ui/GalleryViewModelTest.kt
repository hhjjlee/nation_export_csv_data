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
        settings.update { it.copy(pattern = NamePattern.DATE_TITLE, dateStyle = DateStyle.COMPACT, extraInstruction = "제목은 영어로") }
        val vm = loaded()
        vm.toggle("u3")
        vm.toggle("u1")

        val ready = vm.prepare() as Prepared.Ready

        assertEquals(listOf("u1", "u3"), ready.session.photos.map { it.uri })
        assertEquals(NameRules(NamePattern.DATE_TITLE, DateStyle.COMPACT, DateSource.FILE), ready.session.rules)
        assertEquals("제목은 영어로", ready.session.extraInstruction)
    }
}
