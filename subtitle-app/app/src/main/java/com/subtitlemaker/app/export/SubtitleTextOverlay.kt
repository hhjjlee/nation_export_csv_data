@file:OptIn(UnstableApi::class)

package com.subtitlemaker.app.export

import android.graphics.Color
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.AlignmentSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import androidx.annotation.OptIn
import androidx.media3.common.OverlaySettings
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleLookup
import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.model.displayText
import kotlin.math.min

/** 영상 하단 중앙에 흰 글자(반투명 검은 배경)로 자막을 그린다. */
class SubtitleTextOverlay(segments: List<Segment>, private val mode: SubtitleMode) : TextOverlay() {
    private val sorted = segments.sortedBy { it.startMs }
    private var textSizePx = 48
    private var maxChars = 24
    private val settings = StaticOverlaySettings.Builder()
        .setOverlayFrameAnchor(0f, -1f)
        .setBackgroundFrameAnchor(0f, -0.92f)
        .build()

    // TextOverlay는 getText 결과가 직전 값과 equals일 때만 비트맵을 다시 그리지 않는다.
    // span이 든 SpannableString은 새로 만들면 equals가 아니므로, 같은 자막이면 같은 객체를 돌려준다.
    private var lastText: String? = null
    private var lastSpanned: SpannableString = BLANK

    override fun configure(videoSize: Size) {
        super.configure(videoSize)
        textSizePx = (min(videoSize.width, videoSize.height) * 0.055f).toInt().coerceAtLeast(20)
        maxChars = ((videoSize.width * 0.9f) / textSizePx).toInt().coerceAtLeast(8)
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

    private fun styled(text: String): SpannableString =
        SpannableString(SubtitleWrap.wrap(text, maxChars)).apply {
            val all = Spanned.SPAN_INCLUSIVE_INCLUSIVE
            setSpan(ForegroundColorSpan(Color.WHITE), 0, length, all)
            setSpan(BackgroundColorSpan(0xAA000000.toInt()), 0, length, all)
            setSpan(AbsoluteSizeSpan(textSizePx), 0, length, all)
            setSpan(AlignmentSpan.Standard(Layout.Alignment.ALIGN_CENTER), 0, length, all)
        }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings

    private companion object {
        val BLANK = SpannableString(" ")
    }
}
