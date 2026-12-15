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

    @Test fun install_runsPowershellWithTheLinkAndExe() {
        val scripts = mutableListOf<String>()
        val sendTo = SendTo(dir, exe) { script ->
            scripts += script
            Files.write(link, byteArrayOf(1))
            0
        }
        assertFalse(sendTo.installed())

        assertTrue(sendTo.install())

        assertTrue(sendTo.installed())
        val script = scripts.single()
        assertTrue(script, script.contains("'$link'"))
        assertTrue(script, script.contains("'$exe'"))
        assertTrue(script, script.contains("CreateShortcut"))
    }

    @Test fun install_quotesPathsSoTheyCannotBecomeCommands() {
        val odd = tmp.root.toPath().resolve("it's; rm").resolve("PhotoRenamer.exe")
        var script = ""
        SendTo(dir, odd) { script = it; 1 }.install()

        assertTrue(script, script.contains("it''s; rm"))
        assertFalse(script, script.contains("it's"))
    }

    @Test fun install_whenPowershellFails_saysSo() {
        assertFalse(SendTo(dir, exe) { 1 }.install())
        assertFalse("끝났다고 했지만 바로 가기가 없으면 실패", SendTo(dir, exe) { 0 }.install())
        assertFalse(SendTo(dir, exe) { error("powershell 없음") }.install())
    }

    @Test fun remove_deletesTheLink() {
        val sendTo = SendTo(dir, exe) { Files.write(link, byteArrayOf(1)); 0 }
        sendTo.install()
        val other = Files.write(dir.resolve("다른 것.lnk"), byteArrayOf(2))

        sendTo.remove()
        sendTo.remove()

        assertFalse(sendTo.installed())
        assertTrue(Files.exists(other))
    }

    /** 윈도우에서만: 진짜 PowerShell로 바로 가기를 만들고, 그것이 우리 실행 파일을 가리키는지 되읽는다. */
    @Test fun install_createsARealShortcut() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        Files.createDirectories(exe.parent)
        Files.write(exe, byteArrayOf(0x4D, 0x5A))
        val sendTo = SendTo(dir, exe, ::runPowershell)

        assertTrue(sendTo.install())

        assertTrue(Files.size(link) > 0)
        val out = tmp.root.toPath().resolve("target.txt")
        val read = "(New-Object -ComObject WScript.Shell).CreateShortcut('$link').TargetPath | Out-File -Encoding utf8 -LiteralPath '$out'"
        assertEquals(0, runPowershell(read))
        assertEquals(exe.toRealPath().toString(), Path.of(Files.readString(out).trim().removePrefix("\uFEFF")).toRealPath().toString())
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
