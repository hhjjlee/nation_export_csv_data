package com.subtitlemaker.app.export

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleWrapTest {
    @Test fun shortLine_unchanged() = assertEquals("안녕하세요", SubtitleWrap.wrap("안녕하세요", 20))

    @Test fun longLine_breaksAtSpaces() =
        assertEquals("오늘은 날씨가 정말\n좋아서 산책을 가요", SubtitleWrap.wrap("오늘은 날씨가 정말 좋아서 산책을 가요", 10))

    @Test fun keepsExistingLines_wrapsEach() =
        assertEquals("Hello there my\nfriend\n안녕 친구", SubtitleWrap.wrap("Hello there my friend\n안녕 친구", 14))

    @Test fun wordLongerThanLimit_isSplit() = assertEquals("abcde\nfghij\nk", SubtitleWrap.wrap("abcdefghijk", 5))
}
