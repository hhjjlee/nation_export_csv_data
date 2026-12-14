package com.subtitlemaker.desktop.settings

import com.subtitlemaker.app.model.SubtitleMode
import com.subtitlemaker.app.settings.ApiKeyType
import com.subtitlemaker.app.settings.ThemeMode
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.translate.TranslatorId
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopSettingsTest {
    private val dir: File = Files.createTempDirectory("settings").toFile()
    private val box = AesSecretBox(File(dir, "key.bin"))
    private val fakeKey = "test-key-비밀-1234567890"

    @Test
    fun aes_roundTrip_andRandomIv() {
        val a = box.seal(fakeKey)
        assertEquals(fakeKey, box.open(a))
        assertNotEquals(a, box.seal(fakeKey))
    }

    @Test
    fun aes_wrongKey_orGarbage_givesNull() {
        val sealed = box.seal("x")
        assertNull(AesSecretBox(File(dir, "other.bin")).open(sealed))
        assertNull(box.open("not base64 !!"))
    }

    @Test
    fun settings_andKeys_surviveReopening_keysNotInPlainText() = runTest {
        val file = File(dir, "settings.json")
        val s = DesktopSettings(file, box)
        s.update { it.copy(translator = TranslatorId.CLAUDE, sourceLanguage = "ja", defaultMode = SubtitleMode.DUAL, autoBurnIn = true, theme = ThemeMode.DARK) }
        s.updateDesktop { it.copy(outputDir = "D:\\자막", autoSaveSrt = false) }
        s.setApiKey(ApiKeyType.CLAUDE, fakeKey)

        val again = DesktopSettings(file, box)
        assertEquals(TranslatorId.CLAUDE, again.current().translator)
        assertEquals("ja", again.current().sourceLanguage)
        assertEquals(SubtitleMode.DUAL, again.current().defaultMode)
        assertEquals(true, again.current().autoBurnIn)
        assertEquals(ThemeMode.DARK, again.current().theme)
        assertEquals("D:\\자막", again.desktop.value.outputDir)
        assertEquals(false, again.desktop.value.autoSaveSrt)
        assertEquals(fakeKey, again.apiKey(ApiKeyType.CLAUDE))
        assertNull(again.apiKey(ApiKeyType.GEMINI))
        assertFalse(file.readText().contains(fakeKey))

        again.setApiKey(ApiKeyType.CLAUDE, null)
        assertNull(DesktopSettings(file, box).apiKey(ApiKeyType.CLAUDE))
    }

    @Test
    fun localTranscriber_isNotOfferedOnPc_fallsBackToGemini() = runTest {
        val file = File(dir, "settings.json")
        DesktopSettings(file, box).update { it.copy(transcriber = TranscriberId.LOCAL) }
        assertEquals(TranscriberId.GEMINI, DesktopSettings(file, box).current().transcriber)
    }

    @Test
    fun brokenFile_givesDefaults() {
        val file = File(dir, "settings.json").apply { writeText("{{{") }
        assertEquals(TranscriberId.GEMINI, DesktopSettings(file, box).current().transcriber)
    }
}
