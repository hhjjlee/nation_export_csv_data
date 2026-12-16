package com.photorenamer.desktop.store

import com.photorenamer.app.history.RecordState
import com.photorenamer.app.history.RenameRecord
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonHistoryStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file: Path get() = tmp.root.toPath().resolve("data").resolve("history.jsonl")
    private val bad: Path get() = file.resolveSibling("history.jsonl.bad")

    private fun record(n: Int, batch: Long = 1) =
        RenameRecord(batchId = batch, uri = "pcfile:1:$n:C%3A%5C사진:IMG_$n.jpg", oldName = "IMG_$n.jpg", newName = "바다 \"따옴표\"_$n.jpg", renamedAt = 1000L + n)

    @Test fun history_addThenReopen_keepsRecordsAndIds() = runBlocking {
        val first = JsonHistoryStore(file)
        assertEquals(1L, first.add(record(1)))
        assertEquals(2L, first.add(record(2)))

        val reopened = JsonHistoryStore(file).observeAll().first()

        assertEquals(listOf(record(2).copy(id = 2), record(1).copy(id = 1)), reopened)
    }

    @Test fun observeAll_isNewestFirst_andFollowsChanges() = runBlocking {
        val store = JsonHistoryStore(file)
        assertEquals(emptyList<RenameRecord>(), store.observeAll().first())

        store.add(record(1))
        store.add(record(2))

        assertEquals(listOf(2L, 1L), store.observeAll().first().map { it.id })
    }

    @Test fun history_setState_persists() = runBlocking {
        val store = JsonHistoryStore(file)
        store.add(record(1))
        store.add(record(2))

        store.setState(1, RecordState.REVERTED)
        store.setState(2, RecordState.MISSING)
        store.setState(99, RecordState.REVERTED)

        val reopened = JsonHistoryStore(file).observeAll().first().associate { it.id to it.state }
        assertEquals(mapOf(1L to RecordState.REVERTED, 2L to RecordState.MISSING), reopened)
        assertEquals(reopened, store.observeAll().first().associate { it.id to it.state })
    }

    @Test fun history_idsKeepGrowingAfterReopen() = runBlocking {
        JsonHistoryStore(file).apply { add(record(1)); add(record(2)) }

        assertEquals(3L, JsonHistoryStore(file).add(record(3)))
    }

    @Test fun history_brokenFile_isSetAsideAndStartsEmpty() = runBlocking {
        Files.createDirectories(file.parent)
        Files.writeString(file, "이건 기록 파일이 아니다 {{{\n\u0000\u0001")

        val store = JsonHistoryStore(file)

        assertEquals(emptyList<RenameRecord>(), store.observeAll().first())
        assertTrue("깨진 파일은 지우지 않고 치워 둔다", Files.exists(bad))
        assertEquals(1L, store.add(record(1)))
        assertEquals(1, JsonHistoryStore(file).observeAll().first().size)
    }

    @Test fun history_emptyFile_startsEmpty() = runBlocking {
        Files.createDirectories(file.parent)
        Files.write(file, ByteArray(0))

        assertEquals(emptyList<RenameRecord>(), JsonHistoryStore(file).observeAll().first())
        assertFalse(Files.exists(bad))
    }

    /** 쓰다가 꺼져서 마지막 줄이 반만 남아도 그 앞의 기록은 살린다. */
    @Test fun history_halfWrittenLastLine_keepsTheRest() = runBlocking {
        JsonHistoryStore(file).apply { add(record(1)); add(record(2)) }
        Files.writeString(file, "{\"add\":{\"id\":3,\"batchId\":1,\"uri\":\"pcf", StandardOpenOption.APPEND)

        val store = JsonHistoryStore(file)

        assertEquals(listOf(2L, 1L), store.observeAll().first().map { it.id })
        assertTrue("읽지 못한 줄이 있으면 원래 파일을 치워 둔다", Files.exists(bad))
        assertEquals("반만 남은 줄 뒤에 이어 써도 다음 기록이 깨지지 않는다", 3L, store.add(record(3)))
        assertEquals(listOf(3L, 2L, 1L), JsonHistoryStore(file).observeAll().first().map { it.id })
    }

    @Test fun history_clear_removesRecordsOnly() = runBlocking {
        val other = Files.write(tmp.root.toPath().resolve("사진.jpg"), byteArrayOf(1))
        val store = JsonHistoryStore(file)
        store.add(record(1))

        store.clear()

        assertEquals(emptyList<RenameRecord>(), store.observeAll().first())
        assertEquals(emptyList<RenameRecord>(), JsonHistoryStore(file).observeAll().first())
        assertTrue(Files.exists(other))
        assertEquals("지운 뒤에도 번호는 이어진다(옛 기록과 섞이지 않게)", 2L, store.add(record(2)))
    }

    @Test fun history_manyChanges_areCompactedOnReopen() = runBlocking {
        val store = JsonHistoryStore(file)
        store.add(record(1))
        repeat(50) { store.setState(1, if (it % 2 == 0) RecordState.REVERTED else RecordState.RENAMED) }
        val before = Files.readAllLines(file).size

        val reopened = JsonHistoryStore(file)

        assertEquals(RecordState.RENAMED, reopened.observeAll().first().single().state)
        assertTrue("줄 수: $before → ${Files.readAllLines(file).size}", Files.readAllLines(file).size < before)
    }

    /**
     * 기록 파일에 쓸 수 없어도(디스크가 찼거나 폴더에 닿을 수 없을 때) 이름 바꾸기를 멈추지 않는다.
     * 바뀐 것은 적어도 이번에 켠 동안에는 되돌릴 수 있어야 하고, 쓰지 못했다는 사실을 알려 준다.
     */
    @Test fun add_whenTheFileCannotBeWritten_keepsTheRecordAndTellsWhy() = runBlocking {
        // 기록 파일이 있어야 할 자리에 폴더를 둬서 쓸 수 없게 만든다.
        Files.createDirectories(file)
        val store = JsonHistoryStore(file)

        val id = store.add(record(1))

        assertEquals(1L, id)
        assertEquals(listOf(record(1).copy(id = 1)), store.observeAll().first())
        assertTrue(store.problem.value.orEmpty(), store.problem.value?.contains("기록") == true)
    }

    @Test fun add_whenTheFileCanBeWritten_tellsOfNoProblem() = runBlocking {
        val store = JsonHistoryStore(file)

        store.add(record(1))

        assertEquals(null, store.problem.value)
    }
}
