package com.photorenamer.app.ui.preview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.rename.PlannedRename
import com.photorenamer.app.rename.PreviewState
import com.photorenamer.app.rename.ProposalEngine
import com.photorenamer.app.rename.RenameExecutor
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.rename.messageKo
import com.photorenamer.app.ui.ConsentRequest
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed interface Phase {
    /** 제안을 보고 고치는 중. */
    data object Editing : Phase

    /** 실제로 이름을 바꾸는 중. */
    data object Renaming : Phase

    data class Done(val outcomes: List<RenameOutcome>) : Phase
}

/**
 * 미리보기 화면의 흐름: 분석 → (수정·제외) → 시스템 허용 → 이름 바꾸기 → 결과.
 * 분석은 화면을 나가면 취소되고, 이름 바꾸기는 [workScope]에서 돌아 화면을 닫아도 끝까지 간다.
 */
class PreviewViewModel(
    photos: List<Photo>,
    namer: PhotoNamer,
    images: ImageSource,
    media: MediaGateway,
    history: HistoryStore,
    rules: NameRules,
    extraInstruction: String,
    zone: ZoneId = ZoneId.systemDefault(),
    private val workScope: CoroutineScope,
) : ViewModel() {
    private val engine = ProposalEngine(namer, images, media, rules, extraInstruction, zone)
    private val executor = RenameExecutor(media, history)

    val state: StateFlow<PreviewState> = engine.state
    val phase = MutableStateFlow<Phase>(Phase.Editing)
    val consent = MutableStateFlow<ConsentRequest?>(null)

    /** 한 번 보여 주고 지우는 안내 문구. */
    val message = MutableStateFlow<String?>(null)

    /** 허용을 기다리는 이름 바꾸기. 사용자가 본 미리보기 그대로다. */
    private var pending: List<PlannedRename>? = null

    init {
        viewModelScope.launch { engine.analyze(photos) }
    }

    fun edit(uri: String, text: String) = engine.edit(uri, text)

    fun setIncluded(uri: String, included: Boolean) = engine.setIncluded(uri, included)

    fun retry(uri: String) {
        viewModelScope.launch { engine.retry(uri) }
    }

    fun retryFailed() {
        viewModelScope.launch { engine.retryFailed() }
    }

    /** [N장 이름 바꾸기]를 눌렀다. 아직 아무것도 바꾸지 않고, 시스템 허용 창을 요청한다. */
    fun requestRename() {
        if (phase.value != Phase.Editing || pending != null || state.value.analyzing) return
        val plans = engine.plans()
        if (plans.isEmpty()) {
            message.value = "바꿀 이름이 없어요."
            return
        }
        pending = plans
        consent.value = ConsentRequest(plans.map { it.uri })
    }

    fun onConsentShown() {
        consent.value = null
    }

    fun onConsentResult(granted: Boolean) {
        val plans = pending ?: return
        pending = null
        consent.value = null
        if (!granted) {
            message.value = "허용하지 않아서 이름을 바꾸지 않았어요."
            return
        }
        phase.value = Phase.Renaming
        workScope.launch {
            val outcomes = try {
                executor.rename(plans)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 기록 저장 실패 같은 드문 경우. 이미 바뀐 것은 갤러리에 그대로 보인다.
                message.value = e.messageKo()
                emptyList()
            }
            phase.value = Phase.Done(outcomes)
        }
    }
}
