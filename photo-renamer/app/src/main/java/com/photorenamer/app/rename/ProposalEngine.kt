package com.photorenamer.app.rename

import com.photorenamer.app.ai.PhotoNamer
import com.photorenamer.app.media.ImageSource
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.model.TokenUsage
import com.photorenamer.app.naming.FileNames
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.naming.RenamePlanner
import com.photorenamer.app.naming.RenameRequest
import com.photorenamer.app.net.ApiError
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

enum class ItemStatus { WAITING, ANALYZING, READY, FAILED }

/** 미리보기의 한 줄. */
data class ProposalItem(
    val photo: Photo,
    val status: ItemStatus = ItemStatus.WAITING,
    /** 확장자를 뺀 새 이름. 사용자가 고칠 수 있다. */
    val base: String = "",
    /** 이름 바꾸기에 포함할지. */
    val included: Boolean = false,
    /** 실패했을 때 보여 줄 사유. */
    val error: String? = null,
    /** 사용자가 이름을 직접 고쳤는지. 고친 이름은 AI의 답이 덮어쓰지 않는다. */
    val edited: Boolean = false,
    /** [base]를 만들 때 쓴 AI의 제목. AI의 답이 [base]에 쓰이지 않았으면(실패했거나 사용자가 먼저 적었으면) null. */
    val aiTitle: String? = null,
    /** 앱이 [base]에 붙인 날짜 글자. 날짜를 붙이지 않는 이름 모양이면 빈 글. */
    val dateText: String = "",
) {
    /** 점을 포함한 원래 확장자. 절대 바꾸지 않는다. */
    val ext: String get() = FileNames.split(photo.name).second
}

data class PreviewState(
    val items: List<ProposalItem> = emptyList(),
    val usage: TokenUsage = TokenUsage.ZERO,
    /** API 키가 틀려서 남은 요청을 멈췄는지. */
    val authFailed: Boolean = false,
    /** 사진 주소 → 확장자를 포함한 최종 이름. 포함된 항목 가운데 실제로 이름이 바뀔 것만 들어 있다. */
    val finalNames: Map<String, String> = emptyMap(),
) {
    val analyzing: Boolean get() = items.any { it.status == ItemStatus.WAITING || it.status == ItemStatus.ANALYZING }
    val done: Int get() = items.count { it.status == ItemStatus.READY || it.status == ItemStatus.FAILED }

    /** 확인을 누르면 사본으로 저장될 사진 수. */
    val copyCount: Int get() = items.count { it.photo.copy && it.photo.uri in finalNames }

    /** 확인을 누르면 이름이 바뀔 사진 수. */
    val renameCount: Int get() = finalNames.size - copyCount

    /** 갤러리에 원본이 없는 사진 수. 뺐는지와는 상관없다. */
    val copyItems: Int get() = items.count { it.photo.copy }
}

/**
 * 실제로 바꿀 이름 한 건. [oldName]은 미리보기에 보였던 이름이다.
 * [copy]가 true면 이름을 바꾸지 않고, [uri]의 내용을 [newName]이라는 새 사진으로 저장한다.
 */
data class PlannedRename(val uri: String, val oldName: String, val newName: String, val copy: Boolean = false)

/**
 * 선택한 사진들의 새 이름을 제안한다. 사진 한 장당 AI 요청 한 번이며 몇 장씩 동시에 보낸다.
 * AI는 제목만 짓고, 날짜·확장자·중복 번호는 [FileNames]와 [RenamePlanner]의 규칙으로 붙인다.
 */
class ProposalEngine(
    private val namer: PhotoNamer,
    private val images: ImageSource,
    private val media: MediaGateway,
    private val rules: NameRules,
    private val extraInstruction: String,
    private val zone: ZoneId,
    private val today: () -> LocalDate = { LocalDate.now(zone) },
    concurrency: Int = DEFAULT_CONCURRENCY,
    /** 사용자가 저장해 둔 이름 규칙. 사진마다 AI에게 함께 전달한다. */
    private val titleRules: List<String> = emptyList(),
) {
    private val permits = Semaphore(concurrency)
    private val _state = MutableStateFlow(PreviewState())
    val state: StateFlow<PreviewState> = _state.asStateFlow()

    @Volatile
    private var folderNames: Map<String, Set<String>> = emptyMap()

    /** 모든 사진의 분석이 끝나면(성공이든 실패든) 돌아온다. 취소하면 진행 중인 요청도 끊긴다. */
    suspend fun analyze(photos: List<Photo>) {
        _state.value = PreviewState(items = photos.map { ProposalItem(it) })
        folderNames = photos.map { it.folderKey }.distinct().associateWith { key ->
            try {
                media.namesInFolder(key)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptySet()
            }
        }
        coroutineScope {
            photos.forEach { p -> launch { permits.withPermit { analyzeOne(p.uri, force = false) } } }
        }
    }

    /** 실패한 항목 하나를 다시 분석한다. 실패 상태가 아니면 아무것도 하지 않는다. */
    suspend fun retry(uri: String) {
        if (claimFailed(setOf(uri)).isEmpty()) return
        permits.withPermit { analyzeOne(uri, force = true) }
    }

    /** 실패한 항목을 모두 다시 분석한다. */
    suspend fun retryFailed() {
        val keyWasWrong = _state.value.authFailed
        val uris = claimFailed(null)
        if (uris.isEmpty()) return
        var rest = uris
        if (keyWasWrong) {
            // 키가 틀렸던 경우에는 한 장으로 먼저 확인한다. 여전히 틀리면 나머지는 보내지 않고 실패로 돌린다.
            permits.withPermit { analyzeOne(uris.first(), force = true) }
            rest = uris.drop(1)
        }
        coroutineScope {
            rest.forEach { uri -> launch { permits.withPermit { analyzeOne(uri, force = false) } } }
        }
    }

    /** 실패한 항목([only]가 있으면 그 안에서만)을 "대기 중"으로 바꾸고 그 주소들을 돌려준다. 두 번 눌러도 한 번만 잡힌다. */
    private fun claimFailed(only: Set<String>?): List<String> {
        var claimed = emptyList<String>()
        _state.update { s ->
            claimed = s.items.filter { it.status == ItemStatus.FAILED && (only == null || it.photo.uri in only) }.map { it.photo.uri }
            val set = claimed.toSet()
            s.copy(items = s.items.map { if (it.photo.uri in set) it.copy(status = ItemStatus.WAITING, error = null) else it })
        }
        return claimed
    }

    private suspend fun analyzeOne(uri: String, force: Boolean) {
        val photo = _state.value.items.firstOrNull { it.photo.uri == uri }?.photo ?: return
        if (_state.value.authFailed && !force) {
            change(uri) { it.copy(status = ItemStatus.FAILED, error = AUTH_MESSAGE) }
            return
        }
        change(uri) { it.copy(status = ItemStatus.ANALYZING, error = null) }
        try {
            val result = namer.suggest(images.load(uri), extraInstruction, titleRules)
            val fileDate = FileNames.fileDate(photo.takenMs, photo.modifiedSec, photo.addedSec, zone)
            val date = FileNames.pickDate(rules.dateSource, result.suggestion.contentDate, fileDate, today())
            val title = result.suggestion.title
            val base = FileNames.compose(title, date, rules.pattern, rules.dateStyle)
            val dateText = if (rules.pattern == NamePattern.TITLE_ONLY) "" else FileNames.dateText(date, rules.dateStyle)
            _state.update { s ->
                s.copy(usage = s.usage + result.usage, authFailed = s.authFailed && !force)
                    .withItem(uri) {
                        if (it.edited) it.copy(status = ItemStatus.READY, error = null)
                        else it.copy(status = ItemStatus.READY, base = base, included = true, error = null, aiTitle = title, dateText = dateText)
                    }
                    .recomputed()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { s ->
                s.copy(authFailed = s.authFailed || e is ApiError.Auth)
                    .withItem(uri) { it.copy(status = ItemStatus.FAILED, error = e.messageKo(), included = it.edited && it.included) }
                    .recomputed()
            }
        }
    }

    /** 사용자가 이름을 고쳤다. 무언가 적혀 있으면 포함하고, 비우면 뺀다. */
    fun edit(uri: String, text: String) = change(uri) { it.copy(base = text, edited = true, included = text.isNotBlank()) }

    /** 포함 여부를 바꾼다. 이름이 비어 있는 항목은 포함할 수 없다. */
    fun setIncluded(uri: String, included: Boolean) = change(uri) { it.copy(included = included && it.base.isNotBlank()) }

    /** 지금 미리보기대로 실제로 바꿀 목록. */
    fun plans(): List<PlannedRename> {
        val s = _state.value
        return s.items.mapNotNull { item ->
            s.finalNames[item.photo.uri]?.let { PlannedRename(item.photo.uri, item.photo.name, it, copy = item.photo.copy) }
        }
    }

    private fun change(uri: String, f: (ProposalItem) -> ProposalItem) = _state.update { it.withItem(uri, f).recomputed() }

    private fun PreviewState.withItem(uri: String, f: (ProposalItem) -> ProposalItem) =
        copy(items = items.map { if (it.photo.uri == uri) f(it) else it })

    private fun PreviewState.recomputed(): PreviewState {
        val requests = items.filter { it.included && it.base.isNotBlank() }
            .map { RenameRequest(it.photo.uri, it.photo.name, it.photo.folderKey, it.base, copy = it.photo.copy) }
        return copy(finalNames = RenamePlanner.plan(requests, folderNames))
    }

    companion object {
        const val DEFAULT_CONCURRENCY = 3
    }
}
