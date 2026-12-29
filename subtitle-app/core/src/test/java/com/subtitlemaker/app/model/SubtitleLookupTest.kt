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

    @Test fun next_and_previous() {
        val segs = listOf(Segment(0, 0, 2000, "a", "a"), Segment(1, 5000, 7000, "b", "b"), Segment(2, 10_000, 12_000, "c", "c"))
        assertEquals(10_000L, SubtitleLookup.next(segs, 5500)?.startMs)
        assertEquals(0L, SubtitleLookup.previous(segs, 5500)?.startMs)
        assertEquals(5000L, SubtitleLookup.previous(segs, 6600)?.startMs)
        assertEquals(null, SubtitleLookup.next(segs, 11_000))
    }
}
