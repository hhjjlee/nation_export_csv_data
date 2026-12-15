package com.photorenamer.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SelfCheckTest {
    @get:Rule val tmp = TemporaryFolder()

    private val report: Path get() = tmp.root.toPath().resolve("점검 결과").resolve("self-check.txt")

    private fun passed(line: String) = line.startsWith("OK ") || line.startsWith("SKIP ")

    @Test fun selfCheck_writesOneLinePerCheck_andReturnsZero() {
        val code = SelfCheck.run(report, dataDir = tmp.root.toPath().resolve("데이터"))

        val lines = Files.readAllLines(report)
        val all = lines.joinToString("\n")
        assertEquals(all, 0, code)
        assertEquals(all, SelfCheck.CHECKS.size + 1, lines.size)
        SelfCheck.CHECKS.forEachIndexed { i, name -> assertTrue("$name\n$all", passed(lines[i]) && lines[i].substringAfter(' ').startsWith(name)) }
        assertEquals(all, "RESULT: OK", lines.last())
        // 어디서 돌려도 반드시 실제로 해 보는 것들(건너뛰지 않는다).
        for (name in listOf("데이터 폴더에 쓰기", "화면 그리기", "한글 글자 그리기", "이름 바꾸고 되돌리기", "다른 실행에서 넘겨받기")) {
            assertTrue("$name\n$all", lines.any { it.startsWith("OK $name") })
        }
        assertTrue("그린 화면을 그림으로 남긴다", Files.size(report.resolveSibling("self-check.png")) > 1000)
        assertEquals("점검이 끝나면 데이터 폴더에 아무것도 남기지 않는다", emptyList<String>(), Files.list(tmp.root.toPath().resolve("데이터")).use { s -> s.map { it.fileName.toString() }.toList() })
    }

    @Test fun selfCheck_whenACheckFails_saysWhich_andReturnsOne() {
        // 데이터 폴더가 있어야 할 자리에 파일이 있으면 그곳에는 쓸 수 없다.
        val blocked = Files.write(tmp.root.toPath().resolve("데이터"), byteArrayOf(1))

        val code = SelfCheck.run(report, dataDir = blocked)

        val lines = Files.readAllLines(report)
        val all = lines.joinToString("\n")
        assertEquals(all, 1, code)
        assertTrue(all, lines.first().startsWith("FAIL 데이터 폴더에 쓰기"))
        assertEquals(all, "RESULT: FAIL", lines.last())
        assertTrue("하나가 실패해도 나머지는 계속 본다\n$all", lines.any { it.startsWith("OK 이름 바꾸고 되돌리기") })
    }

    /** "보내기"나 실행 인자로 받은 경로가 온전한지: 한글이나 그림 글자가 깨져서 오면 그 파일을 찾을 수 없다. */
    @Test fun selfCheck_givenPaths_checksTheyArrivedIntact() {
        val photo = Files.write(tmp.root.toPath().resolve("바다 🌊 첫날.jpg"), byteArrayOf(1))

        val code = SelfCheck.run(report, dataDir = tmp.root.toPath().resolve("데이터"), received = listOf(photo.toString()))

        val all = Files.readAllLines(report).joinToString("\n")
        assertEquals(all, 0, code)
        assertTrue(all, all.lines().any { it.startsWith("OK 실행 인자로 받은 경로 — 1개 모두 찾음") })
    }

    @Test fun selfCheck_whenAGivenPathIsNotThere_fails_andShowsWhatArrived() {
        // 깨져서 온 경로는 흔히 이런 모양이다. 윈도우에서는 경로로 쓸 수조차 없는 글자라 글로 이어 붙인다.
        val missing = tmp.root.toPath().toString() + File.separator + "?? ??.jpg"

        val code = SelfCheck.run(report, dataDir = tmp.root.toPath().resolve("데이터"), received = listOf(missing))

        val all = Files.readAllLines(report).joinToString("\n")
        assertEquals(all, 1, code)
        assertTrue(all, all.lines().any { it.startsWith("FAIL 실행 인자로 받은 경로") && it.contains(missing) })
    }

    @Test fun selfCheck_withoutPaths_skipsThatCheck() {
        SelfCheck.run(report, dataDir = tmp.root.toPath().resolve("데이터"))

        assertTrue(Files.readAllLines(report).any { it.startsWith("SKIP 실행 인자로 받은 경로") })
    }

    @Test fun selfCheckReceived_keepsBrokenPathsToo_soTheCheckCanShowThem() {
        val broken = "C:\\여행\\?? ??.jpg"

        val received = selfCheckReceived(listOf("--self-check=out/report.txt", "사진.jpg", "", broken))

        assertEquals(listOf("사진.jpg", broken), received)
    }

    @Test fun selfCheckTarget_readsTheOption() {
        assertEquals(Path.of("out", "report.txt"), selfCheckTarget(arrayOf("사진.jpg", "--self-check=out/report.txt")))
        assertNull(selfCheckTarget(arrayOf("사진.jpg")))
        assertNull(selfCheckTarget(arrayOf("--self-check=")))
    }
}
