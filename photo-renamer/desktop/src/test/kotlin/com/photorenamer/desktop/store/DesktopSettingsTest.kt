package com.photorenamer.desktop.store

import com.photorenamer.app.learn.TitleRules
import com.photorenamer.app.naming.DateSource
import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.AppSettings
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.app.testing.ReverseBase64Cipher
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val file: Path get() = tmp.root.toPath().resolve("data").resolve("settings.json")

    private fun open(cipher: SecretCipher? = ReverseBase64Cipher()) = DesktopSettings(file, cipher)

    @Test fun firstRun_hasTheDefaults_andWritesNothing() = runBlocking {
        assertEquals(AppSettings(), open().settings.first())
        assertFalse(Files.exists(file))
    }

    @Test fun settings_roundTrip() = runBlocking {
        val wanted = AppSettings(
            engine = Engine.CLAUDE, geminiModel = "gemini-x", claudeModel = "claude-sonnet-5-5", pattern = NamePattern.DATE_TITLE,
            dateStyle = DateStyle.COMPACT, dateSource = DateSource.CONTENT_FIRST, extraInstruction = "제목은 \"짧게\"\n두 줄", titleRules = listOf("영수증은 가게 이름을 앞에"),
        )

        open().update { wanted }

        assertEquals(wanted, open().settings.first())
    }

    @Test fun update_isSeenRightAway() = runBlocking {
        val s = open()

        s.update { it.copy(engine = Engine.CLAUDE) }

        assertEquals(Engine.CLAUDE, s.settings.first().engine)
    }

    /**
     * 설정 파일이 있는데 읽을 수 없으면(잠겨 있거나 접근이 막힘) 기본값으로 뜨되, 그 파일을 그냥 덮어쓰지 않는다.
     * 덮어쓰면 그 안의 API 키까지 사라진다. 읽지 못한 내용은 `settings.json.bad`로 남겨 둔다.
     */
    @Test fun settings_unreadableFile_isKeptAsideBeforeTheNextSave() = runBlocking {
        Files.createDirectories(file)

        val s = open()

        assertEquals(AppSettings(), s.settings.first())
        s.update { it.copy(engine = Engine.CLAUDE) }
        assertTrue(Files.isDirectory(file.resolveSibling("settings.json.bad")))
        assertEquals(Engine.CLAUDE, open().settings.first().engine)
    }

    @Test fun settings_brokenFile_isSetAsideAndDefaultsApply() = runBlocking {
        Files.createDirectories(file.parent)
        Files.writeString(file, "{ 깨진 설정")

        val s = open()

        assertEquals(AppSettings(), s.settings.first())
        assertTrue(Files.exists(file.resolveSibling("settings.json.bad")))
        s.update { it.copy(engine = Engine.CLAUDE) }
        assertEquals(Engine.CLAUDE, open().settings.first().engine)
    }

    @Test fun settings_emptyFile_isSetAsideAndDefaultsApply() = runBlocking {
        Files.createDirectories(file.parent)
        Files.write(file, ByteArray(0))

        assertEquals(AppSettings(), open().settings.first())
    }

    @Test fun unknownValues_fallBackToDefaults() = runBlocking {
        Files.createDirectories(file.parent)
        Files.writeString(file, """{"engine":"GPT","pattern":"ROUND","geminiModel":"  ","dateStyle":7,"titleRules":"아님","extra":1}""")

        assertEquals(AppSettings(), open().settings.first())
    }

    @Test fun apiKey_isSavedAndReadBack() = runBlocking {
        open().setApiKey(ApiKeyType.GEMINI, "AIza-secret-123")

        val reopened = open()
        assertEquals("AIza-secret-123", reopened.apiKey(ApiKeyType.GEMINI))
        assertNull(reopened.apiKey(ApiKeyType.CLAUDE))
        assertTrue(reopened.keepsKeys)
    }

    @Test fun apiKey_isNeverWrittenInTheClear() = runBlocking {
        val s = open()
        s.setApiKey(ApiKeyType.GEMINI, "AIza-secret-123")
        s.setApiKey(ApiKeyType.CLAUDE, "sk-ant-secret-456")
        s.update { it.copy(extraInstruction = "x") }

        val everything = Files.list(file.parent).use { all -> all.toList().joinToString("\n") { Files.readString(it) } }

        assertFalse(everything.contains("AIza-secret-123"))
        assertFalse(everything.contains("sk-ant-secret-456"))
    }

    @Test fun apiKey_withoutCipher_isNotWrittenAtAll() = runBlocking {
        val s = open(cipher = null)

        s.setApiKey(ApiKeyType.GEMINI, "AIza-secret-123")
        s.update { it.copy(engine = Engine.CLAUDE) }

        assertFalse(s.keepsKeys)
        assertEquals("이번 실행 동안에는 쓸 수 있다", "AIza-secret-123", s.apiKey(ApiKeyType.GEMINI))
        val text = Files.readString(file)
        assertFalse(text, text.contains("AIza") || text.contains("secret"))
        assertNull("다시 켜면 없다", open(cipher = null).apiKey(ApiKeyType.GEMINI))
    }

    @Test fun apiKey_dropsInvisibleCharacters() = runBlocking {
        val s = open()

        s.setApiKey(ApiKeyType.GEMINI, " AIza\u200B-key\n\t한글 ")

        assertEquals("AIza-key", s.apiKey(ApiKeyType.GEMINI))
    }

    @Test fun apiKey_emptyOrNull_removesIt() = runBlocking {
        val s = open()
        s.setApiKey(ApiKeyType.GEMINI, "AIza-key")
        s.setApiKey(ApiKeyType.CLAUDE, "sk-key")

        s.setApiKey(ApiKeyType.GEMINI, null)
        s.setApiKey(ApiKeyType.CLAUDE, " \n ")

        assertNull(open().apiKey(ApiKeyType.GEMINI))
        assertNull(open().apiKey(ApiKeyType.CLAUDE))
    }

    @Test fun apiKey_thatCannotBeDecrypted_readsAsMissing() = runBlocking {
        open().setApiKey(ApiKeyType.GEMINI, "AIza-key")
        val broken = object : SecretCipher {
            override fun encrypt(plain: String): String = error("쓸 수 없음")
            override fun decrypt(enc: String): String = error("다른 PC에서 암호화한 값")
        }

        assertNull(open(broken).apiKey(ApiKeyType.GEMINI))
    }

    @Test fun apiKey_whenEncryptionFails_isNotSaved_andTheCallerHears() = runBlocking {
        val broken = object : SecretCipher {
            override fun encrypt(plain: String): String = error("쓸 수 없음")
            override fun decrypt(enc: String): String = enc
        }
        val s = open(broken)

        val failed = runCatching { s.setApiKey(ApiKeyType.GEMINI, "AIza-key") }.isFailure

        assertTrue(failed)
        assertNull(s.apiKey(ApiKeyType.GEMINI))
    }

    @Test fun settingsChanges_keepTheSavedKeys() = runBlocking {
        val s = open()
        s.setApiKey(ApiKeyType.GEMINI, "AIza-key")

        s.update { it.copy(engine = Engine.CLAUDE) }

        assertEquals("AIza-key", open().apiKey(ApiKeyType.GEMINI))
    }

    @Test fun rules_areAddedAndCapped() = runBlocking {
        val s = open()

        assertEquals(2, s.addTitleRules(listOf("영수증은 가게 이름을 앞에", "  ", "영수증은 가게 이름을 앞에.", "스크린샷은 앱 이름을 붙인다")))
        s.addTitleRules((1..40).map { "규칙 $it" })

        val rules = open().titleRules()
        assertEquals(TitleRules.MAX_COUNT, rules.size)
        assertEquals("영수증은 가게 이름을 앞에", rules.first())
        assertEquals(rules, open().settings.first().titleRules)
    }

    @Test fun lastFolder_isRemembered() = runBlocking {
        val s = open()
        assertNull(s.lastFolder)

        s.rememberFolder("C:\\Users\\나\\Pictures\\여행")
        s.update { it.copy(engine = Engine.CLAUDE) }

        assertEquals("C:\\Users\\나\\Pictures\\여행", open().lastFolder)
    }
}
