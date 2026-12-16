package com.photorenamer.desktop.files

import com.photorenamer.app.history.RecordState
import com.photorenamer.app.rename.PlannedRename
import com.photorenamer.app.rename.RenameExecutor
import com.photorenamer.app.rename.RenameOutcome
import com.photorenamer.app.rename.UserFacingError
import com.photorenamer.app.testing.FakeHistoryStore
import com.photorenamer.desktop.files.FolderGateway.Source
import com.sun.nio.file.ExtendedOpenOption
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.FileTime
import java.util.Collections
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FolderGatewayTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir: Path get() = tmp.root.toPath()

    /** 파일 이름 → 촬영 시각. 무엇을 읽었는지도 적어 둔다. */
    private class FakeMeta(val taken: Map<String, Long> = emptyMap()) : PhotoMetaReader {
        val read: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val threads: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

        override fun read(file: Path): PhotoMeta {
            read += file.fileName.toString()
            threads += Thread.currentThread().name
            return PhotoMeta(taken[file.fileName.toString()])
        }
    }

    /** 파일 정보를 몇 번, 어떤 방식으로 읽었는지 센다. */
    private class CountingFacts : FileFactsReader {
        val full = java.util.concurrent.atomic.AtomicInteger()
        val marks = java.util.concurrent.atomic.AtomicInteger()

        fun count(): Int = full.get() + marks.get()

        override fun read(file: Path): FileFacts? {
            full.incrementAndGet()
            return RealFileFacts.read(file)
        }

        override fun mark(file: Path): FileFacts? {
            marks.incrementAndGet()
            return RealFileFacts.mark(file)
        }
    }

    /** 크기가 [size]인 파일을 만든다. 크기를 서로 다르게 해서 테스트 파일들의 표시가 겹치지 않게 한다. */
    private fun file(name: String, size: Int, inDir: Path = dir): Path = Files.write(inDir.resolve(name), ByteArray(size) { (it % 7).toByte() })

    private fun names(): List<String> = Files.list(dir).use { s -> s.map { it.fileName.toString() }.sorted().toList() }

    private fun gateway(meta: PhotoMetaReader = FakeMeta()) = FolderGateway(meta).also { it.show(Source.Folder(dir)) }

    private fun refusal(block: suspend () -> Unit): String = try {
        runBlocking { block() }
        fail("거절되어야 한다")
        ""
    } catch (e: UserFacingError) {
        e.text
    }

    @Test fun nothingShown_listsNothing() = runBlocking {
        assertEquals(emptyList<Any>(), FolderGateway(FakeMeta()).listPhotos())
    }

    @Test fun folder_listsOnlyImagesDirectlyInside_newestFirst() = runBlocking {
        file("a.jpg", 11)
        Files.setLastModifiedTime(file("b.PNG", 12), FileTime.fromMillis(3_000_000))
        file("c.webp", 13)
        file("notes.txt", 14)
        file("inner.jpg", 15, Files.createDirectory(dir.resolve("sub")))
        Files.createDirectory(dir.resolve("folder.jpg"))
        val g = gateway(FakeMeta(mapOf("a.jpg" to 1_000_000L, "c.webp" to 2_000_000L)))

        val photos = g.listPhotos()

        assertEquals(listOf("b.PNG", "c.webp", "a.jpg"), photos.map { it.name })
        val a = photos.last()
        assertEquals(dir.toAbsolutePath().toString(), a.folderKey)
        assertEquals(dir.fileName.toString(), a.albumName)
        assertEquals(1_000_000L, a.takenMs)
        assertEquals(FileRef.decode(a.uri)?.name, "a.jpg")
        assertEquals(11L, FileRef.decode(a.uri)?.size)
        assertNull(photos.first().takenMs)
        assertEquals(3_000L, photos.first().modifiedSec)
        assertFalse(photos.any { it.copy })
    }

    @Test fun files_listsExactlyThoseFiles() = runBlocking {
        val other = Files.createDirectory(dir.resolve("다른 폴더"))
        val a = file("a.jpg", 11)
        val b = file("b.jpg", 12, other)
        file("c.jpg", 13)
        val g = FolderGateway(FakeMeta()).also { it.show(Source.Files(listOf(a, b, dir.resolve("없는.jpg")))) }

        val photos = g.listPhotos()

        assertEquals(setOf("a.jpg", "b.jpg"), photos.map { it.name }.toSet())
        assertEquals(other.toAbsolutePath().toString(), photos.single { it.name == "b.jpg" }.folderKey)
        assertEquals("다른 폴더", photos.single { it.name == "b.jpg" }.albumName)
    }

    @Test fun files_afterRename_stillListTheRenamedFile() = runBlocking {
        val a = file("a.jpg", 11)
        val g = FolderGateway(FakeMeta()).also { it.show(Source.Files(listOf(a))) }
        val uri = g.listPhotos().single().uri

        g.rename(uri, "새 이름.jpg")

        assertEquals(listOf("새 이름.jpg"), g.listPhotos().map { it.name })
    }

    @Test fun find_afterRename_returnsTheNewName() = runBlocking {
        file("a.jpg", 11)
        val g = gateway()
        val uri = g.listPhotos().single().uri

        val actual = g.rename(uri, "바다_2026-12-10.jpg")

        assertEquals("바다_2026-12-10.jpg", actual)
        assertEquals(listOf("바다_2026-12-10.jpg"), names())
        val found = g.find(uri)
        assertEquals("바다_2026-12-10.jpg", found?.name)
        assertEquals("주소는 이름이 바뀌어도 그대로다", uri, found?.uri)
        assertEquals(dir.resolve("바다_2026-12-10.jpg"), g.pathOf(uri))
    }

    @Test fun find_afterAnotherProgramRenamedTheFile_stillFindsItByItsMark() = runBlocking {
        val a = file("a.jpg", 11)
        file("b.jpg", 12)
        val g = gateway()
        val uri = g.listPhotos().single { it.name == "a.jpg" }.uri

        Files.move(a, dir.resolve("탐색기에서 바꾼 이름.jpg"))

        assertEquals("탐색기에서 바꾼 이름.jpg", g.find(uri)?.name)
    }

    /**
     * 사진이 많은 폴더에서 되돌리기가 오래 걸리지 않게, 한 번 찾아낸 자리는 기억한다.
     * (프로그램을 껐다 켜면 기록에 적힌 이름은 옛 이름이라, 폴더를 훑어야 한 번 찾을 수 있다. 그다음부터는 훑지 않는다.)
     */
    @Test fun find_afterTheFolderWasScannedOnce_remembersWhereItIs() = runBlocking {
        repeat(200) { n -> file("other$n.jpg", 100 + n) }
        val a = file("a.jpg", 11)
        val uri = FileRef(dir.toString(), "a.jpg", RealFileFacts.read(a)!!.createdMs, 11).encode()
        Files.move(a, dir.resolve("새 이름.jpg"))
        val counting = CountingFacts()
        val g = FolderGateway(FakeMeta(), facts = counting)

        assertEquals("새 이름.jpg", g.find(uri)?.name)
        val afterScan = counting.count()
        assertEquals("새 이름.jpg", g.find(uri)?.name)

        assertTrue("폴더를 한 번 훑었어야 한다: $afterScan", afterScan > 100)
        assertTrue("두 번째는 훑지 않아야 한다: ${counting.count() - afterScan}", counting.count() - afterScan < 5)
    }

    /** 표시(만든 시각·크기)만 보면 되는 일에서는 클라우드 여부까지 묻지 않는다(윈도우에서 속성 조회가 한 번 더 늘어난다). */
    @Test fun locating_doesNotAskWhetherEachFileIsOnlineOnly() = runBlocking {
        repeat(50) { n -> file("other$n.jpg", 100 + n) }
        val a = file("a.jpg", 11)
        val uri = FileRef(dir.toString(), "a.jpg", RealFileFacts.read(a)!!.createdMs, 11).encode()
        Files.move(a, dir.resolve("새 이름.jpg"))
        val counting = CountingFacts()
        val g = FolderGateway(FakeMeta(), facts = counting)

        g.find(uri)

        // 찾아낸 사진 한 장은 화면에 보여 주려고 끝까지 읽는다. 폴더의 나머지 파일은 표시만 본다.
        assertEquals("클라우드 여부까지 물은 파일 수", 1, counting.full.get())
        assertTrue("표시만 본 파일 수: ${counting.marks.get()}", counting.marks.get() > 40)
    }

    /** 만든 시각과 크기가 같은 파일이 둘이면 어느 것이 그 사진인지 알 수 없다. 틀린 파일을 건드리느니 못 찾은 것으로 한다. */
    @Test fun find_whenTwoFilesShareTheMark_returnsNull() = runBlocking {
        file("x.jpg", 11)
        file("y.jpg", 11)
        val sameMark = FileFactsReader { p -> if (Files.isRegularFile(p)) FileFacts(createdMs = 5_000, size = 11, modifiedMs = 5_000) else null }
        val g = FolderGateway(FakeMeta(), facts = sameMark)

        assertNull(g.find(FileRef(dir.toString(), "없어진 이름.jpg", 5_000, 11).encode()))
    }

    @Test fun find_whenTheNamedFileStillMatches_isThatFile_evenIfAnotherSharesTheMark() = runBlocking {
        file("x.jpg", 11)
        file("y.jpg", 11)
        val sameMark = FileFactsReader { p -> if (Files.isRegularFile(p)) FileFacts(createdMs = 5_000, size = 11, modifiedMs = 5_000) else null }
        val g = FolderGateway(FakeMeta(), facts = sameMark)

        assertEquals("y.jpg", g.find(FileRef(dir.toString(), "y.jpg", 5_000, 11).encode())?.name)
    }

    @Test fun find_whenDeleted_returnsNull() = runBlocking {
        val a = file("a.jpg", 11)
        file("b.jpg", 12)
        val g = gateway()
        val uri = g.listPhotos().single { it.name == "a.jpg" }.uri

        Files.delete(a)

        assertNull(g.find(uri))
        assertNull(g.pathOf(uri))
    }

    @Test fun find_whenAFileWithTheSameNameIsADifferentFile_returnsNull() = runBlocking {
        val a = file("a.jpg", 11)
        val g = gateway()
        val uri = g.listPhotos().single().uri

        Files.delete(a)
        file("a.jpg", 999)

        assertNull("같은 이름의 다른 파일을 그 사진으로 여기면 안 된다", g.find(uri))
    }

    /** USB나 네트워크 드라이브가 잠깐 빠진 것을 "지워졌다"고 굳히면 되돌릴 길이 사라진다. 실패로 알려서 다시 해 볼 수 있게 한다. */
    @Test fun find_whenTheFolderCannotBeReached_failsInsteadOfSayingGone() = runBlocking {
        val sub = Files.createDirectory(dir.resolve("usb"))
        val a = file("a.jpg", 11, sub)
        val g = FolderGateway(FakeMeta()).also { it.show(Source.Folder(sub)) }
        val uri = g.listPhotos().single().uri

        Files.delete(a)
        Files.delete(sub)

        val said = refusal { g.find(uri) }
        assertTrue(said, said.contains("폴더"))
    }

    @Test fun find_ofAnAddressFromElsewhere_isNull() = runBlocking {
        assertNull(gateway().find("content://media/external/images/media/12"))
    }

    @Test fun listPhotos_whenTheFolderIsGone_saysSo() {
        val g = FolderGateway(FakeMeta()).also { it.show(Source.Folder(dir.resolve("없는 폴더"))) }

        val said = refusal { g.listPhotos() }

        assertTrue(said, said.contains("폴더"))
    }

    @Test fun namesInFolder_includesNonImagesAndFolders_lowercased() = runBlocking {
        file("A.JPG", 11)
        file("Notes.TXT", 12)
        Files.createDirectory(dir.resolve("Sub"))

        assertEquals(setOf("a.jpg", "notes.txt", "sub"), gateway().namesInFolder(dir.toAbsolutePath().toString()))
    }

    @Test fun rename_neverOverwrites() = runBlocking {
        val a = file("a.jpg", 11)
        val b = file("b.jpg", 12)
        val before = Files.readAllBytes(b)
        val g = gateway()
        val uri = g.listPhotos().single { it.name == "a.jpg" }.uri

        refusal { g.rename(uri, "b.jpg") }

        assertEquals(listOf("a.jpg", "b.jpg"), names())
        assertArrayEquals(before, Files.readAllBytes(b))
        assertEquals(11L, Files.size(a))
        assertEquals("a.jpg", g.find(uri)?.name)
    }

    @Test fun rename_toAReservedName_refuses() = runBlocking {
        file("a.jpg", 11)
        val g = gateway()
        val uri = g.listPhotos().single().uri

        refusal { g.rename(uri, "CON.jpg") }

        assertEquals(listOf("a.jpg"), names())
    }

    @Test fun rename_toANameThatWouldLeaveTheFolder_refuses() = runBlocking {
        val sub = Files.createDirectory(dir.resolve("sub"))
        val a = file("a.jpg", 11, sub)
        val g = FolderGateway(FakeMeta()).also { it.show(Source.Folder(sub)) }
        val uri = g.listPhotos().single().uri

        refusal { g.rename(uri, "../밖으로.jpg") }
        refusal { g.rename(uri, "..\\밖으로.jpg") }

        assertTrue(Files.exists(a))
        assertEquals(listOf("sub"), names())
    }

    @Test fun rename_whenThePathWouldBeTooLong_refuses() = runBlocking {
        file("a.jpg", 11)
        val g = gateway()
        val uri = g.listPhotos().single().uri

        val said = refusal { g.rename(uri, "가".repeat(250) + ".jpg") }

        assertTrue(said, said.contains("길"))
        assertEquals(listOf("a.jpg"), names())
    }

    @Test fun rename_whenTheFileCannotBeMoved_reportsWhyAndLeavesItAlone() = runBlocking {
        file("a.jpg", 11)
        file("b.jpg", 12)
        var failure: (Path) -> Exception = { FileSystemException(it.toString(), null, "The process cannot access the file because it is being used by another process") }
        val g = FolderGateway(FakeMeta(), mover = { from, _ -> throw failure(from) }).also { it.show(Source.Folder(dir)) }
        val a = g.listPhotos().single { it.name == "a.jpg" }.uri
        val b = g.listPhotos().single { it.name == "b.jpg" }.uri

        val busy = refusal { g.rename(a, "새.jpg") }
        failure = { AccessDeniedException(it.toString()) }
        val denied = refusal { g.rename(b, "새2.jpg") }

        assertEquals("다른 프로그램이 쓰고 있거나 바꿀 수 없는 파일이에요.", busy)
        assertEquals("이 파일을 바꿀 권한이 없어요.", denied)
        assertEquals(listOf("a.jpg", "b.jpg"), names())
        assertEquals("a.jpg", g.find(a)?.name)
    }

    /** 윈도우에서만: 다른 프로그램이 '이름 바꾸기 금지'로 열어 둔 파일은 실제로 바뀌지 않고, 이유가 사용자 말로 나온다. */
    @Test fun rename_ofAFileAnotherProgramHolds_onWindows_failsAndLeavesIt() = runBlocking {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val a = file("a.jpg", 11)
        val g = gateway()
        val uri = g.listPhotos().single().uri

        val said = Files.newByteChannel(a, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_DELETE).use {
            refusal { g.rename(uri, "새.jpg") }
        }

        assertEquals("다른 프로그램이 쓰고 있거나 바꿀 수 없는 파일이에요.", said)
        assertEquals(listOf("a.jpg"), names())
        assertEquals("놓아 준 뒤에는 바꿀 수 있다", "새.jpg", g.rename(uri, "새.jpg"))
    }

    @Test fun rename_changingOnlyTheCase_works() = runBlocking {
        file("photo.JPG", 11)
        val g = gateway()
        val uri = g.listPhotos().single().uri

        val actual = g.rename(uri, "Photo.JPG")

        assertEquals("Photo.JPG", actual)
        assertEquals(listOf("Photo.JPG"), names())
        assertEquals(11L, Files.size(dir.resolve("Photo.JPG")))
    }

    @Test fun listPhotos_readsFilesOnlyOnTheGivenDispatcher() {
        repeat(5) { file("p$it.jpg", 20 + it) }
        val meta = FakeMeta()
        val factThreads: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
        val facts = FileFactsReader { p ->
            factThreads += Thread.currentThread().name
            RealFileFacts.read(p)
        }
        val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "파일 읽는 곳").apply { isDaemon = true } }
        try {
            val g = FolderGateway(meta, io = pool.asCoroutineDispatcher(), facts = facts).also { it.show(Source.Folder(dir)) }

            val photos = runBlocking { g.listPhotos() }

            assertEquals(5, photos.size)
            // 코루틴 디버그 모드에서는 스레드 이름 뒤에 코루틴 번호가 붙는다.
            assertTrue(meta.threads.toString(), meta.threads.isNotEmpty() && meta.threads.all { it.startsWith("파일 읽는 곳") })
            assertTrue(factThreads.toString(), factThreads.isNotEmpty() && factThreads.all { it.startsWith("파일 읽는 곳") })
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun listPhotos_again_doesNotRereadFilesThatDidNotChange() = runBlocking {
        file("a.jpg", 11)
        file("b.jpg", 12)
        val meta = FakeMeta()
        val g = gateway(meta)
        val uri = g.listPhotos().single { it.name == "a.jpg" }.uri
        g.rename(uri, "새.jpg")
        meta.read.clear()

        file("c.jpg", 13)
        g.listPhotos()

        assertEquals("이름만 바뀐 파일과 그대로인 파일은 다시 읽지 않는다", listOf("c.jpg"), meta.read.toList())
    }

    /** OneDrive의 '온라인 전용' 파일은 내용을 읽으면 내려받기가 시작된다. 폴더를 열기만 했을 때는 읽지 않는다. */
    @Test fun onlineOnlyFiles_areListedWithoutReadingTheirContents() = runBlocking {
        file("local.jpg", 11)
        file("cloud.jpg", 12)
        val meta = FakeMeta(mapOf("local.jpg" to 1_000_000L, "cloud.jpg" to 2_000_000L))
        val facts = FileFactsReader { p -> RealFileFacts.read(p)?.copy(onlineOnly = p.fileName.toString() == "cloud.jpg") }
        val g = FolderGateway(meta, facts = facts).also { it.show(Source.Folder(dir)) }

        val photos = g.listPhotos()

        assertEquals(listOf("local.jpg"), meta.read.toList())
        assertEquals(setOf("local.jpg", "cloud.jpg"), photos.map { it.name }.toSet())
        assertNull(photos.single { it.name == "cloud.jpg" }.takenMs)
        assertTrue(g.isOnlineOnly(photos.single { it.name == "cloud.jpg" }.uri))
        assertFalse(g.isOnlineOnly(photos.single { it.name == "local.jpg" }.uri))
    }

    /** [이름 제안받기]를 누른 사진은 내용을 읽어도 된다. 그때 비로소 촬영 시각을 채운다. */
    @Test fun withTakenDates_readsOnlineOnlyPhotos_onlyWhenAsked() = runBlocking {
        file("local.jpg", 11)
        file("cloud.jpg", 12)
        file("cloud2.jpg", 13)
        val meta = FakeMeta(mapOf("cloud.jpg" to 2_000_000L, "cloud2.jpg" to 3_000_000L))
        val facts = FileFactsReader { p -> RealFileFacts.read(p)?.copy(onlineOnly = p.fileName.toString().startsWith("cloud")) }
        val g = FolderGateway(meta, facts = facts).also { it.show(Source.Folder(dir)) }
        val photos = g.listPhotos()
        meta.read.clear()
        val asked = photos.filter { it.name != "cloud2.jpg" }

        val dated = g.withTakenDates(asked)

        assertEquals("청한 사진 가운데 클라우드에만 있던 것만 읽는다", listOf("cloud.jpg"), meta.read.toList())
        assertEquals(asked.map { it.uri }, dated.map { it.uri })
        assertEquals(2_000_000L, dated.single { it.name == "cloud.jpg" }.takenMs)
        assertNull("PC에 있는데 촬영 시각이 없는 사진은 다시 읽지 않는다", dated.single { it.name == "local.jpg" }.takenMs)
    }

    @Test fun withTakenDates_ofAPhotoThatIsGone_leavesItAsItWas() = runBlocking {
        val gone = file("cloud.jpg", 12)
        val facts = FileFactsReader { p -> RealFileFacts.read(p)?.copy(onlineOnly = true) }
        val g = FolderGateway(FakeMeta(), facts = facts).also { it.show(Source.Folder(dir)) }
        val photos = g.listPhotos()
        Files.delete(gone)

        assertEquals(photos, g.withTakenDates(photos))
    }

    @Test fun otherGalleryFeatures_areNotOnWindows() = runBlocking {
        val g = gateway()

        assertNull(g.findById(1))
        assertEquals(emptyList<Any>(), g.findByName("a.jpg", null))
        try {
            g.saveCopy("x", "a.jpg")
            fail("윈도우에서는 사본을 만들지 않는다")
        } catch (e: UnsupportedOperationException) {
            // 기대한 대로
        }
    }

    // --- 공용 이름 바꾸기 흐름(RenameExecutor)과 함께 ---

    @Test fun undo_inALaterRun_restoresTheOldName() = runBlocking {
        file("IMG_0001.jpg", 11)
        file("other.jpg", 12)
        val history = FakeHistoryStore()
        val first = gateway()
        val uri = first.listPhotos().single { it.name == "IMG_0001.jpg" }.uri
        val done = RenameExecutor(first, history).rename(listOf(PlannedRename(uri, "IMG_0001.jpg", "바다_2026-12-10.jpg")))
        assertTrue(done.single() is RenameOutcome.Renamed)
        assertEquals(listOf("other.jpg", "바다_2026-12-10.jpg"), names())

        // 앱을 껐다 켠 뒤: 이번 실행의 기억이 없는 새 게이트웨이
        val later = FolderGateway(FakeMeta())
        val undone = RenameExecutor(later, history).undo(history.records.toList())

        assertTrue(undone.single().toString(), undone.single() is RenameOutcome.Renamed)
        assertEquals(listOf("IMG_0001.jpg", "other.jpg"), names())
        assertEquals(RecordState.REVERTED, history.records.single().state)
    }

    @Test fun executor_whenAnotherProgramRenamedTheFileAfterThePreview_leavesIt() = runBlocking {
        val a = file("a.jpg", 11)
        val history = FakeHistoryStore()
        val g = gateway()
        val uri = g.listPhotos().single().uri
        Files.move(a, dir.resolve("딴 이름.jpg"))

        val out = RenameExecutor(g, history).rename(listOf(PlannedRename(uri, "a.jpg", "새.jpg")))

        assertTrue(out.single().toString(), out.single() is RenameOutcome.Skipped)
        assertEquals(listOf("딴 이름.jpg"), names())
        assertTrue(history.records.isEmpty())
    }

    @Test fun executor_whenANameDiffersOnlyByCase_addsANumberInsteadOfColliding() = runBlocking {
        file("a.jpg", 11)
        val keep = file("PHOTO.jpg", 12)
        val g = gateway()
        val uri = g.listPhotos().single { it.name == "a.jpg" }.uri

        val out = RenameExecutor(g, FakeHistoryStore()).rename(listOf(PlannedRename(uri, "a.jpg", "photo.jpg"))).single()

        assertTrue(out.toString(), out is RenameOutcome.Renamed)
        assertNotNull(out as RenameOutcome.Renamed)
        assertFalse("대소문자만 다른 이름은 윈도우에서 같은 파일이다", out.newName.equals("photo.jpg", ignoreCase = true))
        assertEquals(12L, Files.size(keep))
        assertEquals(2, names().size)
    }

    @Test fun executor_oneFailure_doesNotStopTheRest() = runBlocking {
        file("a.jpg", 11)
        file("b.jpg", 12)
        val g = FolderGateway(FakeMeta(), mover = { from, to ->
            if (from.fileName.toString() == "a.jpg") throw FileSystemException(from.toString()) else Files.move(from, to)
        }).also { it.show(Source.Folder(dir)) }
        val photos = g.listPhotos().associateBy { it.name }

        val out = RenameExecutor(g, FakeHistoryStore()).rename(
            listOf(PlannedRename(photos.getValue("a.jpg").uri, "a.jpg", "하나.jpg"), PlannedRename(photos.getValue("b.jpg").uri, "b.jpg", "둘.jpg")),
        )

        assertTrue(out[0] is RenameOutcome.Failed)
        assertEquals("다른 프로그램이 쓰고 있거나 바꿀 수 없는 파일이에요.", (out[0] as RenameOutcome.Failed).reason)
        assertTrue(out[1] is RenameOutcome.Renamed)
        assertEquals(listOf("a.jpg", "둘.jpg"), names())
    }
}
