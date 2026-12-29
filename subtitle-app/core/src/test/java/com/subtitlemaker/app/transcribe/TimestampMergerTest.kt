package com.subtitlemaker.app.transcribe

import org.junit.Assert.assertEquals
import org.junit.Test

class TimestampMergerTest {
    @Test fun sanitize_fixesInvertedClampsSortsAndOverlaps() {
        val r = TimestampMerger.sanitize(
            listOf(
                TranscriptPiece(5000, 4000, "inverted"),
                TranscriptPiece(-200, 1000, " first "),
                TranscriptPiece(900, 2000, "overlap"),
                TranscriptPiece(9000, 99_000, "tail"),
                TranscriptPiece(3000, 3500, "   "),
            ),
            10_000,
        )
        assertEquals(
            listOf(
                TranscriptPiece(0, 900, "first"),
                TranscriptPiece(900, 2000, "overlap"),
                TranscriptPiece(5000, 6500, "inverted"),
                TranscriptPiece(9000, 10_000, "tail"),
            ),
            r,
        )
    }

    @Test fun sanitize_dropsPieceStartingAtChunkEnd() =
        assertEquals(emptyList<TranscriptPiece>(), TimestampMerger.sanitize(listOf(TranscriptPiece(12_000, 13_000, "x")), 10_000))

    @Test fun offset_addsChunkStart() =
        assertEquals(
            listOf(TranscriptPiece(180_500, 181_000, "a")),
            TimestampMerger.offset(listOf(TranscriptPiece(500, 1000, "a")), 180_000),
        )
}
