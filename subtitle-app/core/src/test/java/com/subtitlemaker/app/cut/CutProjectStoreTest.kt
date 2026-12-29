package com.subtitlemaker.app.cut

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CutProjectStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val a = CutSource("content://a", "여행.mp4", 10_000, 1920, 1080)
    private fun project(id: Long, at: Long, title: String = "여행") =
        CutProject(id, title, listOf(a), listOf(CutClip(0, 0, 5_000)), positionMs = 1_200, updatedAt = at)

    @Test fun saveThenLoad_keepsEverything() {
        val store = CutProjectStore(tmp.root)
        val p = project(7, 100).copy(markStartMs = 1_000, markEndMs = 2_000)
        store.save(p)
        assertEquals(p, CutProjectStore(tmp.root).load(7))
    }

    @Test fun subtitlesAndJobs_areKept() {
        val store = CutProjectStore(tmp.root)
        val p = project(8, 100).copy(
            sources = listOf(a.copy(sizeBytes = 99, modifiedAt = 5, takenAt = 6)),
            subtitles = listOf(CutSubtitle(0, 100, 900, "안녕")),
            subtitleJobs = mapOf(0 to 42L),
        )
        store.save(p)
        assertEquals(p, store.load(8))
    }

    @Test fun oldFileWithoutNewFields_stillLoads() {
        java.io.File(tmp.root, "cut-9.json").writeText(
            """{"id":9,"title":"t","sources":[{"uri":"u","name":"n","durationMs":1000,"width":2,"height":2}],"clips":[{"source":0,"startMs":0,"endMs":1000}]}""",
        )
        val p = CutProjectStore(tmp.root).load(9)!!
        assertEquals(emptyList<CutSubtitle>(), p.subtitles)
        assertEquals(0L, p.sources[0].sizeBytes)
    }

    @Test fun list_newestFirst() {
        val store = CutProjectStore(tmp.root)
        store.save(project(1, 100, "하나"))
        store.save(project(2, 300, "둘"))
        store.save(project(3, 200, "셋"))
        assertEquals(listOf(2L, 3L, 1L), store.list().map { it.id })
    }

    @Test fun saveAgain_replaces() {
        val store = CutProjectStore(tmp.root)
        store.save(project(1, 100))
        store.save(project(1, 200, "바뀜"))
        assertEquals(listOf("바뀜"), store.list().map { it.title })
    }

    @Test fun delete_removes() {
        val store = CutProjectStore(tmp.root)
        store.save(project(1, 100))
        store.delete(1)
        assertNull(store.load(1))
        assertTrue(store.list().isEmpty())
    }

    @Test fun brokenFile_isSkipped() {
        val store = CutProjectStore(tmp.root)
        store.save(project(1, 100))
        tmp.root.resolve("cut-9.json").writeText("{not json")
        assertEquals(listOf(1L), store.list().map { it.id })
        assertNull(store.load(9))
    }

    @Test fun missingFolder_isCreated() {
        val store = CutProjectStore(tmp.root.resolve("a/b"))
        assertTrue(store.list().isEmpty())
        store.save(project(1, 100))
        assertEquals(1, store.list().size)
    }

    @Test fun summary_readsNicely() {
        val p = project(1, 100).copy(clips = listOf(CutClip(0, 0, 5_000), CutClip(0, 6_000, 8_000)))
        assertEquals(7_000, p.totalMs)
        assertEquals("조각 2개 · 7초 · 동영상 1개", p.summary)
    }

    @Test fun titleFrom_usesFirstNameWithoutExtension() {
        assertEquals("여행", CutProject.titleFrom(listOf(a)))
        assertEquals("동영상 편집", CutProject.titleFrom(emptyList()))
    }
}
