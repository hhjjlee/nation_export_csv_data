package com.photorenamer.app.screens

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.media.CopyFolder
import com.photorenamer.app.media.Photo
import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.rename.ItemStatus
import com.photorenamer.app.rename.PreviewState
import com.photorenamer.app.rename.ProposalItem
import com.photorenamer.app.rename.RenameExecutor
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.testing.SEOUL
import com.photorenamer.app.ui.ConsentSkip
import com.photorenamer.app.testing.photo
import com.photorenamer.app.testing.seoulNoonMs
import com.photorenamer.app.ui.gallery.Album
import com.photorenamer.app.ui.gallery.GalleryContent
import com.photorenamer.app.ui.gallery.GalleryState
import com.photorenamer.app.ui.gallery.PhotoAccess
import com.photorenamer.app.ui.gallery.RangePick
import com.photorenamer.app.ui.gallery.SelectionActions
import com.photorenamer.app.ui.history.Batch
import com.photorenamer.app.ui.history.HistoryContent
import com.photorenamer.app.ui.preview.Learning
import com.photorenamer.app.ui.preview.Phase
import com.photorenamer.app.ui.preview.PreviewContent
import com.photorenamer.app.ui.settings.SettingsContent
import com.photorenamer.app.ui.shared.IntakeState
import com.photorenamer.app.ui.shared.SharedIntakeContent
import com.photorenamer.app.ui.theme.PhotoRenamerTheme
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 기기 없이 화면을 그려 본다. 그림은 build/outputs/roborazzi 에 저장된다.
 * 사진 썸네일은 실제 갤러리가 없어서 빈 칸으로 나온다.
 *
 * 빙글빙글 도는 진행 표시는 끝나지 않는 애니메이션이라, 시계를 직접 넘겨서 한 장면만 찍는다.
 * (자동으로 두면 화면이 "멈출 때"를 기다리다 테스트가 끝나지 않는다.)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-420dpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { PhotoRenamerTheme { content() } }
        compose.mainClock.advanceTimeBy(600)
        captureScreenRoboImage("build/outputs/roborazzi/$name.png")
    }

    private val shots = "external_primary:Pictures/Screenshots/"
    private val cam = "external_primary:DCIM/Camera/"
    private val photos = listOf(
        photo("u1", "Screenshot_20261215-143022.png", shots, seoulNoonMs(2026, 12, 15)).copy(albumName = "Screenshots"),
        photo("u2", "IMG_1234.jpg", cam, seoulNoonMs(2026, 12, 14)).copy(albumName = "Camera"),
        photo("u3", "KakaoTalk_20261210_091533.jpg", cam).copy(albumName = "Camera"),
        photo("u4", "스타벅스 영수증_2026-12-10.jpg", cam).copy(albumName = "Camera"),
        photo("u5", "IMG_1236.jpg", cam).copy(albumName = "Camera"),
    )

    // ── 홈(갤러리) ─────────────────────────────────────────────

    @Composable
    private fun Gallery(state: GalleryState, access: PhotoAccess) = GalleryContent(
        state = state, engine = Engine.GEMINI, access = access, snackbar = SnackbarHostState(),
        onTap = {}, select = SelectionActions({}, {}, {}, {}, {}, {}, {}),
        onShowAlbum = {}, onClearSelection = {}, onName = {}, onRequestAccess = {},
        onOpenAppSettings = {}, onOpenHistory = {}, onOpenSettings = {},
        zone = SEOUL, today = LocalDate.of(2026, 12, 15),
    )

    private val loaded = GalleryState(
        loading = false, photos = photos,
        albums = listOf(Album(shots, "Screenshots", 1), Album(cam, "Camera", 4)),
    )

    @Test fun gallery() = shot("gallery") { Gallery(loaded.copy(selected = setOf("u1", "u3")), PhotoAccess.FULL) }

    @Test fun gallery_rangeStart() = shot("gallery_range_start") { Gallery(loaded.copy(range = RangePick()), PhotoAccess.FULL) }

    @Test fun gallery_rangeEnd() = shot("gallery_range_end") {
        Gallery(loaded.copy(selected = setOf("u1"), range = RangePick("u3")), PhotoAccess.FULL)
    }

    @Test fun gallery_album() = shot("gallery_album") { Gallery(loaded.copy(album = cam), PhotoAccess.PARTIAL) }

    @Test fun gallery_noAccess() = shot("gallery_no_access") { Gallery(GalleryState(), PhotoAccess.NONE) }

    @Test fun gallery_loading() = shot("gallery_loading") { Gallery(GalleryState(), PhotoAccess.FULL) }

    @Test fun gallery_empty() = shot("gallery_empty") { Gallery(GalleryState(loading = false), PhotoAccess.FULL) }

    // ── 미리보기 ───────────────────────────────────────────────

    @Composable
    private fun Preview(
        state: PreviewState, phase: Phase = Phase.Editing, fullAccess: Boolean = true, learning: Learning = Learning.None,
    ) = PreviewContent(
        state = state, phase = phase, snackbar = SnackbarHostState(),
        onBack = {}, onEdit = { _, _ -> }, onInclude = { _, _ -> }, onRetry = {}, onRetryFailed = {},
        onRename = {}, onOpenSettings = {}, onDone = {}, fullAccess = fullAccess, learning = learning,
    )

    private val analyzing = PreviewState(
        items = listOf(
            ProposalItem(photos[0], ItemStatus.READY, "카카오뱅크 이체 확인_2026-12-15", included = true),
            ProposalItem(photos[1], ItemStatus.READY, "스타벅스 영수증_2026-12-10", included = true),
            ProposalItem(photos[2], ItemStatus.ANALYZING),
            ProposalItem(photos[4], ItemStatus.WAITING),
        ),
        usage = TokenUsage(2_480, 96),
        finalNames = mapOf(
            "u1" to "카카오뱅크 이체 확인_2026-12-15.png",
            "u2" to "스타벅스 영수증_2026-12-10 (2).jpg",
        ),
    )

    private val finished = PreviewState(
        items = listOf(
            ProposalItem(photos[0], ItemStatus.READY, "카카오뱅크 이체 확인_2026-12-15", included = true),
            ProposalItem(photos[1], ItemStatus.READY, "스타벅스 영수증_2026-12-10", included = true),
            ProposalItem(photos[2], ItemStatus.FAILED, error = "요청 한도를 넘었어요. 잠시 후 다시 시도해 주세요."),
            ProposalItem(photos[4], ItemStatus.READY, "제주 성산일출봉 일출_2026-12-10", included = false),
        ),
        usage = TokenUsage(4_960, 188),
        finalNames = mapOf(
            "u1" to "카카오뱅크 이체 확인_2026-12-15.png",
            "u2" to "스타벅스 영수증_2026-12-10 (2).jpg",
        ),
    )

    @Test fun preview_analyzing() = shot("preview_analyzing") { Preview(analyzing) }

    @Test fun preview_finished() = shot("preview_finished") { Preview(finished) }

    @Test fun preview_wrongKey() = shot("preview_wrong_key") {
        Preview(
            PreviewState(
                items = photos.take(3).map { ProposalItem(it, ItemStatus.FAILED, error = "API 키가 올바르지 않아요. 설정에서 확인해 주세요.") },
                authFailed = true,
            ),
        )
    }

    @Test fun preview_renaming() = shot("preview_renaming") { Preview(finished, Phase.Renaming) }

    @Test fun preview_done() = shot("preview_done") {
        Preview(
            finished,
            Phase.Done(
                listOf(
                    RenameOutcome.Renamed("u1", photos[0].name, "카카오뱅크 이체 확인_2026-12-15.png"),
                    RenameOutcome.Renamed("u2", photos[1].name, "스타벅스 영수증_2026-12-10 (2).jpg"),
                    RenameOutcome.Failed("u5", photos[4].name, RenameExecutor.MISSING),
                ),
            ),
        )
    }

    // ── 고친 이름에서 찾은 규칙 ────────────────────────────────

    private val twoRenamed = Phase.Done(
        listOf(
            RenameOutcome.Renamed("u1", photos[0].name, "카카오뱅크 이체 확인_2026-12-15.png"),
            RenameOutcome.Renamed("u2", photos[1].name, "스타벅스 4500원 영수증_2026-12-10.jpg"),
        ),
    )
    private val foundRules = listOf("영수증은 가게 이름 뒤에 금액을 붙인다", "스크린샷은 앱 이름을 앞에 쓴다")

    @Test fun rules_searching() = shot("rules_searching") { Preview(finished, twoRenamed, learning = Learning.Working) }

    @Test fun rules_proposed() = shot("rules_proposed") { Preview(finished, twoRenamed, learning = Learning.Proposed(foundRules)) }

    @Test fun rules_saved() = shot("rules_saved") { Preview(finished, twoRenamed, learning = Learning.Saved(2)) }

    @Test fun rules_notice() = shot("rules_notice") {
        Preview(finished, twoRenamed, learning = Learning.Notice("고친 이름에서 규칙을 찾지 못했어요. 인터넷 연결을 확인해 주세요."))
    }

    // ── 다른 앱에서 넘겨받은 사진 ──────────────────────────────

    private fun sharedPhoto(n: Int, name: String) = Photo(
        "content://com.other.app/photos/$n", name, CopyFolder.KEY, CopyFolder.ALBUM,
        takenMs = seoulNoonMs(2026, 11, 3), modifiedSec = 0, addedSec = 0, copy = true,
    )

    /** 갤러리에서 원본을 찾은 사진 한 장과, 원본이 없어 사본으로 저장될 사진 두 장. */
    private val sharedMixed = PreviewState(
        items = listOf(
            ProposalItem(photos[1], ItemStatus.READY, "스타벅스 영수증_2026-12-14", included = true),
            ProposalItem(sharedPhoto(1, "KakaoTalk_20261103_184512345.jpg"), ItemStatus.READY, "동창회 모임 안내_2026-11-03", included = true),
            ProposalItem(sharedPhoto(2, "image.png"), ItemStatus.READY, "택배 배송 조회 화면_2026-11-03", included = true),
        ),
        usage = TokenUsage(3_720, 141),
        finalNames = mapOf(
            "u2" to "스타벅스 영수증_2026-12-14.jpg",
            "content://com.other.app/photos/1" to "동창회 모임 안내_2026-11-03.jpg",
            "content://com.other.app/photos/2" to "택배 배송 조회 화면_2026-11-03 (2).png",
        ),
    )

    @Test fun shared_preview() = shot("shared_preview") { Preview(sharedMixed) }

    @Test fun shared_previewPartialAccess() = shot("shared_preview_partial_access") {
        Preview(sharedMixed.copy(items = sharedMixed.items.drop(1), finalNames = sharedMixed.finalNames - "u2"), fullAccess = false)
    }

    @Test fun shared_done() = shot("shared_done") {
        Preview(
            sharedMixed,
            Phase.Done(
                listOf(
                    RenameOutcome.Renamed("u2", photos[1].name, "스타벅스 영수증_2026-12-14.jpg"),
                    RenameOutcome.Copied("content://com.other.app/photos/1", "KakaoTalk_20261103_184512345.jpg", "동창회 모임 안내_2026-11-03.jpg", "g1"),
                    RenameOutcome.Copied("content://com.other.app/photos/2", "image.png", "택배 배송 조회 화면_2026-11-03 (2).png", "g2"),
                ),
            ),
        )
    }

    @Test fun shared_checking() = shot("shared_checking") {
        SharedIntakeContent(IntakeState.Checking(done = 3, total = 8), onHome = {}, onOpenSettings = {})
    }

    @Test fun shared_unvouched() = shot("shared_unvouched") {
        SharedIntakeContent(IntakeState.Unvouched(count = 3, total = 3), onHome = {}, onOpenSettings = {})
    }

    @Test fun shared_empty() = shot("shared_empty") {
        SharedIntakeContent(IntakeState.Empty, onHome = {}, onOpenSettings = {})
    }

    @Test fun shared_needKey() = shot("shared_need_key") {
        SharedIntakeContent(IntakeState.NeedKey(Engine.GEMINI), onHome = {}, onOpenSettings = {})
    }

    // ── 기록 ───────────────────────────────────────────────────

    @Composable
    private fun History(batches: List<Batch>, busy: Boolean = false) = HistoryContent(
        batches = batches, busy = busy, snackbar = SnackbarHostState(), onBack = {}, onUndo = {}, onClear = {}, zone = SEOUL,
    )

    @Test fun history() = shot("history") {
        val today = seoulNoonMs(LocalDate.now(SEOUL).year, 12, 15)
        val lastYear = seoulNoonMs(LocalDate.now(SEOUL).year - 1, 3, 2)
        History(
            listOf(
                Batch(
                    2, today,
                    listOf(
                        RenameRecord(3, 2, "u1", photos[0].name, "카카오뱅크 이체 확인_2026-12-15.png", today),
                        RenameRecord(4, 2, "u2", photos[1].name, "스타벅스 영수증_2026-12-10 (2).jpg", today, RecordState.REVERTED),
                    ),
                ),
                Batch(
                    1, lastYear,
                    listOf(RenameRecord(1, 1, "u9", "IMG_0001.jpg", "아파트 관리비 고지서_2025-03-02.jpg", lastYear, RecordState.MISSING)),
                ),
            ),
        )
    }

    @Test fun history_empty() = shot("history_empty") { History(emptyList()) }

    /** 한 묶음에 이름을 바꾼 사진과 사본으로 저장한 사진이 섞인 기록. 사본에는 되돌리기가 없다. */
    @Test fun history_withCopies() = shot("history_with_copies") {
        val today = seoulNoonMs(LocalDate.now(SEOUL).year, 12, 15)
        History(
            listOf(
                Batch(
                    3, today,
                    listOf(
                        RenameRecord(5, 3, "u2", photos[1].name, "스타벅스 영수증_2026-12-14.jpg", today),
                        RenameRecord(6, 3, "g1", "KakaoTalk_20261103_184512345.jpg", "동창회 모임 안내_2026-11-03.jpg", today, RecordState.COPIED),
                    ),
                ),
                Batch(2, today, listOf(RenameRecord(4, 2, "g2", "image.png", "택배 배송 조회 화면_2026-11-03.png", today, RecordState.COPIED))),
            ),
        )
    }

    // ── 설정 ───────────────────────────────────────────────────

    @Test fun settings() = shot("settings") {
        SettingsContent(
            settings = AppSettings(), storedKeys = setOf(ApiKeyType.GEMINI), geminiModels = emptyList(),
            snackbar = SnackbarHostState(), onBack = {}, onUpdate = {}, onSaveKey = { _, _ -> }, onLoadGeminiModels = {},
            consentSkip = ConsentSkip.OFF, onOpenConsentSettings = {}, onGrantConsentPermissions = {},
            today = LocalDate.of(2026, 12, 15),
        )
    }

    @Test
    @Config(qualifiers = "+h2400dp")
    fun settings_whole() = shot("settings_whole") {
        SettingsContent(
            settings = AppSettings(engine = Engine.CLAUDE, extraInstruction = "영수증은 가게 이름과 금액을 넣어 줘", titleRules = foundRules),
            storedKeys = emptySet(), geminiModels = emptyList(),
            snackbar = SnackbarHostState(), onBack = {}, onUpdate = {}, onSaveKey = { _, _ -> }, onLoadGeminiModels = {},
            consentSkip = ConsentSkip.NEEDS_PERMISSION, onOpenConsentSettings = {}, onGrantConsentPermissions = {},
            today = LocalDate.of(2026, 12, 15),
        )
    }

    /** 규칙 하나를 고치는 중: 그 줄만 글자 칸으로 바뀐다. */
    @Test
    @Config(qualifiers = "+h2400dp")
    fun settings_ruleEditing() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            PhotoRenamerTheme {
                SettingsContent(
                    settings = AppSettings(titleRules = foundRules), storedKeys = setOf(ApiKeyType.GEMINI), geminiModels = emptyList(),
                    snackbar = SnackbarHostState(), onBack = {}, onUpdate = {}, onSaveKey = { _, _ -> }, onLoadGeminiModels = {},
                    consentSkip = ConsentSkip.ON, onOpenConsentSettings = {}, onGrantConsentPermissions = {},
                    today = LocalDate.of(2026, 12, 15),
                )
            }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithContentDescription("규칙 고치기: ${foundRules[0]}").performClick()
        // 시계를 손으로 돌릴 때는, 다시 그린 내용이 자리를 잡도록 한 번 더 기다린다.
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(600)
        // 고치는 칸이 실제로 열린 화면을 찍는지 확인하고 찍는다.
        compose.onNodeWithText("규칙 저장").assertIsDisplayed()
        captureScreenRoboImage("build/outputs/roborazzi/settings_rule_editing.png")
    }

    // ── 어두운 테마 ────────────────────────────────────────────

    @Test
    @Config(qualifiers = "+night")
    fun dark_preview() = shot("dark_preview") { Preview(finished) }

    @Test
    @Config(qualifiers = "+night")
    fun dark_gallery() = shot("dark_gallery") { Gallery(loaded.copy(selected = setOf("u2")), PhotoAccess.FULL) }
}
