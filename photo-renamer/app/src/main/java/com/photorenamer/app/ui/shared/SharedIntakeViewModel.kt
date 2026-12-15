package com.photorenamer.app.ui.shared

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.media.Photo
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.share.SharedBatch
import com.photorenamer.app.share.SharedIntents
import com.photorenamer.app.share.SharedPhotoResolver
import com.photorenamer.app.ui.gallery.PreviewSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

sealed interface IntakeState {
    /**
     * 넘겨받은 [total]장 가운데 [count]장은, 보낸 앱이 읽을 권한을 함께 넘겨주지 않은 갤러리 사진이다.
     * 사용자가 직접 보낸 사진이 맞다고 할 때까지 아무 사진도 읽지 않는다.
     */
    data class Unvouched(val count: Int, val total: Int) : IntakeState

    /** 넘겨받은 사진의 원본을 찾는 중. */
    data class Checking(val done: Int, val total: Int) : IntakeState

    /** 고른 엔진의 API 키가 없다. 설정에서 넣고 돌아오면 이어진다. */
    data class NeedKey(val engine: Engine) : IntakeState

    /** 받을 수 있는 사진이 하나도 없다. */
    data object Empty : IntakeState

    /** 미리보기로 넘길 준비가 됐다. */
    class Ready(val session: PreviewSession) : IntakeState
}

/**
 * 다른 앱에서 넘겨받은 사진을 확인한다: 사진마다 갤러리의 원본을 찾고(없으면 사본으로 저장할 사진이 된다),
 * API 키가 있는지 본 뒤 미리보기에 넘길 묶음을 만든다. 여기서는 아무것도 바꾸거나 저장하지 않는다.
 */
class SharedIntakeViewModel(
    private val batch: SharedBatch,
    private val resolver: SharedPhotoResolver,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow<IntakeState>(IntakeState.Checking(0, batch.uris.size))
    val state: StateFlow<IntakeState> = _state.asStateFlow()

    private var started = false

    /** 사용자가 "직접 보낸 사진이 맞다"고 했는지. 물을 필요가 없는 묶음은 처음부터 true. */
    private var confirmed = batch.unvouched == 0

    /** 확인이 끝난 사진. 끝나기 전에는 null. */
    private var photos: List<Photo>? = null

    /** 이미지가 아니거나 열 수 없어서 받지 않은 수. */
    private var rejected = batch.unusable

    /** 확인을 시작한다. 사진 접근 권한을 물은 뒤에 부른다(권한이 있어야 원본을 찾을 수 있다). 여러 번 불러도 한 번만 한다. */
    fun start() {
        if (started) return
        if (!confirmed) {
            _state.value = IntakeState.Unvouched(batch.unvouched, batch.uris.size)
            return
        }
        started = true
        viewModelScope.launch {
            val found = LinkedHashMap<String, Photo>()
            batch.uris.forEachIndexed { i, uri ->
                val photo = try {
                    resolver.resolve(uri)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                // 두 주소가 같은 갤러리 사진으로 밝혀지면 한 번만 다룬다.
                if (photo == null) rejected++ else found.putIfAbsent(photo.uri, photo)
                _state.value = IntakeState.Checking(i + 1, batch.uris.size)
            }
            photos = found.values.toList()
            finish()
        }
    }

    /** [IntakeState.Unvouched]에서 사용자가 [계속]을 눌렀다. */
    fun confirm() {
        if (_state.value !is IntakeState.Unvouched) return
        confirmed = true
        _state.value = IntakeState.Checking(0, batch.uris.size)
        start()
    }

    /** 설정에 다녀왔을 때: API 키가 생겼으면 이어서 진행한다. */
    fun recheckKey() {
        if (_state.value is IntakeState.NeedKey) viewModelScope.launch { finish() }
    }

    private suspend fun finish() {
        val photos = photos ?: return
        if (photos.isEmpty()) {
            _state.value = IntakeState.Empty
            return
        }
        val config = settings.settings.first()
        _state.value = if (settings.apiKey(config.engine.keyType) == null) {
            IntakeState.NeedKey(config.engine)
        } else {
            IntakeState.Ready(PreviewSession(photos, config.rules, config.extraInstruction, notice(), config.titleRules))
        }
    }

    /** 받지 못한 사진이 있으면 미리보기에서 한 번 알려 줄 말. */
    private fun notice(): String? = buildList {
        if (batch.overLimit > 0) add("한 번에 ${SharedIntents.MAX}장까지 받을 수 있어서 앞의 ${SharedIntents.MAX}장만 받았어요.")
        if (rejected > 0) add("이미지가 아니거나 열 수 없는 ${rejected}개는 받지 않았어요.")
    }.joinToString(" ").ifEmpty { null }
}
