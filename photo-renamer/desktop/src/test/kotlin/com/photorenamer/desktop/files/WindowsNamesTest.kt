package com.photorenamer.desktop.files

import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WindowsNamesTest {
    private val folder: Path = Path.of("pictures").toAbsolutePath()

    @Test fun reservedNames_withOrWithoutExtension_areRefused() {
        for (n in listOf("con.jpg", "NUL", "Lpt1.png", "aux.tar.gz", "COM9.jpeg", "prn.JPG")) assertNotNull(n, WindowsNames.refusal(folder, n))
    }

    @Test fun ordinaryNames_areAccepted() {
        for (n in listOf("context.jpg", "com10.jpg", "console_2026.png", "바다_2026-12-10.jpg", "a.con.jpg", "lpt0x.png")) {
            assertNull(n, WindowsNames.refusal(folder, n))
        }
    }

    @Test fun namesThatCouldLeaveTheFolderOrBreakWindowsRules_areRefused() {
        for (n in listOf("..\\x.jpg", "sub/x.jpg", "a:b.jpg", "x?.jpg", "x*.jpg", "a\"b.jpg", "a<b>.jpg", "a|b.jpg", "..", ".", "", "tab\tname.jpg")) {
            assertNotNull(n, WindowsNames.refusal(folder, n))
        }
    }

    @Test fun namesEndingWithDotOrSpace_areRefused() {
        for (n in listOf("abc.", "abc ", "abc.jpg ")) assertNotNull(n, WindowsNames.refusal(folder, n))
    }

    /** 폴더 경로 + 구분자 + 이름이 [total]자가 되는 이름. */
    private fun nameMaking(total: Int): String {
        val room = total - folder.toString().length - 1
        return "가".repeat(room - 4) + ".jpg"
    }

    @Test fun pathOfExactly259_isAccepted() {
        val name = nameMaking(259)

        assertEquals(259, folder.resolve(name).toString().length)
        assertNull(WindowsNames.refusal(folder, name))
    }

    @Test fun pathLongerThan259_isRefused() {
        assertNotNull(WindowsNames.refusal(folder, nameMaking(260)))
    }
}
