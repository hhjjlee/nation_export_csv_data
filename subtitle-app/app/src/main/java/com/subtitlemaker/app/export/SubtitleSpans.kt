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
import com.subtitlemaker.app.model.SubtitleLayout
import com.subtitlemaker.app.model.SubtitleStyle

/** 자막 글에 [SubtitleStyle]의 모양(크기·가운데 맞춤·줄마다 배경·테두리·글꼴)을 입힌다. 자막 입힌 동영상·캡처·GIF가 함께 쓴다. */
internal object SubtitleSpans {
    /** [text]를 한 줄 [maxChars]자로 나누고 글자 크기 [textSizePx]로 꾸민다. */
    fun styled(text: String, textSizePx: Int, maxChars: Int, typeface: Typeface?, style: SubtitleStyle): SpannableString {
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
}
