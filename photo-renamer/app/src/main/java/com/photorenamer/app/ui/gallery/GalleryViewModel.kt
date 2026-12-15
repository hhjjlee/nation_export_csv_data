package com.photorenamer.app.ui.gallery

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.media.MediaGateway
import com.photorenamer.app.media.Photo
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.rename.messageKo
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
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
) {
    /** 지금 격자에 보이는 사진. */
    val visible: List<Photo> = if (album == null) photos else photos.filter { it.folderKey == album }
}

/** 미리보기에 넘길 것: 고른 사진과, 그 시점의 이름 규칙. */
class PreviewSession(val photos: List<Photo>, val rules: NameRules, val extraInstruction: String)

sealed interface Prepared {
    data object Empty : Prepared

    /** 고른 엔진의 API 키가 없다. */
    data class NeedKey(val engine: Engine) : Prepared

    data class Ready(val session: PreviewSession) : Prepared
}

class GalleryViewModel(private val media: MediaGateway, private val settings: SettingsRepository) : ViewModel() {
    private val _state = MutableStateFlow(GalleryState())
    val state: StateFlow<GalleryState> = _state.asStateFlow()

    /** 지금 고른 엔진. 사진이 어디로 전송되는지 알려 주는 데 쓴다. */
    val engine: StateFlow<Engine> = settings.settings.map { it.engine }.stateIn(viewModelScope, SharingStarted.Eagerly, Engine.GEMINI)

    /** 한 번 보여 주고 지우는 안내 문구. */
    val message = MutableStateFlow<String?>(null)

    private var loading: Job? = null

    /** 갤러리를 다시 읽는다. 화면에 돌아올 때마다 불러서 바뀐 이름을 반영한다. */
    fun refresh() {
        loading?.cancel()
        loading = viewModelScope.launch {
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
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false) }
                message.value = "사진을 불러오지 못했어요. ${e.messageKo()}"
            }
        }
    }

    fun showAlbum(folderKey: String?) = _state.update { it.copy(album = folderKey) }

    fun toggle(uri: String) {
        val s = _state.value
        when {
            uri in s.selected -> _state.update { it.copy(selected = it.selected - uri) }
            s.selected.size >= MAX_SELECTION -> message.value = "한 번에 ${MAX_SELECTION}장까지 고를 수 있어요."
            else -> _state.update { it.copy(selected = it.selected + uri) }
        }
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    /** [이름 짓기]를 눌렀을 때: 고른 사진과 설정을 미리보기에 넘길 수 있게 묶는다. */
    suspend fun prepare(): Prepared {
        val s = _state.value
        val photos = s.photos.filter { it.uri in s.selected }
        if (photos.isEmpty()) return Prepared.Empty
        val config = settings.settings.first()
        if (settings.apiKey(config.engine.keyType) == null) return Prepared.NeedKey(config.engine)
        return Prepared.Ready(PreviewSession(photos, config.rules, config.extraInstruction))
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
    }
}
