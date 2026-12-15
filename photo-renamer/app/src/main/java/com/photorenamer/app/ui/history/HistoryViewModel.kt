package com.photorenamer.app.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.history.HistoryStore
import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.rename.OutcomeText
import com.photorenamer.app.rename.RenameExecutor
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.rename.messageKo
import com.photorenamer.app.ui.ConsentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 한 번에 바꾼 묶음. */
data class Batch(val id: Long, val time: Long, val records: List<RenameRecord>) {
    val undoable: Boolean get() = records.any { it.state == RecordState.RENAMED }
}

/**
 * 기록 화면의 흐름: 되돌리기 → (지워진 파일은 바로 '파일 없음' 표시) → 시스템 허용 → 원래 이름으로.
 * 되돌리기는 [workScope]에서 돌아 화면을 닫아도 끝까지 간다.
 */
class HistoryViewModel(
    private val media: MediaGateway,
    private val history: HistoryStore,
    private val workScope: CoroutineScope,
) : ViewModel() {
    private val executor = RenameExecutor(media, history)

    val batches: StateFlow<List<Batch>> = history.observeAll().map(::group).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val consent = MutableStateFlow<ConsentRequest?>(null)

    /** 되돌리기가 진행 중(허용 창 대기 포함). 그동안 다른 되돌리기는 받지 않는다. */
    val busy = MutableStateFlow(false)

    /** 한 번 보여 주고 지우는 안내 문구. */
    val message = MutableStateFlow<String?>(null)

    private class Pending(val present: List<RenameRecord>, val all: List<RenameRecord>, val early: List<RenameOutcome>)

    private var pending: Pending? = null

    /** 항목 하나 또는 묶음 전체를 되돌린다. 아직 아무것도 바꾸지 않고, 시스템 허용 창을 요청한다. */
    fun undo(records: List<RenameRecord>) {
        val targets = records.filter { it.state == RecordState.RENAMED }
        if (busy.value || targets.isEmpty()) return
        busy.value = true
        workScope.launch {
            guarded {
                // 지워진 파일은 허용을 구할 대상이 아니다. 먼저 '파일 없음'으로 표시해 둔다.
                val (gone, present) = targets.partition { isGone(it.uri) }
                val early = executor.undo(gone)
                if (present.isEmpty()) {
                    finish(early, targets)
                } else {
                    pending = Pending(present, targets, early)
                    consent.value = ConsentRequest(present.map { it.uri }.distinct())
                }
            }
        }
    }

    fun onConsentShown() {
        consent.value = null
    }

    fun onConsentResult(granted: Boolean) {
        val p = pending ?: return
        pending = null
        consent.value = null
        if (!granted) {
            message.value = "허용하지 않아서 되돌리지 않았어요."
            busy.value = false
            return
        }
        workScope.launch {
            guarded { finish(p.early + executor.undo(p.present), p.all) }
        }
    }

    /** 기록만 지운다. 사진 파일은 건드리지 않는다. */
    fun clear() {
        viewModelScope.launch { history.clear() }
    }

    /**
     * 파일이 지워졌는지. 조회 자체가 실패하면(예: SD카드를 뺌) 지워졌다고 단정하지 않는다.
     * 그 한 장은 되돌릴 때 '실패'로 보고되고, 나머지는 그대로 진행된다.
     */
    private suspend fun isGone(uri: String): Boolean = try {
        media.find(uri) == null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun finish(outcomes: List<RenameOutcome>, records: List<RenameRecord>) {
        message.value = OutcomeText.undo(outcomes, records)
        busy.value = false
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pending = null
            message.value = e.messageKo()
            busy.value = false
        }
    }

    private fun group(records: List<RenameRecord>): List<Batch> =
        records.groupBy { it.batchId }
            .map { (id, list) -> Batch(id, list.minOf { it.renamedAt }, list.sortedBy { it.id }) }
            .sortedByDescending { it.id }
}
