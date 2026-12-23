package com.subtitlemaker.app.cut

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 편집기에 넣은 동영상 하나. [width]·[height]는 화면에 보이는 방향 그대로(회전 반영).
 * [sizeBytes]·[modifiedAt]·[takenAt](찍은 때)은 정렬에 쓴다. 모르면 0.
 */
@Serializable
data class CutSource(
    val uri: String,
    val name: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long = 0,
    val modifiedAt: Long = 0,
    val takenAt: Long = 0,
)

/** 결과에 들어갈 조각: [source]번 동영상의 [startMs]~[endMs]. */
@Serializable
data class CutClip(val source: Int, val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

/**
 * 결과 동영상의 화질 손보기. 밝기·대비·채도는 -100~100(0이면 그대로), 선명도는 0~100.
 * [upscale]: 짧은 쪽을 이 크기로 키운다(1080·1440·2160). null이면 원래 크기.
 */
@Serializable
data class CutLook(
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val sharpness: Int = 0,
    val upscale: Int? = null,
) {
    val hasColor: Boolean get() = brightness != 0 || contrast != 0 || saturation != 0 || sharpness != 0
    val isDefault: Boolean get() = !hasColor && upscale == null

    fun clamped() = copy(
        brightness = brightness.coerceIn(-100, 100),
        contrast = contrast.coerceIn(-100, 100),
        saturation = saturation.coerceIn(-100, 100),
        sharpness = sharpness.coerceIn(0, 100),
    )

    /** 효과에 넘길 값: 밝기 -0.5~0.5, 대비 -0.8~0.8, 채도 -100~100, 선명도 0~1.5. */
    val brightnessValue: Float get() = brightness / 200f
    val contrastValue: Float get() = contrast / 125f
    val saturationValue: Float get() = saturation.toFloat()
    val sharpenAmount: Float get() = sharpness / 100f * 1.5f

    /** "밝기 +20 · 선명도 30 · 2160p로 키움". 바꾼 것이 없으면 빈 글. */
    fun summary(): String = listOfNotNull(
        signed("밝기", brightness),
        signed("대비", contrast),
        signed("채도", saturation),
        if (sharpness != 0) "선명도 $sharpness" else null,
        upscale?.let { "${it}p로 키움" },
    ).joinToString(" · ")

    private fun signed(label: String, v: Int) = if (v == 0) null else "$label ${if (v > 0) "+" else ""}$v"
}

/** 저장 방법: 조각을 모두 이어서 한 편으로, 또는 조각마다 따로. */
enum class CutSave { JOIN, EACH }

/** 백그라운드에서 만들 편집 한 건. [name]: 파일 이름의 바탕(첫 동영상 이름). */
@Serializable
data class CutJob(
    val sources: List<CutSource>,
    val clips: List<CutClip>,
    val save: CutSave,
    val name: String,
    /** 결과에 입힐 자막(원본 동영상 시각). 비어 있으면 자막 없이. */
    val subtitles: List<CutSubtitle> = emptyList(),
    /** 직접 정한 파일 이름(확장자 없이). null이면 규칙대로 "CUT_첫동영상이름". */
    val customName: String? = null,
    /** 화질 손보기(밝기·대비·채도·선명도·키우기). */
    val look: CutLook = CutLook(),
) {
    fun encode(): String = JSON.encodeToString(serializer(), this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }
        fun decode(text: String): CutJob = JSON.decodeFromString(serializer(), text)
    }
}

/**
 * 조각 목록 다루기. 시간은 모두 "결과 동영상 위의 시각"(조각을 이어 놓았을 때)으로 받는다.
 * 목록을 바꾸지 않고 새 목록을 돌려준다(되돌리기를 쉽게).
 */
object CutTimeline {
    /** 이보다 짧은 조각은 만들지 않는다. */
    const val MIN_CLIP_MS = 100L

    data class Spot(val index: Int, val offsetMs: Long)

    fun initial(sources: List<CutSource>): List<CutClip> =
        sources.mapIndexedNotNull { i, s -> if (s.durationMs > 0) CutClip(i, 0, s.durationMs) else null }

    /** [source]번 동영상을 통째로 뒤에 붙인다. */
    fun append(clips: List<CutClip>, source: Int, durationMs: Long): List<CutClip> =
        if (durationMs > 0) clips + CutClip(source, 0, durationMs) else clips

    fun total(clips: List<CutClip>): Long = clips.sumOf { it.lengthMs }

    fun startOf(clips: List<CutClip>, index: Int): Long = clips.take(index).sumOf { it.lengthMs }

    /** [globalMs]가 들어 있는 조각과 그 안의 위치. 조각 경계는 뒤 조각의 처음으로 본다. 범위를 넘으면 끝에 붙인다. */
    fun locate(clips: List<CutClip>, globalMs: Long): Spot? {
        if (clips.isEmpty()) return null
        var start = 0L
        val t = globalMs.coerceAtLeast(0)
        clips.forEachIndexed { i, c ->
            if (t < start + c.lengthMs) return Spot(i, t - start)
            start += c.lengthMs
        }
        return Spot(clips.lastIndex, clips.last().lengthMs)
    }

    /** [globalMs]에서 조각을 둘로 나눈다. 조각 끝에서 [MIN_CLIP_MS]보다 가까우면 그대로. */
    fun split(clips: List<CutClip>, globalMs: Long): List<CutClip> {
        val spot = locate(clips, globalMs) ?: return clips
        val c = clips[spot.index]
        if (spot.offsetMs < MIN_CLIP_MS || spot.offsetMs > c.lengthMs - MIN_CLIP_MS) return clips
        val at = c.startMs + spot.offsetMs
        return clips.toMutableList().apply {
            this[spot.index] = c.copy(endMs = at)
            add(spot.index + 1, c.copy(startMs = at))
        }
    }

    /** [fromMs]~[toMs] 구간을 지운다(여러 조각에 걸쳐도 된다). 지우고 남은 아주 짧은 자투리는 버린다. */
    fun removeRange(clips: List<CutClip>, fromMs: Long, toMs: Long): List<CutClip> {
        val from = minOf(fromMs, toMs).coerceAtLeast(0)
        val to = maxOf(fromMs, toMs)
        if (to - from < MIN_CLIP_MS) return clips
        val out = mutableListOf<CutClip>()
        var gs = 0L
        for (c in clips) {
            val ge = gs + c.lengthMs
            if (ge <= from || gs >= to) {
                out += c
            } else {
                if (from > gs) c.copy(endMs = c.startMs + (from - gs)).takeIf { it.lengthMs >= MIN_CLIP_MS }?.let(out::add)
                if (to < ge) c.copy(startMs = c.startMs + (to - gs)).takeIf { it.lengthMs >= MIN_CLIP_MS }?.let(out::add)
            }
            gs = ge
        }
        return out
    }

    fun remove(clips: List<CutClip>, index: Int): List<CutClip> =
        if (index !in clips.indices) clips else clips.toMutableList().apply { removeAt(index) }

    fun move(clips: List<CutClip>, from: Int, to: Int): List<CutClip> {
        if (from !in clips.indices || to !in clips.indices || from == to) return clips
        return clips.toMutableList().apply { add(to, removeAt(from)) }
    }
}

/** 결과 동영상의 화면 크기: 첫 조각의 동영상 크기(다른 크기는 그 안에 맞추고 남는 곳은 검은 띠). */
object CutOutput {
    const val MAX_LONG_SIDE = 3840
    const val SAFE_SHORT_SIDE = 720

    /** [look]에 키우기가 있으면 짧은 쪽을 그 크기로(줄이지는 않는다). [safe](다시 만들 때)에서는 키우지 않는다. */
    fun size(sources: List<CutSource>, clips: List<CutClip>, safe: Boolean = false, look: CutLook = CutLook()): Pair<Int, Int> {
        val first = clips.firstOrNull()?.let { sources.getOrNull(it.source) }
        var w = first?.width?.toDouble() ?: 0.0
        var h = first?.height?.toDouble() ?: 0.0
        if (w <= 0 || h <= 0) {
            w = 1280.0
            h = 720.0
        }
        val long = maxOf(w, h)
        if (long > MAX_LONG_SIDE) {
            val k = MAX_LONG_SIDE / long
            w *= k
            h *= k
        }
        val short = minOf(w, h)
        if (safe && short > SAFE_SHORT_SIDE) {
            val k = SAFE_SHORT_SIDE / short
            w *= k
            h *= k
        }
        val up = look.upscale
        if (!safe && up != null && minOf(w, h) < up) {
            var k = up / minOf(w, h)
            if (maxOf(w, h) * k > MAX_LONG_SIDE) k = MAX_LONG_SIDE / maxOf(w, h)
            w *= k
            h *= k
        }
        return even(w) to even(h)
    }

    private fun even(v: Double): Int = (Math.round(v).toInt() / 2 * 2).coerceAtLeast(2)
}
