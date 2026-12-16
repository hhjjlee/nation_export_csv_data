package com.subtitlemaker.app.edit

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** 화면 비율 자르기(가운데를 남긴다). */
enum class CropRatio(val label: String, val w: Int, val h: Int) {
    ORIGINAL("원본", 0, 0),
    WIDE("16:9", 16, 9),
    TALL("9:16", 9, 16),
    SQUARE("1:1", 1, 1),
    CLASSIC("4:3", 4, 3),
    CLASSIC_TALL("3:4", 3, 4),
    ;

    /** 가로 ÷ 세로. [ORIGINAL]은 null. */
    val ratio: Float? get() = if (w == 0) null else w.toFloat() / h
}

/** 화면을 바꾸는 한 단계. [VideoEdit.steps]의 순서대로 적용한다. */
sealed interface EditStep {
    /** 시계 방향으로 [clockwiseDegrees]도(90·180·270). */
    data class Rotate(val clockwiseDegrees: Int) : EditStep
    data object FlipHorizontal : EditStep

    /** 가운데를 남기고 가로÷세로가 [ratio]가 되게 자른다. */
    data class Crop(val ratio: Float) : EditStep

    /** 짧은 변을 [px]로 줄인다. */
    data class ShortSide(val px: Int) : EditStep

    /** -1(검정) ~ 1(하양), 0이면 그대로. */
    data class Brightness(val amount: Float) : EditStep

    /** -1(회색) ~ 1(가장 강하게), 0이면 그대로. */
    data class Contrast(val amount: Float) : EditStep

    /** -100(색 없음) ~ 100, 0이면 그대로. */
    data class Saturation(val amount: Float) : EditStep
    data object Grayscale : EditStep

    /** 자막을 그린다(화면을 다 바꾼 뒤 맨 위에). */
    data object Subtitles : EditStep
}

/**
 * 동영상 편집 한 건: 구간·화면·속도·소리·화질·색·자막. 원본은 그대로 두고 이 설정대로 새 동영상을 만든다.
 *
 * [startMs]·[endMs]: 남길 구간(원본 시간, [endMs]가 null이면 끝까지). [rotation]: 시계 방향 0·90·180·270.
 * [shortSide]: 결과의 짧은 변(1080·720·480), null이면 그대로. [brightness]·[contrast]·[saturation]: -100~100.
 */
data class VideoEdit(
    val startMs: Long = 0,
    val endMs: Long? = null,
    val crop: CropRatio = CropRatio.ORIGINAL,
    val rotation: Int = 0,
    val flip: Boolean = false,
    val speed: Float = 1f,
    val mute: Boolean = false,
    val shortSide: Int? = null,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val grayscale: Boolean = false,
    val subtitles: Boolean = true,
) {
    /** 아무것도 바꾸지 않는다(자막도 넣지 않는다): 만들 필요가 없다. */
    fun isNoOp(): Boolean = this == NOTHING

    /** 구간을 자르는가. */
    val trimmed: Boolean get() = startMs > 0 || endMs != null

    /**
     * 값을 쓸 수 있는 범위로 맞춘다. [durationMs]가 0 이하면 영상 길이를, [videoWidth]·[videoHeight]가 0이면 영상 크기를
     * 모르는 것으로 본다. 영상 끝을 넘는 끝 시각은 "끝까지"로, 화면을 키우게 되는 해상도는 "그대로"로 바꾼다.
     */
    fun normalized(durationMs: Long, videoWidth: Int = 0, videoHeight: Int = 0): VideoEdit {
        var start = max(0, startMs)
        if (durationMs > 0) start = min(start, max(0, durationMs - MIN_LENGTH_MS))
        var end = endMs?.let { max(it, start + MIN_LENGTH_MS) }
        if (end != null && durationMs > 0 && end >= durationMs) end = null
        val turned = ((((rotation % 360) + 360) % 360 + 45) / 90 * 90) % 360
        val base = copy(
            startMs = start,
            endMs = end,
            rotation = turned,
            speed = speed.coerceIn(MIN_SPEED, MAX_SPEED),
            brightness = brightness.coerceIn(-100, 100),
            contrast = contrast.coerceIn(-100, 100),
            saturation = saturation.coerceIn(-100, 100),
        )
        val side = base.shortSide ?: return base
        if (videoWidth <= 0 || videoHeight <= 0) return base
        val (w, h) = base.copy(shortSide = null).resultSize(videoWidth, videoHeight)
        return if (side < min(w, h)) base else base.copy(shortSide = null)
    }

    /** 남길 구간의 시작을 [ms]로 옮긴다. 끝이 그보다 앞이 되면 영상 끝까지 남긴다. */
    fun withStart(ms: Long, durationMs: Long): VideoEdit =
        copy(startMs = ms, endMs = endMs?.takeIf { it >= ms + MIN_LENGTH_MS }).normalized(durationMs)

    /** 남길 구간의 끝을 [ms]로 옮긴다. 시작이 그보다 뒤가 되면 처음부터 남긴다. */
    fun withEnd(ms: Long, durationMs: Long): VideoEdit =
        copy(startMs = if (ms >= startMs + MIN_LENGTH_MS) startMs else 0, endMs = ms).normalized(durationMs)

    /** 짧은 변이 [px]를 넘지 않게 한다(코덱 문제로 안전한 설정으로 다시 만들 때). 정해 두지 않았으면 [px]로 줄인다. */
    fun withShortSideAtMost(px: Int): VideoEdit = copy(shortSide = min(shortSide ?: px, px))

    /**
     * 밝기·대비·채도·흑백을 한 번에 적용하는 색 행렬(4×5: 줄마다 R·G·B·A에 곱할 값과, 0~255 단위로 더할 값).
     * 편집 화면의 미리보기에 쓴다. 편집한 동영상과 같은 순서(밝기 → 대비 → 색)로 계산하지만 채도는 조금 다르게 보일 수 있다.
     */
    fun colorMatrix(): FloatArray {
        val b = brightness / 100f * BRIGHTNESS_RANGE
        val k = contrast / 100f * CONTRAST_RANGE
        // 대비가 0이면 편집한 동영상에서도 대비 처리를 아예 하지 않는다.
        val factor = if (contrast == 0) 1f else (1f + k) / (1.0001f - k)
        val offset = (factor * b + 0.5f * (1f - factor)) * 255f
        // 채도: 1이면 그대로, 0이면 밝기만 남는다(흑백).
        val sat = if (grayscale) 0f else 1f + saturation / 100f
        val out = FloatArray(20)
        for (row in 0..2) {
            for (col in 0..2) out[row * 5 + col] = factor * (LUMA[col] * (1f - sat) + if (row == col) sat else 0f)
            out[row * 5 + 4] = offset
        }
        out[18] = 1f
        return out
    }

    /** 결과 동영상의 길이. */
    fun outputDurationMs(durationMs: Long): Long =
        (((endMs ?: durationMs) - startMs).coerceAtLeast(0) / speed).roundToLong()

    /** 결과 동영상의 [outputMs]가 원본의 몇 ms인지(그 시각의 자막을 찾을 때). */
    fun sourceTimeMs(outputMs: Long): Long = startMs + (outputMs * speed).roundToLong()

    /** 화면 처리 순서: 돌리고 뒤집은 화면을 기준으로 비율을 자르고, 줄이고, 색을 바꾸고, 맨 위에 자막. */
    fun steps(): List<EditStep> = buildList {
        if (rotation != 0) add(EditStep.Rotate(rotation))
        if (flip) add(EditStep.FlipHorizontal)
        crop.ratio?.let { add(EditStep.Crop(it)) }
        shortSide?.let { add(EditStep.ShortSide(it)) }
        if (brightness != 0) add(EditStep.Brightness(brightness / 100f * BRIGHTNESS_RANGE))
        if (contrast != 0) add(EditStep.Contrast(contrast / 100f * CONTRAST_RANGE))
        if (grayscale) add(EditStep.Grayscale) else if (saturation != 0) add(EditStep.Saturation(saturation.toFloat()))
        if (subtitles) add(EditStep.Subtitles)
    }

    /** [videoWidth]×[videoHeight]인 영상을 이대로 편집한 결과의 크기(짝수로 맞춘다). 미리 알려 주는 값이라 1~2픽셀 다를 수 있다. */
    fun resultSize(videoWidth: Int, videoHeight: Int): Pair<Int, Int> {
        var w = videoWidth.toDouble()
        var h = videoHeight.toDouble()
        if (rotation % 180 != 0) w = h.also { h = w }
        if (crop != CropRatio.ORIGINAL) {
            // 가로가 더 길면 가로를, 세로가 더 길면 세로를 자른다.
            if (w * crop.h > h * crop.w) w = h * crop.w / crop.h else h = w * crop.h / crop.w
        }
        val side = shortSide
        val short = min(w, h)
        if (side != null && side < short) {
            w = w * side / short
            h = h * side / short
        }
        return even(w) to even(h)
    }

    /** 이 편집에서 고를 수 있는 해상도(짧은 변): 지금 결과보다 작은 것만. */
    fun resolutions(videoWidth: Int, videoHeight: Int): List<Int> {
        val (w, h) = copy(shortSide = null).resultSize(videoWidth, videoHeight)
        return RESOLUTIONS.filter { it < min(w, h) }
    }

    /** 무엇을 바꾸는지 한 줄로. */
    fun summary(): String = buildList {
        if (trimmed) add("구간 ${if (startMs > 0) clock(startMs) else "처음"}~${endMs?.let(::clock) ?: "끝"}")
        when (rotation) {
            90 -> add("오른쪽으로 90° 회전")
            180 -> add("180° 회전")
            270 -> add("왼쪽으로 90° 회전")
        }
        if (flip) add("좌우 뒤집기")
        if (crop != CropRatio.ORIGINAL) add("화면 ${crop.label}")
        if (speed != 1f) add(speedLabel(speed) + "배속")
        if (mute) add("소리 없음")
        shortSide?.let { add("${it}p") }
        if (brightness != 0) add("밝기 " + signed(brightness))
        if (contrast != 0) add("대비 " + signed(contrast))
        if (grayscale) add("흑백") else if (saturation != 0) add("채도 " + signed(saturation))
        if (subtitles) add("자막 넣기")
    }.ifEmpty { listOf("바꾼 것 없음") }.joinToString(" · ")

    /** "이름=값"을 ;로 이은 한 줄(대기열 파일에 남긴다). 띄어쓰기는 없다. */
    fun encode(): String = buildList {
        if (startMs != 0L) add("s=$startMs")
        endMs?.let { add("e=$it") }
        if (crop != CropRatio.ORIGINAL) add("c=${crop.name}")
        if (rotation != 0) add("r=$rotation")
        if (flip) add("f=1")
        if (speed != 1f) add("v=$speed")
        if (mute) add("m=1")
        shortSide?.let { add("h=$it") }
        if (brightness != 0) add("b=$brightness")
        if (contrast != 0) add("k=$contrast")
        if (saturation != 0) add("u=$saturation")
        if (grayscale) add("g=1")
        add("t=${if (subtitles) 1 else 0}")
    }.joinToString(";")

    companion object {
        const val MIN_LENGTH_MS = 500L
        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 4f
        val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
        val RESOLUTIONS = listOf(1080, 720, 480)

        /** 밝기·대비 100이 뜻하는 세기(끝까지 올리면 화면이 하얗게 날아가서 줄여 쓴다). */
        private const val BRIGHTNESS_RANGE = 0.5f
        private const val CONTRAST_RANGE = 0.8f
        private val NOTHING = VideoEdit(subtitles = false)

        /** 색을 밝기로 바꿀 때 R·G·B에 곱하는 값. */
        private val LUMA = floatArrayOf(0.2126f, 0.7152f, 0.0722f)

        /** 값이 없거나 망가진 칸은 기본값으로 둔다. */
        fun decode(text: String): VideoEdit {
            val m = text.split(';').mapNotNull { part ->
                val i = part.indexOf('=')
                if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
            }.toMap()
            val d = VideoEdit()
            return VideoEdit(
                startMs = m["s"]?.toLongOrNull() ?: d.startMs,
                endMs = m["e"]?.toLongOrNull(),
                crop = CropRatio.entries.firstOrNull { it.name == m["c"] } ?: d.crop,
                rotation = m["r"]?.toIntOrNull() ?: d.rotation,
                flip = m["f"] == "1",
                speed = m["v"]?.toFloatOrNull()?.takeIf { it > 0f } ?: d.speed,
                mute = m["m"] == "1",
                shortSide = m["h"]?.toIntOrNull()?.takeIf { it > 0 },
                brightness = m["b"]?.toIntOrNull() ?: d.brightness,
                contrast = m["k"]?.toIntOrNull() ?: d.contrast,
                saturation = m["u"]?.toIntOrNull() ?: d.saturation,
                grayscale = m["g"] == "1",
                subtitles = m["t"]?.let { it == "1" } ?: d.subtitles,
            )
        }

        /** 1.5 → "1.5", 2.0 → "2". */
        fun speedLabel(speed: Float): String =
            if (speed % 1f == 0f) speed.toInt().toString() else speed.toString().trimEnd('0')

        private fun signed(v: Int) = if (v > 0) "+$v" else v.toString()

        private fun even(v: Double): Int = ((v / 2).roundToInt() * 2).coerceAtLeast(2)

        private fun clock(ms: Long): String {
            val total = ms.coerceAtLeast(0) / 1000
            val h = total / 3600
            val m = total % 3600 / 60
            val s = total % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        }
    }
}
