package com.subtitlemaker.app.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.subtitlemaker.app.export.SubtitleSpans
import com.subtitlemaker.app.model.SubtitleLayout
import com.subtitlemaker.app.model.SubtitleStyle
import kotlin.math.ceil

/** 캡처한 장면·GIF 장면에 자막을 그린다. 자막 입힌 동영상과 같은 크기·자리·모양이다. */
object SubtitlePainter {
    /** 고칠 수 있는 [bitmap] 위에 [text]를 그린다. 글이 비어 있으면 아무것도 하지 않는다. */
    fun draw(bitmap: Bitmap, text: String, style: SubtitleStyle, typeface: Typeface?) {
        val line = text.trim()
        if (line.isEmpty()) return
        val width = bitmap.width
        val height = bitmap.height
        val sizePx = SubtitleLayout.textSizePx(style, width, height)
        val spanned = SubtitleSpans.styled(line, sizePx, SubtitleLayout.maxChars(style, width, height), typeface, style)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sizePx.toFloat() }
        // 가장 긴 줄의 폭만큼만 상자를 잡아 화면 가운데에 둔다.
        val boxWidth = ceil(Layout.getDesiredWidth(spanned, paint)).toInt().coerceIn(1, width)
        val layout = StaticLayout.Builder.obtain(spanned, 0, spanned.length, paint, boxWidth).build()
        val canvas = Canvas(bitmap)
        canvas.translate((width - boxWidth) / 2f, SubtitleLayout.overlayTopPx(style, height, layout.height).toFloat())
        layout.draw(canvas)
    }
}
