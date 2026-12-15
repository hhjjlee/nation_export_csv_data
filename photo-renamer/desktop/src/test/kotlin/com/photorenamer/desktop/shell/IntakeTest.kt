package com.photorenamer.desktop.shell

import com.photorenamer.desktop.files.FolderGateway.Source
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IntakeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir: Path get() = tmp.root.toPath()

    private fun file(name: String): Path = Files.write(dir.resolve(name), byteArrayOf(1))

    private fun folder(name: String): Path = Files.createDirectory(dir.resolve(name))

    @Test fun oneFolder_opensIt() {
        val f = folder("여행 사진")

        val intake = intakeOf(listOf(f))

        assertEquals(Source.Folder(f.toAbsolutePath()), intake.source)
        assertNull(intake.notice)
    }

    @Test fun imageFiles_areTakenInOrder() {
        val b = file("b.PNG")
        val a = file("a.jpg")
        val c = file("c.webp")

        val intake = intakeOf(listOf(b, a, c, a))

        assertEquals(Source.Files(listOf(b, a, c).map { it.toAbsolutePath() }), intake.source)
        assertNull(intake.notice)
    }

    @Test fun nonImages_areCounted() {
        val a = file("a.jpg")

        val intake = intakeOf(listOf(file("notes.txt"), a, file("movie.mp4"), dir.resolve("없는 파일.jpg")))

        assertEquals(Source.Files(listOf(a.toAbsolutePath())), intake.source)
        assertEquals(3, intake.notImages)
    }

    @Test fun over100_keepsFirst100AndCountsTheRest() {
        val files = (1..103).map { file("p%03d.jpg".format(it)) }

        val intake = intakeOf(files)

        assertEquals(files.take(100).map { it.toAbsolutePath() }, (intake.source as Source.Files).paths)
        assertEquals(3, intake.overLimit)
    }

    @Test fun folderTogetherWithFiles_takesOnlyTheFiles() {
        val a = file("a.jpg")

        val intake = intakeOf(listOf(folder("폴더"), a))

        assertEquals(Source.Files(listOf(a.toAbsolutePath())), intake.source)
        assertEquals(1, intake.foldersLeft)
    }

    @Test fun severalFolders_openTheFirst() {
        val first = folder("하나")

        val intake = intakeOf(listOf(first, folder("둘"), folder("셋")))

        assertEquals(Source.Folder(first.toAbsolutePath()), intake.source)
        assertEquals(2, intake.foldersLeft)
    }

    @Test fun nothingUsable_isNone() {
        assertEquals(Source.None, intakeOf(emptyList()).source)
        assertNull(intakeOf(emptyList()).notice)
        val onlyText = intakeOf(listOf(file("notes.txt")))
        assertEquals(Source.None, onlyText.source)
        assertEquals(1, onlyText.notImages)
    }

    @Test fun notice_saysWhatWasLeftOut() {
        val files = (1..102).map { file("p%03d.jpg".format(it)) }

        val notice = intakeOf(files + listOf(file("notes.txt"), folder("폴더"))).notice!!

        assertTrue(notice, notice.contains("이미지가 아닌 1개"))
        assertTrue(notice, notice.contains("100장") && notice.contains("2장"))
        assertTrue(notice, notice.contains("폴더 1개"))
        assertEquals("사진으로 열 수 있는 파일이 없어요. 이미지가 아닌 1개는 뺐어요.", intakeOf(listOf(file("x.txt"))).notice)
    }

    @Test fun argumentsFromTheCommandLine_areReadAsPaths() {
        val a = file("a.jpg")

        val intake = intakeOfArgs(listOf(a.toString(), "", "--self-check=x", "\u0000나쁜\u0000경로"))

        assertEquals(Source.Files(listOf(a.toAbsolutePath())), intake.source)
    }
}
