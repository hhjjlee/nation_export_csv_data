package com.subtitlemaker.app.cut

import org.junit.Assert.assertEquals
import org.junit.Test

class CutSortTest {
    private fun src(name: String, len: Long = 1_000, size: Long = 0, modified: Long = 0, taken: Long = 0) =
        CutSource("u:$name", name, len, 1920, 1080, sizeBytes = size, modifiedAt = modified, takenAt = taken)

    private val sources = listOf(
        src("clip (10).mp4", len = 3_000, size = 30, modified = 300, taken = 0),
        src("clip (2).mp4", len = 1_000, size = 10, modified = 100, taken = 50),
        src("Clip (3).mp4", len = 2_000, size = 20, modified = 200, taken = 900),
    )
    private val clips = listOf(CutClip(0, 0, 3_000), CutClip(1, 0, 1_000), CutClip(2, 0, 2_000))

    private fun order(by: CutSort, desc: Boolean = false) = CutSorter.sort(clips, sources, by, desc).map { it.source }

    @Test fun name_numbersCompareAsNumbers_caseIgnored() {
        assertEquals(listOf(1, 2, 0), order(CutSort.NAME))
        assertEquals(listOf(0, 2, 1), order(CutSort.NAME, desc = true))
    }

    @Test fun length() = assertEquals(listOf(1, 2, 0), order(CutSort.LENGTH))

    @Test fun size() = assertEquals(listOf(0, 2, 1), order(CutSort.SIZE, desc = true))

    @Test fun modified() = assertEquals(listOf(1, 2, 0), order(CutSort.MODIFIED))

    @Test fun taken_fallsBackToModifiedWhenUnknown() = assertEquals(listOf(1, 0, 2), order(CutSort.TAKEN))

    @Test fun picked_isSourceOrder() =
        assertEquals(listOf(0, 1, 2), CutSorter.sort(clips.reversed(), sources, CutSort.PICKED, false).map { it.source })

    @Test fun piecesOfOneVideo_stayInTimeOrder() {
        val split = listOf(CutClip(0, 1_500, 3_000), CutClip(1, 0, 1_000), CutClip(0, 0, 1_500))
        assertEquals(
            listOf(CutClip(1, 0, 1_000), CutClip(0, 0, 1_500), CutClip(0, 1_500, 3_000)),
            CutSorter.sort(split, sources, CutSort.NAME, false),
        )
        // 거꾸로 정렬해도 한 동영상의 조각은 시간 순서 그대로.
        assertEquals(
            listOf(CutClip(0, 0, 1_500), CutClip(0, 1_500, 3_000), CutClip(1, 0, 1_000)),
            CutSorter.sort(split, sources, CutSort.NAME, true),
        )
    }

    @Test fun reverse_flipsCurrentOrder() = assertEquals(clips.reversed(), CutSorter.reverse(clips))

    @Test fun naturalCompare_basics() {
        assertEquals(listOf("a2", "a10", "b1"), listOf("b1", "a10", "a2").sortedWith(CutSorter.natural))
        assertEquals(listOf("ep 9", "ep 09b", "ep 10"), listOf("ep 10", "ep 09b", "ep 9").sortedWith(CutSorter.natural))
    }
}

class MediaDateTest {
    @Test fun parsesRetrieverDates() {
        assertEquals(java.time.Instant.parse("2023-05-12T14:30:00Z").toEpochMilli(), MediaDate.parse("20230512T143000.000Z"))
        assertEquals(java.time.Instant.parse("2023-05-12T14:30:00Z").toEpochMilli(), MediaDate.parse("20230512T143000Z"))
        assertEquals(java.time.Instant.parse("2021-01-02T03:04:05Z").toEpochMilli(), MediaDate.parse("2021 01 02 03:04:05".let { "20210102T030405" }))
    }

    @Test fun unknownOrPlaceholder_isZero() {
        assertEquals(0L, MediaDate.parse(null))
        assertEquals(0L, MediaDate.parse(""))
        assertEquals(0L, MediaDate.parse("19040101T000000.000Z"))
        assertEquals(0L, MediaDate.parse("19700101T000000.000Z"))
        assertEquals(0L, MediaDate.parse("garbage"))
    }
}

class CutCustomNameTest {
    @Test fun customNames() {
        assertEquals("여행 영상.mp4", com.subtitlemaker.app.export.SrtFileName.custom("여행 영상", null))
        assertEquals("여행_02.mp4", com.subtitlemaker.app.export.SrtFileName.custom("여행.mp4", 2))
        assertEquals("a_b.mp4", com.subtitlemaker.app.export.SrtFileName.custom(" a/b ", null))
        assertEquals(null, com.subtitlemaker.app.export.SrtFileName.custom("  ", null))
        val job = CutJob(emptyList(), emptyList(), CutSave.JOIN, "x.mp4", customName = "내 편집")
        assertEquals(job, CutJob.decode(job.encode()))
    }
}
