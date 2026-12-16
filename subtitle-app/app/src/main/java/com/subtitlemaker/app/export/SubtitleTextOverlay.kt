@file:OptIn(UnstableApi::class)

package com.subtitlemaker.app.export

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.AlignmentSpan
import android.text.style.ReplacementSpan
import androidx.annotation.OptIn
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLayout
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.SubtitleStyle
import com.subtitlemaker.app.model.displayText

/** 자막을 [style]의 크기·위치·글꼴·배경·테두리로 영상에 그린다. 계산은 편집 화면 미리보기와 같은 [SubtitleLayout]. */
class SubtitleTextOverlay(
    segments: List<Segment>,
    private val mode: SubtitleMode,
    private val style: SubtitleStyle,
    private val typeface: Typeface?,
) : TextOverlay() {
    private val sorted = segments.sortedBy { it.startMs }
    internal var textSizePx = 48
        private set
    private var maxChars = 24
    internal val backgroundAnchorY = SubtitleLayout.backgroundAnchorY(style)
    internal val overlayAnchorY = SubtitleLayout.overlayAnchorY(style)
    private val settings = StaticOverlaySettings.Builder()
        .setOverlayFrameAnchor(0f, overlayAnchorY)
        .setBackgroundFrameAnchor(0f, backgroundAnchorY)
        .build()

    // TextOverlay는 getText 결과가 직전 값과 equals일 때만 비트맵을 다시 그리지 않는다.
    // span이 든 SpannableString은 새로 만들면 equals가 아니므로, 같은 자막이면 같은 객체를 돌려준다.
    private var lastText: String? = null
    private var lastSpanned: SpannableString = BLANK

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        textSizePx = SubtitleLayout.textSizePx(style, videoSize.width, videoSize.height)
        maxChars = SubtitleLayout.maxChars(style, videoSize.width, videoSize.height)
        lastText = null
    }

    override fun getText(presentationTimeUs: Long): SpannableString {
        val text = SubtitleLookup.at(sorted, presentationTimeUs / 1000)?.displayText(mode)?.trim().orEmpty()
        // 빈 문자열이면 TextOverlay가 폭 0인 비트맵을 만들다 실패하므로 공백 한 칸을 쓴다.
        if (text.isEmpty()) return BLANK
        if (text == lastText) return lastSpanned
        lastText = text
        lastSpanned = styled(text)
        return lastSpanned
    }

    private fun styled(text: String): SpannableString {
        val wrapped = SubtitleWrap.wrap(text, maxChars)
        val bg = Color.argb(SubtitleLayout.backgroundAlpha(style.background), 0, 0, 0)
        return SpannableString(wrapped).apply {
            val all = Spanned.SPAN_INCLUSIVE_INCLUSIVE
            setSpan(AbsoluteSizeSpan(textSizePx), 0, length, all)
            setSpan(AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER), 0, length, all)
            // 줄마다 한 덩어리로 그린다(배경·테두리·글꼴을 모든 안드로이드 버전에서 같게).
            var start = 0
            while (start <= length) {
                val end = wrapped.indexOf('\n', start).let { if (it < 0) length else it }
                if (end > start) setSpan(LineSpan(textSizePx, typeface, bg, style.outline), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                start = end + 1
            }
        }
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    /** 한 줄: 배경 상자 → (테두리면) 검은 획 → 흰 글자. */
    private class LineSpan(
        private val sizePx: Int,
        private val typeface: Typeface?,
        private val background: Int,
        private val outline: Boolean,
    ) : ReplacementSpan() {
        private fun prepare(paint: Paint) {
            paint.textSize = sizePx.toFloat()
            typeface?.let { paint.typeface = it }
            paint.isAntiAlias = true
        }

        private val padX get() = sizePx * 0.2f

        override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            prepare(paint)
            fm?.let {
                val m = paint.fontMetricsInt
                it.ascent = m.ascent; it.descent = m.descent; it.top = m.top; it.bottom = m.bottom; it.leading = m.leading
            }
            return (paint.measureText(text, start, end) + padX * 2).toInt()
        }

        override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
            prepare(paint)
            val w = paint.measureText(text, start, end)
            if (Color.alpha(background) > 0) {
                paint.style = Paint.Style.FILL
                paint.color = background
                canvas.drawRect(x, top.toFloat(), x + w + padX * 2, bottom.toFloat(), paint)
            }
            if (outline) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = sizePx * 0.12f
                paint.strokeJoin = Paint.Join.ROUND
                paint.color = Color.BLACK
                canvas.drawText(text, start, end, x + padX, y.toFloat(), paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawText(text, start, end, x + padX, y.toFloat(), paint)
        }
    }

    private companion object {
        val BLANK = SpannableString(" ")
    }
}
