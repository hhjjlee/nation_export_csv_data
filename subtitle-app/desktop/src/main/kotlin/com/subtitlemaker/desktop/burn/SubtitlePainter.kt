package com.subtitlemaker.desktop.burn

import com.subtitlemaker.app.export.SubtitleWrap
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import kotlin.math.min

/**
 * 영상 아래쪽에 얹을 자막 띠 그림을 그린다. 휴대폰 앱과 같은 모양: 흰 글자, 줄마다 반투명 검은 바탕, 가운데 정렬,
 * 글자 크기는 짧은 변의 5.5%(최소 20px). 모든 그림은 크기가 같다(영상 폭 × 높이의 절반).
 */
class SubtitlePainter(videoWidth: Int, videoHeight: Int) {
    private val height = videoHeight.coerceAtLeast(2)
    val stripWidth = videoWidth.coerceAtLeast(2)
    val stripHeight = (height / 2).coerceAtLeast(1)
    private val textSize = (min(stripWidth, height) * 0.055f).toInt().coerceAtLeast(20)
    val maxChars = ((stripWidth * 0.9f) / textSize).toInt().coerceAtLeast(8)
    // 자막에 한·일·중이 섞여도 글자마다 알맞은 글꼴로 그린다. 맨 앞이 기본(한국어) 글꼴.
    private val fonts: List<Font> = SubtitleFonts.fontsFor(textSize)
    private val font: Font = fonts.first()
    val fontName: String get() = font.family
    val canShowKorean: Boolean get() = fonts.any { it.canDisplayUpTo(SAMPLE) == -1 }

    fun wrap(text: String): String = SubtitleWrap.wrap(text, maxChars)

    /** [text]가 null이거나 비었으면 완전히 투명한 그림. */
    fun paint(text: String?): BufferedImage {
        val img = BufferedImage(stripWidth, stripHeight, BufferedImage.TYPE_INT_ARGB)
        val lines = text?.trim()?.takeIf { it.isNotEmpty() }?.let { wrap(it).lines() } ?: return img
        val g = img.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            // 줄 높이·기준선은 섞인 글꼴 중 가장 큰 값으로 맞춰, 글꼴이 바뀌어도 글자 바닥이 가지런하게 한다.
            val ascent = fonts.maxOf { g.getFontMetrics(it).ascent }
            val descent = fonts.maxOf { g.getFontMetrics(it).descent }
            val lineHeight = ascent + descent
            val pad = (textSize * 0.3f).toInt()
            // 맨 아랫줄의 바닥이 영상 아래에서 4% 위에 오게 한다(휴대폰 앱의 위치).
            var bottom = stripHeight - (height * 0.04f).toInt()
            for (line in lines.reversed()) {
                val runs = SubtitleFonts.runs(line, fonts)
                val w = runs.sumOf { g.getFontMetrics(it.font).stringWidth(it.text) }
                val x = (stripWidth - w) / 2
                val top = bottom - lineHeight
                if (top < 0) break
                g.color = BACKGROUND
                g.fillRect(x - pad, top, w + pad * 2, lineHeight)
                g.color = Color.WHITE
                var runX = x
                for (run in runs) {
                    g.font = run.font
                    g.drawString(run.text, runX, top + ascent)
                    runX += g.getFontMetrics(run.font).stringWidth(run.text)
                }
                bottom = top
            }
        } finally {
            g.dispose()
        }
        return img
    }

    private companion object {
        const val SAMPLE = "한글자막"
        val BACKGROUND = Color(0, 0, 0, 0xAA)
    }
}
