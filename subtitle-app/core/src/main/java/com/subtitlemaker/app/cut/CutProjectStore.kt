package com.subtitlemaker.app.cut

import com.subtitlemaker.app.ui.ToolText
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 저장해 둔 편집 하나: 넣은 동영상, 조각, 보던 위치, 지울 구간 표시. */
@Serializable
data class CutProject(
    val id: Long,
    val title: String,
    val sources: List<CutSource>,
    val clips: List<CutClip>,
    val positionMs: Long = 0,
    val markStartMs: Long? = null,
    val markEndMs: Long? = null,
    val updatedAt: Long = 0,
    /** 자막(원본 동영상 시각). */
    val subtitles: List<CutSubtitle> = emptyList(),
    /** 자동 자막을 만드는 중인 받아쓰기 작업: 동영상 번호 → 작업 번호. */
    val subtitleJobs: Map<Int, Long> = emptyMap(),
    /** 화질 손보기. */
    val look: CutLook = CutLook(),
) {
    val totalMs: Long get() = CutTimeline.total(clips)

    /** "조각 2개 · 7초 · 동영상 1개". */
    val summary: String get() = "조각 ${clips.size}개 · ${ToolText.length(totalMs)} · 동영상 ${clips.map { it.source }.distinct().size}개"

    companion object {
        fun titleFrom(sources: List<CutSource>): String =
            sources.firstOrNull()?.name?.let { if ('.' in it) it.substringBeforeLast('.') else it }?.trim()?.ifEmpty { null } ?: "동영상 편집"
    }
}

/** 편집을 [dir]에 하나씩 JSON 파일로 둔다(쓰다 만 파일이 남지 않게 임시 파일로 쓴 뒤 바꾼다). */
class CutProjectStore(private val dir: File) {
    fun list(): List<CutProject> =
        dir.listFiles { f -> f.name.startsWith("cut-") && f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { read(it) }
            .sortedByDescending { it.updatedAt }

    fun load(id: Long): CutProject? = read(file(id))

    @Synchronized
    fun save(project: CutProject) {
        dir.mkdirs()
        val tmp = File(dir, "cut-${project.id}.json.tmp")
        tmp.writeText(JSON.encodeToString(CutProject.serializer(), project))
        val target = file(project.id)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun delete(id: Long) {
        file(id).delete()
    }

    private fun file(id: Long) = File(dir, "cut-$id.json")

    private fun read(f: File): CutProject? = try {
        if (f.isFile) JSON.decodeFromString(CutProject.serializer(), f.readText()) else null
    } catch (_: Exception) {
        null
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
