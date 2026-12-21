package com.subtitlemaker.app.convert

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** VIDEO: 다른 동영상 형식, AUDIO: 소리만, UPSCALE: 선명하게 키우기, PLAYABLE: 앱 안에서 볼 재생용 MP4(작업의 동영상). */
enum class ConvertKind { VIDEO, AUDIO, UPSCALE, PLAYABLE }

/** 도구 화면이나 작업에서 맡긴 변환 하나. [input]: 읽을 곳(content:// 또는 file://), [name]: 그 파일 이름. */
@Serializable
data class ConvertTask(
    val id: Long,
    val kind: ConvertKind,
    val input: String,
    val name: String,
    val container: VideoContainer? = null,
    val audio: AudioFormat? = null,
    val fast: Boolean = true,
    val upscale: Int? = null,
    val jobId: Long? = null,
) {
    fun outputName(): String {
        val dot = name.lastIndexOf('.')
        val base = (if (dot > 0) name.substring(0, dot) else name).replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifEmpty { "video" }
        val oldExt = if (dot > 0) name.substring(dot + 1).lowercase() else ""
        return when (kind) {
            ConvertKind.AUDIO -> "$base.${(audio ?: AudioFormat.MP3).ext}"
            ConvertKind.UPSCALE -> "${base}_${upscale ?: 1080}p.${(container ?: VideoContainer.MP4).ext}"
            else -> {
                val ext = (container ?: VideoContainer.MP4).ext
                if (ext == oldExt) "${base}_변환.$ext" else "$base.$ext"
            }
        }
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun decode(text: String): ConvertTask = json.decodeFromString(serializer(), text)
    }
}
