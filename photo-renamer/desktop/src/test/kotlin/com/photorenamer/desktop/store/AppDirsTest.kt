package com.photorenamer.desktop.store

import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Test

class AppDirsTest {
    private val home = Path.of("home", "me")

    @Test fun windows_usesAppData() {
        val env = mapOf("APPDATA" to "C:\\Users\\me\\AppData\\Roaming")

        assertEquals(Path.of("C:\\Users\\me\\AppData\\Roaming", "PhotoRenamer"), AppDirs.dataDir(env::get, "Windows 11", home))
    }

    @Test fun windows_withoutAppData_fallsBackUnderHome() {
        assertEquals(home.resolve("AppData").resolve("Roaming").resolve("PhotoRenamer"), AppDirs.dataDir({ null }, "Windows 11", home))
    }

    @Test fun others_useDotConfig() {
        assertEquals(home.resolve(".config").resolve("photo-renamer"), AppDirs.dataDir({ null }, "Linux", home))
        assertEquals(home.resolve(".config").resolve("photo-renamer"), AppDirs.dataDir(mapOf("APPDATA" to "x")::get, "Mac OS X", home))
    }

    @Test fun override_wins() {
        val env = mapOf("PHOTO_RENAMER_DATA" to "somewhere", "APPDATA" to "C:\\Users\\me\\AppData\\Roaming")

        assertEquals(Path.of("somewhere"), AppDirs.dataDir(env::get, "Windows 11", home))
        assertEquals(Path.of("somewhere"), AppDirs.dataDir(env::get, "Linux", home))
    }

    @Test fun blankOverride_isIgnored() {
        assertEquals(home.resolve(".config").resolve("photo-renamer"), AppDirs.dataDir(mapOf("PHOTO_RENAMER_DATA" to "  ")::get, "Linux", home))
    }
}
