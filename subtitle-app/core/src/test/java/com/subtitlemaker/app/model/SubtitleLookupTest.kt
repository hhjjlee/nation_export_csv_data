package com.subtitlemaker.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleLookupTest {
    @Test fun at_findsContainingSegment_orNull() {
        val s = listOf(Segment(0, 1000, 2000, "a"), Segment(1, 3000, 4000, "b"))
        assertEquals("a", SubtitleLookup.at(s, 1500)?.source)
        assertNull(SubtitleLookup.at(s, 2500))
        assertEquals("b", SubtitleLookup.at(s, 3000)?.source)
        assertNull(SubtitleLookup.at(s, 4000))
        assertNull(SubtitleLookup.at(s, 500))
    }
}
