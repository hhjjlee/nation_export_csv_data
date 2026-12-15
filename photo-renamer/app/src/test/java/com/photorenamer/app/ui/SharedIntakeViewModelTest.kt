package com.photorenamer.app.ui

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.media.Photo
import com.photorenamer.app.naming.DateSource
import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.share.SharedBatch
import com.photorenamer.app.testing.FakeSharedResolver
import com.photorenamer.app.testing.MainDispatcherRule
import com.photorenamer.app.testing.ReverseBase64Cipher
import com.photorenamer.app.testing.photo
import com.photorenamer.app.ui.shared.IntakeState
import com.photorenamer.app.ui.shared.SharedIntakeViewModel
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 넘겨받은 사진을 확인해 미리보기에 넘기기까지의 흐름. */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedIntakeViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = ioScope) { File(tmp.root, "s.preferences_pb") }, ReverseBase64Cipher())
    }

    private val a = "content://com.other.files/photos/1"
    private val b = "content://com.other.files/photos/2"
    private val c = "content://com.other.files/photos/3"

    /** 갤러리에서 원본을 찾은 사진. */
    private val original = photo("content://media/external_primary/images/media/7", "IMG_7.jpg")

    private fun copyOf(uri: String, name: String) =
        Photo(uri, name, CopyFolder.KEY, CopyFolder.ALBUM, takenMs = 1_000, modifiedSec = 0, addedSec = 0, copy = true)

    private val resolver = FakeSharedResolver(mapOf(a to original, b to copyOf(b, "받은 사진.png"), c to null))

    private val created = mutableListOf<SharedIntakeViewModel>()
    private fun vm(batch: SharedBatch) = SharedIntakeViewModel(batch, resolver, settings).also { created += it }
    private fun haveKey() = runBlocking { settings.setApiKey(ApiKeyType.GEMINI, "dummy-value-123") }

    /** 설정을 읽는 일은 다른 스레드에서 끝나므로, 확인이 끝난 상태가 될 때까지 기다린다. */
    private suspend fun SharedIntakeViewModel.settled(): IntakeState = state.first { it !is IntakeState.Checking }

    private suspend fun SharedIntakeViewModel.ready() = (state.first { it is IntakeState.Ready } as IntakeState.Ready).session

    @After fun tearDown() = runBlocking {
        withTimeout(10_000) {
            created.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() }
            ioScope.coroutineContext.job.cancelAndJoin()
        }
    }

    /** 사진 접근 권한을 묻는 동안에는 아직 아무것도 확인하지 않는다. */
    @Test fun untilStarted_nothingIsLookedUp() = runTest {
        val vm = vm(SharedBatch(listOf(a, b)))

        assertEquals(IntakeState.Checking(done = 0, total = 2), vm.state.value)
        assertTrue(resolver.calls.isEmpty())
    }

    /**
     * 보낸 앱이 읽을 권한을 함께 넘겨주지 않은 갤러리 사진이 있으면, 사용자가 "직접 보낸 사진이 맞다"고 하기 전에는
     * 어느 사진도 읽지 않는다(읽으면 곧 미리보기에서 AI로 보내게 된다).
     */
    @Test fun photosTheSenderGaveNoReadAccessTo_areNotLookedUp_untilTheUserConfirms() = runTest {
        haveKey()
        val vm = vm(SharedBatch(listOf(a, b), unvouched = 1))

        vm.start()
        vm.start()

        assertEquals(IntakeState.Unvouched(count = 1, total = 2), vm.state.value)
        assertTrue(resolver.calls.isEmpty())

        vm.confirm()

        assertEquals(2, vm.ready().photos.size)
        assertEquals(listOf(a, b), resolver.calls)
    }

    @Test fun start_looksUpEveryPhoto_andHandsThemToThePreviewInOrder() = runTest {
        haveKey()
        settings.update {
            it.copy(
                pattern = NamePattern.DATE_TITLE, dateStyle = DateStyle.COMPACT, extraInstruction = "제목은 영어로",
                titleRules = listOf("영수증은 금액을 붙인다"),
            )
        }
        val vm = vm(SharedBatch(listOf(b, a)))

        vm.start()

        val session = vm.ready()
        assertEquals(listOf(b, a), resolver.calls)
        assertEquals(listOf(copyOf(b, "받은 사진.png"), original), session.photos)
        assertEquals(NameRules(NamePattern.DATE_TITLE, DateStyle.COMPACT, DateSource.FILE), session.rules)
        assertEquals("제목은 영어로", session.extraInstruction)
        assertEquals(listOf("영수증은 금액을 붙인다"), session.titleRules)
        assertNull(session.notice)
    }

    @Test fun startingTwice_looksUpOnce() = runTest {
        haveKey()
        val vm = vm(SharedBatch(listOf(a)))

        vm.start()
        vm.start()

        assertEquals(listOf(a), resolver.calls)
    }

    @Test fun progress_countsThePhotosChecked() = runTest {
        haveKey()
        val gate = CompletableDeferred<Unit>()
        resolver.before = { uri -> if (uri == b) gate.await() }
        val vm = vm(SharedBatch(listOf(a, b)))

        vm.start()

        assertEquals(IntakeState.Checking(done = 1, total = 2), vm.state.value)
        gate.complete(Unit)
        vm.ready()
    }

    @Test fun photosThatCannotBeTaken_areLeftOut_andTheUserIsTold() = runTest {
        haveKey()
        val vm = vm(SharedBatch(listOf(a, c), unusable = 2))

        vm.start()

        val session = vm.ready()
        assertEquals(listOf(original), session.photos)
        assertEquals("이미지가 아니거나 열 수 없는 3개는 받지 않았어요.", session.notice)
    }

    @Test fun aLookupThatFails_countsAsAPhotoThatCannotBeTaken() = runTest {
        haveKey()
        resolver.before = { uri -> if (uri == b) throw SecurityException("읽기 거부") }
        val vm = vm(SharedBatch(listOf(a, b)))

        vm.start()

        val session = vm.ready()
        assertEquals(listOf(original), session.photos)
        assertEquals("이미지가 아니거나 열 수 없는 1개는 받지 않았어요.", session.notice)
    }

    @Test fun photosOverTheLimit_areMentioned() = runTest {
        haveKey()
        val vm = vm(SharedBatch(listOf(a, c), overLimit = 30))

        vm.start()

        val session = vm.ready()
        assertEquals("한 번에 100장까지 받을 수 있어서 앞의 100장만 받았어요. 이미지가 아니거나 열 수 없는 1개는 받지 않았어요.", session.notice)
    }

    /** 같은 사진을 두 주소로 넘겨받으면(원본이 같으면) 한 번만 다룬다. */
    @Test fun twoAddressesOfTheSameGalleryPhoto_becomeOne() = runTest {
        haveKey()
        val again = "content://com.other.files/photos/1-again"
        val resolver = FakeSharedResolver(mapOf(a to original, again to original))
        val vm = SharedIntakeViewModel(SharedBatch(listOf(a, again)), resolver, settings).also { created += it }

        vm.start()

        val session = vm.ready()
        assertEquals(listOf(original), session.photos)
        assertNull(session.notice)
    }

    @Test fun whenNoPhotoCanBeTaken_itEndsEmpty() = runTest {
        haveKey()
        val vm = vm(SharedBatch(listOf(c)))

        vm.start()

        assertEquals(IntakeState.Empty, vm.state.value)
    }

    @Test fun aShareWithoutPhotos_endsEmpty() = runTest {
        val vm = vm(SharedBatch(emptyList(), unusable = 2))

        vm.start()

        assertEquals(IntakeState.Empty, vm.state.value)
        assertTrue(resolver.calls.isEmpty())
    }

    @Test fun withoutAnApiKey_asksForOne_andGoesOnOnceItIsThere() = runTest {
        val vm = vm(SharedBatch(listOf(a, b)))

        vm.start()

        assertEquals(IntakeState.NeedKey(Engine.GEMINI), vm.settled())

        // 설정에 다녀왔지만 키를 넣지 않았다.
        vm.recheckKey()
        assertEquals(IntakeState.NeedKey(Engine.GEMINI), vm.state.value)

        haveKey()
        vm.recheckKey()

        val session = vm.ready()
        assertEquals(listOf(original, copyOf(b, "받은 사진.png")), session.photos)
        // 사진을 다시 확인하지는 않는다.
        assertEquals(listOf(a, b), resolver.calls)
    }

    @Test fun theKeyOfTheChosenEngine_isTheOneThatCounts() = runTest {
        haveKey()
        settings.update { it.copy(engine = Engine.CLAUDE) }
        val vm = vm(SharedBatch(listOf(a)))

        vm.start()

        assertEquals(IntakeState.NeedKey(Engine.CLAUDE), vm.settled())
    }

    @Test fun recheckingTheKey_whilePhotosAreStillBeingChecked_changesNothing() = runTest {
        haveKey()
        val gate = CompletableDeferred<Unit>()
        resolver.before = { gate.await() }
        val vm = vm(SharedBatch(listOf(a)))
        vm.start()

        vm.recheckKey()

        assertEquals(IntakeState.Checking(done = 0, total = 1), vm.state.value)
        gate.complete(Unit)
        vm.ready()
    }
}
