@file:OptIn(UnstableApi::class)

package com.subtitlemaker.app.export

import android.graphics.Typeface
import android.text.SpannableString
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

/**
 * 자막을 [style]의 크기·위치·글꼴·배경·테두리로 영상에 그린다. 계산은 편집 화면 미리보기와 같은 [SubtitleLayout].
 * [timeMap]: 만드는 동영상의 시각(ms)을 원본의 시각으로 바꾼다(구간을 자르거나 속도를 바꾼 편집에서 그 순간의 대사를 찾으려고).
 */
class SubtitleTextOverlay(
    segments: List<Segment>,
    private val mode: SubtitleMode,
    private val style: SubtitleStyle,
    private val typeface: Typeface?,
    private val timeMap: (Long) -> Long = { it },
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
        val text = SubtitleLookup.at(sorted, timeMap(presentationTimeUs / 1000))?.displayText(mode)?.trim().orEmpty()
        // 빈 문자열이면 TextOverlay가 폭 0인 비트맵을 만들다 실패하므로 공백 한 칸을 쓴다.
        if (text.isEmpty()) return BLANK
        if (text == lastText) return lastSpanned
        lastText = text
        lastSpanned = SubtitleSpans.styled(text, textSizePx, maxChars, typeface, style)
        return lastSpanned
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    private companion object {
        val BLANK = SpannableString(" ")
    }
}
