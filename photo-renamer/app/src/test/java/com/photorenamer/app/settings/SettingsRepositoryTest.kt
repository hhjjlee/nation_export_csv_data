package com.photorenamer.app.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.photorenamer.app.naming.DateSource
import com.photorenamer.app.naming.DateStyle
import com.photorenamer.app.naming.NamePattern
import com.photorenamer.app.naming.NameRules
import com.photorenamer.app.testing.ReverseBase64Cipher
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val prefsFile by lazy { File(tmp.root, "s.preferences_pb") }
    private val store by lazy { PreferenceDataStoreFactory.create(scope = scope) { prefsFile } }
    private val repo by lazy { SettingsRepository(store, ReverseBase64Cipher()) }

    @After fun tearDown() = scope.cancel()

    @Test fun defaults_matchTheDesign() = runTest {
        val s = repo.settings.first()
        assertEquals(Engine.GEMINI, s.engine)
        assertEquals("gemini-flash-latest", s.geminiModel)
        assertEquals("claude-opus-5-5", s.claudeModel)
        assertEquals(NameRules(NamePattern.TITLE_DATE, DateStyle.DASHED, DateSource.FILE), s.rules)
        assertEquals("", s.extraInstruction)
    }

    @Test fun update_isRememberedAcrossReads() = runTest {
        repo.update {
            it.copy(
                engine = Engine.CLAUDE, geminiModel = "gemini-x", claudeModel = "claude-haiku-5-5",
                pattern = NamePattern.DATE_TITLE, dateStyle = DateStyle.SHORT, dateSource = DateSource.CONTENT_FIRST,
                extraInstruction = "제목은 영어로",
            )
        }
        val s = SettingsRepository(store, ReverseBase64Cipher()).settings.first()
        assertEquals(Engine.CLAUDE, s.engine)
        assertEquals("gemini-x", s.geminiModel)
        assertEquals("claude-haiku-5-5", s.claudeModel)
        assertEquals(NameRules(NamePattern.DATE_TITLE, DateStyle.SHORT, DateSource.CONTENT_FIRST), s.rules)
        assertEquals("제목은 영어로", s.extraInstruction)
    }

    @Test fun apiKey_isStoredEncrypted() = runTest {
        repo.setApiKey(ApiKeyType.GEMINI, "dummy-value-123")
        assertEquals("dummy-value-123", repo.apiKey(ApiKeyType.GEMINI))
        assertNull(repo.apiKey(ApiKeyType.CLAUDE))
        assertFalse(prefsFile.readBytes().toString(Charsets.ISO_8859_1).contains("dummy-value-123"))
    }

    @Test fun apiKey_isTrimmed_andBlankRemovesIt() = runTest {
        repo.setApiKey(ApiKeyType.CLAUDE, "  key \n")
        assertEquals("key", repo.apiKey(ApiKeyType.CLAUDE))
        repo.setApiKey(ApiKeyType.CLAUDE, "  ")
        assertNull(repo.apiKey(ApiKeyType.CLAUDE))
        repo.setApiKey(ApiKeyType.CLAUDE, "again")
        repo.setApiKey(ApiKeyType.CLAUDE, null)
        assertNull(repo.apiKey(ApiKeyType.CLAUDE))
    }

    /** 붙여 넣다 섞인 줄바꿈·공백·보이지 않는 글자는 키가 아니다. 그대로 두면 요청을 만들 수 없다. */
    @Test fun apiKey_isStoredWithoutLineBreaksSpacesOrInvisibleCharacters() = runTest {
        repo.setApiKey(ApiKeyType.GEMINI, " dummy-\nvalue\u200B-12 3\t")
        assertEquals("dummy-value-123", repo.apiKey(ApiKeyType.GEMINI))
        repo.setApiKey(ApiKeyType.CLAUDE, "\u200B\n ")
        assertNull(repo.apiKey(ApiKeyType.CLAUDE))
    }

    @Test fun apiKey_thatCannotBeDecrypted_readsAsMissing() = runTest {
        store.edit { it[stringPreferencesKey("api_key_gemini")] = "%%%not-base64%%%" }
        assertNull(repo.apiKey(ApiKeyType.GEMINI))
    }

    @Test fun unknownStoredValue_fallsBackToDefault() = runTest {
        store.edit {
            it[stringPreferencesKey("engine")] = "SOMETHING_OLD"
            it[stringPreferencesKey("pattern")] = "???"
        }
        val s = repo.settings.first()
        assertEquals(Engine.GEMINI, s.engine)
        assertEquals(NamePattern.TITLE_DATE, s.pattern)
    }

    /** "허용 창을 없앨 수 있다"는 안내는 한 번만 보여 준다. 보여 줬다는 사실을 기억해야 한다. */
    @Test fun consentHintSeen_isRememberedAcrossReads() = runTest {
        assertFalse(repo.settings.first().consentHintSeen)

        repo.update { it.copy(consentHintSeen = true) }

        assertTrue(SettingsRepository(store, ReverseBase64Cipher()).settings.first().consentHintSeen)
    }

    // ── 이름 규칙 ──

    @Test fun titleRules_areEmptyByDefault() = runTest {
        assertEquals(emptyList<String>(), repo.settings.first().titleRules)
        assertEquals(emptyList<String>(), repo.titleRules())
    }

    @Test fun titleRules_areRememberedAcrossReads() = runTest {
        repo.update { it.copy(titleRules = listOf("영수증은 \"가게, 금액\" 순서로 쓴다", "제목은 영어로 쓴다")) }

        val again = SettingsRepository(store, ReverseBase64Cipher())
        assertEquals(listOf("영수증은 \"가게, 금액\" 순서로 쓴다", "제목은 영어로 쓴다"), again.settings.first().titleRules)
        assertEquals(again.settings.first().titleRules, again.titleRules())
    }

    @Test fun addTitleRules_appendsNewOnes_andSaysHowMany() = runTest {
        repo.update { it.copy(titleRules = listOf("제목은 영어로 쓴다")) }

        val added = repo.addTitleRules(listOf("제목은 영어로 쓴다", " 영수증은  금액을 붙인다 "))

        assertEquals(1, added)
        assertEquals(listOf("제목은 영어로 쓴다", "영수증은 금액을 붙인다"), repo.titleRules())
    }

    @Test fun titleRules_neverExceedTheLimits_evenWhenWrittenDirectly() = runTest {
        repo.update { it.copy(titleRules = (1..40).map { "규칙 $it" } + "가".repeat(500)) }

        val rules = repo.titleRules()
        assertEquals(com.photorenamer.app.learn.TitleRules.MAX_COUNT, rules.size)
        assertTrue(rules.all { it.length <= com.photorenamer.app.learn.TitleRules.MAX_LENGTH })
    }

    @Test fun titleRules_thatCannotBeRead_areTreatedAsNone() = runTest {
        store.edit { it[stringPreferencesKey("title_rules")] = "{이건 목록이 아님" }
        assertEquals(emptyList<String>(), repo.titleRules())

        store.edit { it[stringPreferencesKey("title_rules")] = """[1, {"a":"b"}, "쓸 수 있는 규칙", null]""" }
        assertEquals(listOf("쓸 수 있는 규칙"), repo.titleRules())
    }

    /** 다른 설정을 바꿔도 규칙은 그대로 남는다. */
    @Test fun titleRules_surviveOtherUpdates() = runTest {
        repo.addTitleRules(listOf("제목은 영어로 쓴다"))

        repo.update { it.copy(engine = Engine.CLAUDE) }

        assertEquals(listOf("제목은 영어로 쓴다"), repo.titleRules())
    }

    /** 폰의 키 저장소로 푸는 일은 느릴 수 있다. 사진마다 한 번씩 부르므로 화면을 그리는 스레드에서 하면 안 된다. */
    @Test fun apiKey_isDecryptedOffTheCallersThread() = runTest {
        var decryptThread: Thread? = null
        val watching = object : SecretCipher by ReverseBase64Cipher() {
            override fun decrypt(enc: String): String {
                decryptThread = Thread.currentThread()
                return ReverseBase64Cipher().decrypt(enc)
            }
        }
        val watched = SettingsRepository(store, watching)
        watched.setApiKey(ApiKeyType.GEMINI, "dummy-value-123")

        assertEquals("dummy-value-123", watched.apiKey(ApiKeyType.GEMINI))

        assertNotEquals(Thread.currentThread(), decryptThread)
    }
}
