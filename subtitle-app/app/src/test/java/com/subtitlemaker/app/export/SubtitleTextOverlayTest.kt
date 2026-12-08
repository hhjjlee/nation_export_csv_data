package com.subtitlemaker.app.export

import com.subtitlemaker.app.model.Segment
import com.subtitlemaker.app.model.SubtitleMode
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class SubtitleTextOverlayTest {
    private val overlay = SubtitleTextOverlay(
        listOf(Segment(0, 1000, 3000, "hello", "안녕"), Segment(1, 3000, 5000, "bye", "잘 가")),
        SubtitleMode.KOREAN,
    )

    // TextOverlay는 getText 결과가 직전과 equals일 때만 비트맵을 다시 그리지 않는다.
    // span이 든 SpannableString은 새로 만들면 equals가 아니므로, 같은 자막이면 같은 객체를 돌려줘야 한다.
    @Test fun sameSubtitle_returnsSameTextObject() {
        assertSame(overlay.getText(1_200_000), overlay.getText(2_800_000))
    }

    @Test fun nextSubtitle_returnsNewTextObject() {
        assertNotSame(overlay.getText(1_200_000), overlay.getText(3_200_000))
    }

    @Test fun gap_returnsSameBlankObject() {
        assertSame(overlay.getText(0), overlay.getText(500_000))
    }
}
