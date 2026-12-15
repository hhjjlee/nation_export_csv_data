package com.photorenamer.desktop.shell

import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SendToTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir: Path get() = tmp.root.toPath().resolve("SendTo")
    private val exe: Path get() = tmp.root.toPath().resolve("앱 폴더").resolve("PhotoRenamer.exe")
    private val link: Path get() = dir.resolve("사진 이름 정리.lnk")

    @Test fun install_asksForALinkToTheExe() {
        val asked = mutableListOf<Pair<Path, Path>>()
        val sendTo = SendTo(dir, exe) { link, target ->
            asked += link to target
            Files.write(link, byteArrayOf(1))
        }
        assertFalse(sendTo.installed())

        assertTrue(sendTo.install())

        assertTrue(sendTo.installed())
        assertEquals(listOf(link to exe), asked)
    }

    @Test fun install_whenTheLinkCannotBeMade_saysSo() {
        assertFalse(SendTo(dir, exe) { _, _ -> error("만들 수 없음") }.install())
        assertFalse("끝났다고 했지만 바로 가기가 없으면 실패", SendTo(dir, exe) { _, _ -> }.install())
    }

    @Test fun remove_deletesTheLink() {
        val sendTo = SendTo(dir, exe) { link, _ -> Files.write(link, byteArrayOf(1)) }
        sendTo.install()
        val other = Files.write(dir.resolve("다른 것.lnk"), byteArrayOf(2))

        sendTo.remove()
        sendTo.remove()

        assertFalse(sendTo.installed())
        assertTrue(Files.exists(other))
    }

    /** 윈도우에서만: 진짜 바로 가기를 만들고, 그것이 우리 실행 파일을 가리키는지 되읽는다. 폴더와 바로 가기 이름이 한글이어도 되어야 한다. */
    @Test fun install_createsARealShortcut() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        Files.createDirectories(exe.parent)
        Files.write(exe, byteArrayOf(0x4D, 0x5A))
        val sendTo = SendTo(dir, exe, ShellLinks::create)

        assertTrue(sendTo.install())

        assertTrue(Files.size(link) > 0)
        assertEquals(exe.toRealPath().toString(), Path.of(ShellLinks.targetOf(link)!!).toRealPath().toString())
    }

    @Test fun install_overAnOldLink_pointsItAtThisExe() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val old = tmp.root.toPath().resolve("old").resolve("PhotoRenamer.exe")
        listOf(old, exe).forEach { Files.createDirectories(it.parent); Files.write(it, byteArrayOf(0x4D, 0x5A)) }
        SendTo(dir, old, ShellLinks::create).install()

        assertTrue(SendTo(dir, exe, ShellLinks::create).install())

        assertEquals(exe.toRealPath().toString(), Path.of(ShellLinks.targetOf(link)!!).toRealPath().toString())
    }

    @Test fun targetOf_somethingThatIsNotALink_isNull() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))

        assertNull(ShellLinks.targetOf(tmp.root.toPath().resolve("없는 것.lnk")))
    }

    @Test fun defaultSendTo_offWindows_isNull() {
        assertNull(defaultSendTo(osName = "Linux", env = { "x" }, appPath = "/opt/app/PhotoRenamer"))
    }

    @Test fun defaultSendTo_needsToKnowTheExe() {
        val env = mapOf("APPDATA" to tmp.root.toString())

        assertNull("개발 중(gradle run)에는 실행 파일이 없다", defaultSendTo("Windows 11", env::get, appPath = null))
        val made = defaultSendTo("Windows 11", env::get, appPath = exe.toString())!!
        assertEquals(tmp.root.toPath().resolve("Microsoft").resolve("Windows").resolve("SendTo").resolve("사진 이름 정리.lnk"), made.link)
    }
}
