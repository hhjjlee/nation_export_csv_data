package com.photorenamer.app.screens

import android.os.Looper
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.media.Photo
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.testing.FakeMediaGateway
import com.photorenamer.app.testing.ReverseBase64Cipher
import com.photorenamer.app.testing.SEOUL
import com.photorenamer.app.testing.photo
import com.photorenamer.app.testing.seoulNoonMs
import com.photorenamer.app.ui.gallery.GalleryContent
import com.photorenamer.app.ui.gallery.GalleryViewModel
import com.photorenamer.app.ui.gallery.PHOTO_GRID_TAG
import com.photorenamer.app.ui.gallery.PhotoAccess
import com.photorenamer.app.ui.gallery.SelectionActions
import com.photorenamer.app.ui.theme.PhotoRenamerTheme
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 홈 화면에서 여러 장을 한 번에 고르는 방법들을, 실제 화면 로직에 연결해서 손가락 동작으로 확인한다.
 * (기기 없이 도는 테스트라 실제 손가락의 떨림·속도까지는 흉내 내지 못한다.)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class GallerySelectionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()

    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = ioScope) { File(tmp.root, "s.preferences_pb") }, ReverseBase64Cipher())
    }
    private val created = mutableListOf<GalleryViewModel>()
    private val grid = LazyGridState()

    @After fun tearDown() {
        created.forEach { it.viewModelScope.cancel() }
        shadowOf(Looper.getMainLooper()).idle()
        ioScope.cancel()
        runBlocking { withTimeout(10_000) { ioScope.coroutineContext.job.join() } }
    }

    private fun name(i: Int) = "IMG_$i.jpg"

    /** 같은 날 찍은 사진 [count]장: u1 … uN. */
    private fun sameDay(count: Int) = (1..count).map { photo("u$it", name(it)) }

    private fun show(photos: List<Photo>): GalleryViewModel {
        val vm = GalleryViewModel(FakeMediaGateway(photos), settings).also { created += it }
        vm.refresh()
        compose.setContent {
            PhotoRenamerTheme {
                val state by vm.state.collectAsState()
                GalleryContent(
                    state = state, engine = Engine.GEMINI, access = PhotoAccess.FULL, snackbar = remember { SnackbarHostState() },
                    onTap = vm::tap,
                    select = SelectionActions(vm::toggleAll, vm::toggleGroup, vm::startRange, vm::cancelRange, vm::dragStart, vm::dragTo, vm::dragEnd),
                    onShowAlbum = vm::showAlbum, onClearSelection = vm::clearSelection, onName = {}, onRequestAccess = {},
                    onOpenAppSettings = {}, onOpenHistory = {}, onOpenSettings = {},
                    zone = SEOUL, today = LocalDate.of(2026, 12, 15), gridState = grid,
                )
            }
        }
        return vm
    }

    private fun gridNode() = compose.onNodeWithTag(PHOTO_GRID_TAG)

    /** 사진 칸의 자리(격자 기준). */
    private fun cell(i: Int): Rect {
        val origin = gridNode().fetchSemanticsNode().boundsInRoot.topLeft
        return compose.onNodeWithText(name(i)).fetchSemanticsNode().boundsInRoot.translate(-origin.x, -origin.y)
    }

    private fun uris(range: IntRange) = range.map { "u$it" }.toSet()

    /**
     * 시계를 직접 넘기는 테스트에서, 손가락 동작이 바꾼 상태가 화면에 전해지게 한다.
     * (실제 기기에서는 저절로 전해진다. 기기 없이 도는 테스트에서는 밀린 일을 한 번 처리해 줘야 한다.)
     */
    private fun settle() = compose.waitForIdle()

    // ── 길게 눌러 끌기 ─────────────────────────────────────────

    @Test fun longPressAndDrag_selectsEveryPhotoOnTheWay() {
        val vm = show(sameDay(9))
        val from = cell(2).center
        val to = cell(8).center

        gridNode().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(to)
        }
        assertEquals(uris(2..8), vm.state.value.selected)
        compose.onNodeWithText("7장 선택됨").assertIsDisplayed()

        gridNode().performTouchInput { up() }
        assertEquals(uris(2..8), vm.state.value.selected)
    }

    @Test fun draggingBack_shrinksTheSelection() {
        val vm = show(sameDay(9))
        val from = cell(2).center
        val far = cell(8).center
        val near = cell(4).center

        gridNode().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(far)
            moveTo(near)
            up()
        }

        assertEquals(uris(2..4), vm.state.value.selected)
    }

    /** 길게 누르기만 하고 떼면 그 한 장만 골라진 채로 남아야 한다(손을 뗄 때 "한 번 누른 것"으로 다시 풀리면 안 된다). */
    @Test fun longPressWithoutMoving_selectsThatPhoto_andItStaysSelected() {
        val vm = show(sameDay(9))
        val at = cell(5).center

        gridNode().performTouchInput {
            down(at)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            up()
        }

        assertEquals(setOf("u5"), vm.state.value.selected)
        compose.onNodeWithText("1장 선택됨").assertIsDisplayed()
    }

    /**
     * 손가락 위치와 칸의 위치를 같은 기준으로 견주는지: 칸의 맨 구석에서 시작하거나 끝나도 그 칸이 잡혀야 한다.
     * (기준이 어긋나면 구석은 "칸 사이의 틈"으로 읽혀서 끌기가 시작되지 않거나 끝 칸이 빠진다.)
     */
    @Test fun dragStartingAtTheVeryCornerOfACell_startsFromThatCell() {
        val vm = show(sameDay(9))
        val from = cell(1).topLeft + Offset(2f, 2f)
        val to = cell(3).center

        gridNode().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(to)
            up()
        }

        assertEquals(uris(1..3), vm.state.value.selected)
    }

    @Test fun dragEndingAtTheVeryCornerOfACell_reachesThatCell() {
        val vm = show(sameDay(9))
        val from = cell(1).center
        val to = cell(9).bottomRight - Offset(2f, 2f)

        gridNode().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(to)
            up()
        }

        assertEquals(uris(1..9), vm.state.value.selected)
    }

    @Test fun afterADrag_tappingStillTogglesOnePhoto() {
        val vm = show(sameDay(9))
        val from = cell(1).center
        val to = cell(3).center
        gridNode().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(to)
            up()
        }

        compose.onNodeWithText(name(2)).performClick()
        compose.onNodeWithText(name(7)).performClick()

        assertEquals(setOf("u1", "u3", "u7"), vm.state.value.selected)
    }

    /** 짧게 밀면 전처럼 목록이 움직일 뿐, 아무것도 골라지지 않는다. */
    @Test fun aQuickSwipe_scrollsWithoutSelecting() {
        val vm = show(sameDay(60))

        gridNode().performTouchInput { swipeUp() }

        assertTrue(grid.firstVisibleItemIndex > 0)
        assertTrue(vm.state.value.selected.isEmpty())
    }

    @Test fun draggingToTheBottomEdge_scrollsTheListAndKeepsSelecting() {
        compose.mainClock.autoAdvance = false
        val vm = show(sameDay(60))
        compose.mainClock.advanceTimeBy(600)
        val from = cell(1).center

        gridNode().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            moveTo(Offset(from.x, height - 4f))
        }
        val beforeScrolling = vm.state.value.selected.size
        settle()
        compose.mainClock.advanceTimeBy(1_500)

        assertTrue("목록이 따라 움직여야 한다", grid.firstVisibleItemIndex > 0)
        assertTrue("움직인 만큼 더 골라져야 한다", vm.state.value.selected.size > beforeScrolling)

        gridNode().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(200)
        val stoppedAt = grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("손을 떼면 멈춰야 한다", stoppedAt, grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset)
    }

    /** 맨 아래 줄을 길게 누르기만 했는데 목록이 저절로 움직이며 더 골라지면 안 된다. */
    @Test fun longPressNearTheBottomEdgeWithoutMoving_doesNotScroll() {
        compose.mainClock.autoAdvance = false
        val vm = show(sameDay(60))
        compose.mainClock.advanceTimeBy(600)
        // 화면에 보이는 사진 가운데 맨 아래쪽에 있는 것.
        val lowest = (1..60).last { runCatching { cell(it) }.isSuccess }
        val at = Offset(cell(lowest).center.x, gridNode().fetchSemanticsNode().size.height - 4f)

        gridNode().performTouchInput {
            down(at)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            // 가만히 누르고 있어도 손가락은 조금씩 떨린다.
            moveBy(Offset(0f, 1f))
        }
        settle()
        compose.mainClock.advanceTimeBy(1_500)

        assertEquals(0, grid.firstVisibleItemIndex)
        assertEquals(1, vm.state.value.selected.size)
    }

    // ── 날짜별 묶음 ────────────────────────────────────────────

    @Test fun dayHeader_selectsAndDeselectsThatDay() {
        val vm = show(
            listOf(
                photo("a", "today_1.jpg", takenMs = seoulNoonMs(2026, 12, 15)),
                photo("b", "today_2.jpg", takenMs = seoulNoonMs(2026, 12, 15)),
                photo("c", "yesterday_1.jpg", takenMs = seoulNoonMs(2026, 12, 14)),
                photo("d", "yesterday_2.jpg", takenMs = seoulNoonMs(2026, 12, 14)),
                photo("e", "older.jpg", takenMs = seoulNoonMs(2026, 12, 13)),
            ),
        )
        compose.onNodeWithText("오늘").assertIsDisplayed()
        compose.onNodeWithText("2026년 12월 13일 (일)").assertIsDisplayed()

        compose.onNodeWithText("어제").performClick()
        assertEquals(setOf("c", "d"), vm.state.value.selected)
        compose.onNodeWithText("2장 선택됨").assertIsDisplayed()

        compose.onNodeWithText("어제").performClick()
        assertTrue(vm.state.value.selected.isEmpty())
    }

    // ── 전체 선택 ──────────────────────────────────────────────

    @Test fun selectAllButton_selectsEverything_thenOffersToUndoIt() {
        val vm = show(sameDay(9))

        compose.onNodeWithText("전체 선택").performClick()
        assertEquals(uris(1..9), vm.state.value.selected)
        compose.onNodeWithText("9장 선택됨").assertIsDisplayed()

        compose.onNodeWithText("전체 해제").performClick()
        assertTrue(vm.state.value.selected.isEmpty())
        compose.onNodeWithText("전체 선택").assertIsDisplayed()
    }

    // ── 범위 선택 ──────────────────────────────────────────────

    @Test fun rangeMode_tellsWhatToTapNext_andSelectsTheRange() {
        val vm = show(sameDay(9))

        compose.onNodeWithText("범위 선택").performClick()
        compose.onNodeWithText("범위 선택: 시작 사진을 누르세요.").assertIsDisplayed()

        compose.onNodeWithText(name(3)).performClick()
        compose.onNodeWithText("범위 선택: 끝 사진을 누르세요.").assertIsDisplayed()
        compose.onNodeWithText("시작").assertIsDisplayed()
        assertTrue(vm.state.value.selected.isEmpty())

        compose.onNodeWithText(name(6)).performClick()
        assertEquals(uris(3..6), vm.state.value.selected)
        compose.onNodeWithText("4장 선택됨").assertIsDisplayed()
        compose.onNodeWithText("범위 선택").assertIsDisplayed()
    }

    @Test fun rangeMode_canBeCancelled() {
        val vm = show(sameDay(9))
        compose.onNodeWithText("범위 선택").performClick()
        compose.onNodeWithText(name(3)).performClick()

        compose.onNodeWithText("취소").performClick()

        compose.onNodeWithText("범위 선택").assertIsDisplayed()
        compose.onNodeWithText(name(5)).performClick()
        assertEquals(setOf("u5"), vm.state.value.selected)
    }
}
