package com.photorenamer.app.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.rename.messageKo
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 앨범 필터 한 칸. 같은 이름의 폴더가 여러 곳에 있을 수 있어 [folderKey]로 구분한다. */
data class Album(val folderKey: String, val name: String, val count: Int)

data class GalleryState(
    val loading: Boolean = true,
    /** 볼 수 있는 모든 사진, 최신순. */
    val photos: List<Photo> = emptyList(),
    val albums: List<Album> = emptyList(),
    /** 보고 있는 앨범. null이면 전체. */
    val album: String? = null,
    val selected: Set<String> = emptySet(),
    /** 범위 선택 중이면 그 진행 상태. 아니면 null. */
    val range: RangePick? = null,
) {
    /** 지금 격자에 보이는 사진. */
    val visible: List<Photo> = if (album == null) photos else photos.filter { it.folderKey == album }

    /**
     * 묶음([uris])을 눌렀을 때 선택을 풀 차례인지.
     * 모두 골라져 있거나, 상한이 차서 더 고를 수 없는데 그 가운데 일부가 골라져 있을 때다.
     */
    fun isGroupSelected(uris: Collection<String>): Boolean =
        uris.isNotEmpty() &&
            (uris.all { it in selected } || (selected.size >= GalleryViewModel.MAX_SELECTION && uris.any { it in selected }))
}

/** 범위 선택: 시작 사진과 끝 사진을 차례로 누른다. [start]는 먼저 누른 사진이고, 아직 누르지 않았으면 null. */
data class RangePick(val start: String? = null)

/**
 * 미리보기에 넘길 것: 고른(또는 넘겨받은) 사진과, 그 시점의 이름 규칙.
 * [notice]는 미리보기가 열릴 때 한 번 알려 줄 말(넘겨받으면서 빠진 사진이 있을 때 등)이다.
 */
class PreviewSession(
    val photos: List<Photo>,
    val rules: NameRules,
    val extraInstruction: String,
    val notice: String? = null,
    /** 사용자가 저장해 둔 이름 규칙. */
    val titleRules: List<String> = emptyList(),
)

sealed interface Prepared {
    data object Empty : Prepared

    /** 고른 엔진의 API 키가 없다. */
    data class NeedKey(val engine: Engine) : Prepared

    data class Ready(val session: PreviewSession) : Prepared
}

class GalleryViewModel(private val media: MediaGateway, private val settings: SettingsSource) : ViewModel() {
    private val _state = MutableStateFlow(GalleryState())
    val state: StateFlow<GalleryState> = _state.asStateFlow()

    /** 지금 고른 엔진. 사진이 어디로 전송되는지 알려 주는 데 쓴다. */
    val engine: StateFlow<Engine> = settings.settings.map { it.engine }.stateIn(viewModelScope, SharingStarted.Eagerly, Engine.GEMINI)

    /** 한 번 보여 주고 지우는 안내 문구. */
    val message = MutableStateFlow<String?>(null)

    private var loading: Job? = null

    /** 갤러리를 다시 읽는다. 화면에 돌아올 때마다 불러서 바뀐 이름을 반영한다. 돌려주는 것으로 다 읽기를 기다릴 수 있다. */
    fun refresh(): Job {
        loading?.cancel()
        return viewModelScope.launch {
            try {
                val photos = media.listPhotos()
                val albums = albumsOf(photos)
                val present = photos.mapTo(HashSet()) { it.uri }
                _state.update { s ->
                    s.copy(
                        loading = false,
                        photos = photos,
                        albums = albums,
                        album = s.album?.takeIf { key -> albums.any { it.folderKey == key } },
                        selected = s.selected.filterTo(LinkedHashSet()) { it in present },
                        range = s.range?.let { r -> RangePick(r.start?.takeIf { it in present }) },
                    )
                }
                drag?.let { d -> d.before = d.before.filterTo(LinkedHashSet()) { it in present } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 앞서 보던 목록을 그대로 두면 다른 폴더의 사진이 새 제목 아래 남는다. 비우고 안내만 남긴다.
                drag = null
                _state.update {
                    it.copy(loading = false, photos = emptyList(), albums = emptyList(), album = null, selected = LinkedHashSet(), range = null)
                }
                message.value = "사진을 불러오지 못했어요. ${e.messageKo()}"
            }
        }.also { loading = it }
    }

    fun showAlbum(folderKey: String?) {
        drag = null
        // 범위 선택의 시작 사진은 보이는 앨범 안에서 다시 고르게 한다.
        _state.update { s -> s.copy(album = folderKey, range = s.range?.let { RangePick() }) }
    }

    /** 사진을 눌렀을 때. 범위 선택 중이면 시작·끝 사진으로 받고, 아니면 한 장을 고르거나 푼다. */
    fun tap(uri: String) {
        val s = _state.value
        val range = s.range
        if (range == null) {
            toggle(uri)
            return
        }
        val order = s.visible.map { it.uri }
        val to = order.indexOf(uri)
        if (to < 0) return
        val from = range.start?.let(order::indexOf) ?: -1
        if (from < 0) {
            _state.update { it.copy(range = RangePick(uri)) }
            return
        }
        val left = select(span(order, from, to), s.selected)
        _state.update { it.copy(range = null) }
        if (left) message.value = limitMessage(s.selected)
    }

    fun toggle(uri: String) {
        val s = _state.value
        when {
            uri in s.selected -> _state.update { it.copy(selected = it.selected - uri) }
            s.selected.size >= MAX_SELECTION -> message.value = LIMIT
            else -> _state.update { it.copy(selected = it.selected + uri) }
        }
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    // ── 여러 장 한 번에 선택 ───────────────────────────────────

    /** 지금 보이는 앨범의 사진을 모두 고른다. 이미 그렇다면 그 사진들의 선택을 푼다. */
    fun toggleAll() = toggleGroup(_state.value.visible.map { it.uri })

    /** 한 묶음(예: 같은 날의 사진)을 모두 고른다. 이미 그렇다면 그 묶음의 선택을 푼다. 보이지 않는 사진은 무시한다. */
    fun toggleGroup(uris: Collection<String>) {
        val s = _state.value
        val wanted = uris.toSet()
        // 상한에 걸리면 화면에 보이는 순서로 앞의 것부터 고른다.
        val group = s.visible.map { it.uri }.filter { it in wanted }
        if (group.isEmpty()) return
        if (s.isGroupSelected(group)) {
            _state.update { it.copy(selected = it.selected - group.toSet()) }
            return
        }
        if (select(group, s.selected)) message.value = limitMessage(s.selected)
    }

    /** 범위 선택을 시작한다. 이어서 [tap]으로 시작 사진과 끝 사진을 받는다. */
    fun startRange() = _state.update { it.copy(range = RangePick()) }

    fun cancelRange() = _state.update { it.copy(range = null) }

    /** 사진을 길게 눌러 끌기 시작했다. */
    fun dragStart(uri: String) {
        val s = _state.value
        if (s.visible.none { it.uri == uri }) return
        drag = Drag(anchor = uri, before = s.selected)
        dragTo(uri)
    }

    /** 끌고 있는 손가락이 [uri] 위에 있다. 처음 누른 사진부터 여기까지를 고르고, 범위에서 빠진 사진은 끌기 전 상태로 되돌린다. */
    fun dragTo(uri: String) {
        val d = drag ?: return
        if (uri == d.last) return
        val order = _state.value.visible.map { it.uri }
        val from = order.indexOf(d.anchor)
        val to = order.indexOf(uri)
        if (from < 0 || to < 0) return
        d.last = uri
        val left = select(span(order, from, to), d.before)
        if (left && !d.told) {
            d.told = true
            message.value = limitMessage(d.before)
        }
    }

    fun dragEnd() {
        drag = null
    }

    /** 끌어서 고르는 중의 상태. [before]는 끌기 전에 골라져 있던 사진이다. */
    private class Drag(val anchor: String, var before: Set<String>, var last: String? = null, var told: Boolean = false)

    private var drag: Drag? = null

    /**
     * [base]에 [candidates]를 순서대로 더해 고른 사진으로 삼는다. 상한에 닿으면 거기서 멈춘다.
     * @return 상한 때문에 고르지 못한 사진이 있으면 true.
     */
    private fun select(candidates: List<String>, base: Set<String>): Boolean {
        val picked = LinkedHashSet(base)
        var left = false
        for (uri in candidates) {
            if (uri in picked) continue
            if (picked.size >= MAX_SELECTION) {
                left = true
                break
            }
            picked += uri
        }
        _state.update { it.copy(selected = picked) }
        return left
    }

    /** 상한 때문에 다 고르지 못했을 때의 안내. [base]는 고르기 전에 골라져 있던 사진이다. */
    private fun limitMessage(base: Set<String>) = if (base.size >= MAX_SELECTION) LIMIT else LIMIT_PARTLY

    /** [이름 짓기]를 눌렀을 때: 고른 사진과 설정을 미리보기에 넘길 수 있게 묶는다. */
    suspend fun prepare(): Prepared {
        val s = _state.value
        val photos = s.photos.filter { it.uri in s.selected }
        if (photos.isEmpty()) return Prepared.Empty
        val config = settings.settings.first()
        if (settings.apiKey(config.engine.keyType) == null) return Prepared.NeedKey(config.engine)
        return Prepared.Ready(PreviewSession(photos, config.rules, config.extraInstruction, titleRules = config.titleRules))
    }

    /** 앨범 목록. 최근 사진이 있는 앨범이 앞에 온다. */
    private fun albumsOf(photos: List<Photo>): List<Album> {
        val byFolder = LinkedHashMap<String, Album>()
        for (p in photos) {
            val a = byFolder[p.folderKey]
            byFolder[p.folderKey] = if (a == null) Album(p.folderKey, p.albumName, 1) else a.copy(count = a.count + 1)
        }
        return byFolder.values.toList()
    }

    companion object {
        /** 실수로 수천 장을 보내 요금·시간이 드는 것을 막는 상한. */
        const val MAX_SELECTION = 100

        private const val LIMIT = "한 번에 ${MAX_SELECTION}장까지 고를 수 있어요."
        private const val LIMIT_PARTLY = "한 번에 ${MAX_SELECTION}장까지 고를 수 있어서, 순서대로 ${MAX_SELECTION}장까지만 골랐어요."
    }
}
