package com.photorenamer.app.ui.preview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.learn.RuleLearner
import com.photorenamer.app.learn.TitleCorrections
import com.photorenamer.app.learn.TitleRuleStore
import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.net.ApiError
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface Phase {
    /** 제안을 보고 고치는 중. */
    data object Editing : Phase

    /** 실제로 이름을 바꾸는 중. */
    data object Renaming : Phase

    data class Done(val outcomes: List<RenameOutcome>) : Phase
}

/** 결과 창 아래쪽의 "이름 규칙 학습" 상태. 이름 바꾸기 결과([Phase.Done])와는 따로 움직인다. */
sealed interface Learning {
    /** 보여 줄 것이 없다(고친 이름이 없거나, 찾은 규칙이 없거나, 사용자가 닫았다). */
    data object None : Learning

    /** 고친 이름에서 규칙을 찾는 중. */
    data object Working : Learning

    /**
     * 찾은 규칙과, 그 가운데 지금 체크되어 있는 것. 사용자가 골라 저장하기 전에는 어디에도 저장되지 않는다.
     * 무엇이 체크됐는지를 화면이 아니라 여기에 두는 까닭: 화면은 회전·테마 전환 때 다시 만들어지는데,
     * 그때 "모두 체크"로 돌아가면 사용자가 뺀 규칙이 저장될 수 있다.
     */
    data class Proposed(val rules: List<String>, val checked: Set<String> = rules.toSet()) : Learning

    data class Saved(val count: Int) : Learning

    /** 한 줄로만 알릴 일(찾지 못함, 자리가 없음, 저장 실패). */
    data class Notice(val text: String) : Learning
}

/**
 * 미리보기 화면의 흐름: 분석 → (수정·제외) → 시스템 허용 → 이름 바꾸기 → 결과 → (고친 이름이 있으면) 이름 규칙 제안.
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
    /** 화면이 열릴 때 한 번 알려 줄 말. */
    notice: String? = null,
    /** 사용자가 저장해 둔 이름 규칙. 제목을 지을 때 AI에게 함께 전달한다. */
    titleRules: List<String> = emptyList(),
    /** 고친 이름에서 규칙을 찾는 엔진과 규칙 저장소. 둘 중 하나라도 없으면 규칙을 찾지 않는다. */
    private val learner: RuleLearner? = null,
    private val ruleStore: TitleRuleStore? = null,
) : ViewModel() {
    private val nameRules = rules
    private val engine = ProposalEngine(namer, images, media, rules, extraInstruction, zone, titleRules = titleRules)
    private val executor = RenameExecutor(media, history)

    val state: StateFlow<PreviewState> = engine.state
    val phase = MutableStateFlow<Phase>(Phase.Editing)
    val consent = MutableStateFlow<ConsentRequest?>(null)

    /** 한 번 보여 주고 지우는 안내 문구. */
    val message = MutableStateFlow(notice)

    /** 고친 이름에서 찾은 이름 규칙. 결과 창에서 사용자에게 저장할지 묻는다. */
    val learning = MutableStateFlow<Learning>(Learning.None)
    private var learningJob: Job? = null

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

    /**
     * 확인 버튼([N장 이름 바꾸기] 등)을 눌렀다. 이름을 바꿀 사진이 있으면 아직 아무것도 하지 않고 시스템 허용 창을 요청한다.
     * 사본으로 저장할 사진뿐이면(이 앱이 새로 만드는 파일이라 허용이 필요 없다) 바로 저장한다.
     */
    fun requestRename() {
        if (phase.value != Phase.Editing || pending != null || state.value.analyzing) return
        val plans = engine.plans()
        if (plans.isEmpty()) {
            message.value = "바꿀 이름이 없어요."
            return
        }
        val originals = plans.filter { !it.copy }
        if (originals.isEmpty()) {
            run(plans)
            return
        }
        pending = plans
        consent.value = ConsentRequest(originals.map { it.uri })
    }

    fun onConsentShown() {
        consent.value = null
    }

    fun onConsentResult(granted: Boolean) {
        val plans = pending ?: return
        pending = null
        consent.value = null
        if (!granted) {
            // 사본으로 저장할 사진이 섞여 있어도 따로 저장하지 않는다. 사용자가 확인한 묶음 전체를 하거나, 전혀 하지 않는다.
            message.value = if (plans.any { it.copy }) "허용하지 않아서 이름을 바꾸지도, 사본을 저장하지도 않았어요." else "허용하지 않아서 이름을 바꾸지 않았어요."
            return
        }
        run(plans)
    }

    private fun run(plans: List<PlannedRename>) {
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
            // 결과를 먼저 보여 준 뒤에 시작한다. 규칙 찾기가 느리거나 실패해도 결과 창은 그대로다.
            learningJob = viewModelScope.launch { findRules(outcomes) }
        }
    }

    /**
     * 실제로 바뀐(또는 사본으로 저장된) 사진 가운데 사용자가 AI의 이름을 고친 것이 있으면, 그 제목 글자만 보내 규칙을 찾는다.
     * 사진은 다시 보내지 않는다. 찾은 규칙은 [Learning.Proposed]로 보여 주기만 한다.
     */
    private suspend fun findRules(outcomes: List<RenameOutcome>) {
        val learner = learner ?: return
        val store = ruleStore ?: return
        val done = outcomes.filter { it is RenameOutcome.Renamed || it is RenameOutcome.Copied }.mapTo(HashSet()) { it.uri }
        val corrections = TitleCorrections.collect(state.value.items, done, nameRules)
        if (corrections.isEmpty()) return
        learning.value = Learning.Working
        learning.value = try {
            val existing = store.titleRules()
            if (existing.size >= TitleRules.MAX_COUNT) {
                Learning.Notice("이름 규칙이 ${TitleRules.MAX_COUNT}개로 가득 차서 새 규칙을 찾지 않았어요. 설정에서 정리할 수 있어요.")
            } else {
                val found = learner.learn(corrections, existing)
                if (found.isEmpty()) Learning.None else Learning.Proposed(found)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 닫기를 눌러 멈춘 요청이 "연결 끊김" 같은 오류로 돌아와도 안내를 띄우지 않는다.
            currentCoroutineContext().ensureActive()
            Learning.Notice(learningNotice(e))
        }
    }

    /** 규칙 찾기가 실패했을 때의 안내. 사진 이름 짓기와 달리 다시 시도할 곳이 없으니 이유만 짧게 덧붙인다. */
    private fun learningNotice(e: Exception): String {
        val reason = when (e) {
            is ApiError.Network -> " 인터넷 연결을 확인해 주세요."
            is ApiError.RateLimited -> " 요청 한도를 넘었어요."
            is ApiError.Server -> " AI 서버에 문제가 있어요."
            is ApiError.Auth -> " API 키를 확인해 주세요."
            else -> ""
        }
        return "고친 이름에서 규칙을 찾지 못했어요.$reason"
    }

    /** 제안된 규칙 하나의 체크를 켜거나 끈다. 제안에 없는 글은 무시한다. */
    fun toggleRule(rule: String) = learning.update { s ->
        if (s !is Learning.Proposed || rule !in s.rules) s
        else s.copy(checked = if (rule in s.checked) s.checked - rule else s.checked + rule)
    }

    /** [선택한 규칙 저장]: 제안된 규칙 가운데 체크된 것만, 보여 준 순서대로 저장한다. */
    fun saveRules() {
        val proposed = learning.value as? Learning.Proposed ?: return
        val chosen = proposed.rules.filter { it in proposed.checked }
        val store = ruleStore ?: return
        if (chosen.isEmpty()) return
        learning.value = Learning.Working
        // 저장 직후 화면을 닫아도 끝까지 가도록 화면보다 오래 사는 곳에서 한다.
        workScope.launch {
            learning.value = try {
                Learning.Saved(store.addTitleRules(chosen))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Learning.Notice("규칙을 저장하지 못했어요.")
            }
        }
    }

    /** [저장 안 함]: 아무것도 저장하지 않고 제안을 닫는다. 아직 찾는 중이면 그만둔다. */
    fun dismissRules() {
        learningJob?.cancel()
        learningJob = null
        learning.value = Learning.None
    }
}
