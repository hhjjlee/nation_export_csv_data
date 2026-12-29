package com.subtitlemaker.app.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.subtitlemaker.app.transcribe.TranscriberId
import com.subtitlemaker.app.transcribe.WhisperModel
import com.subtitlemaker.app.translate.TranslatorId
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 테스트용: 뒤집은 뒤 Base64. 평문이 파일에 그대로 남지 않는지만 확인하면 된다. */
class ReverseBase64Cipher : SecretCipher {
    override fun encrypt(plain: String): String = Base64.getEncoder().encodeToString(plain.reversed().toByteArray())
    override fun decrypt(enc: String): String = String(Base64.getDecoder().decode(enc)).reversed()
}

class SettingsRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var prefsFile: File
    private lateinit var repo: SettingsRepository

    @Before fun setUp() {
        prefsFile = File(tmp.root, "s.preferences_pb")
        repo = SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { prefsFile }, ReverseBase64Cipher())
    }

    @After fun tearDown() = scope.cancel()

    @Test fun defaults_areGeminiForBoth() = runTest {
        val s = repo.settings.first()
        assertEquals(TranscriberId.GEMINI, s.transcriber)
        assertEquals(TranslatorId.GEMINI, s.translator)
        assertEquals("claude-opus-5-5", s.claudeModel)
        assertEquals("gemini-flash-latest", s.geminiTranscribeModel)
        assertEquals(WhisperModel.BASE, s.localModel)
        assertNull(s.sourceLanguage)
    }

    @Test fun apiKey_roundTrip_storedEncrypted() = runTest {
        repo.setApiKey(ApiKeyType.GEMINI, "secret-123")
        assertEquals("secret-123", repo.apiKey(ApiKeyType.GEMINI))
        assertNull(repo.apiKey(ApiKeyType.CLAUDE))
        assertFalse(prefsFile.readBytes().toString(Charsets.ISO_8859_1).contains("secret-123"))
    }

    @Test fun apiKey_blankOrNull_removesKey() = runTest {
        repo.setApiKey(ApiKeyType.GROQ, "gsk_1")
        repo.setApiKey(ApiKeyType.GROQ, "  ")
        assertNull(repo.apiKey(ApiKeyType.GROQ))
    }

    @Test fun settings_update_persists() = runTest {
        repo.update { it.copy(translator = TranslatorId.CLAUDE, sourceLanguage = "ja", localModel = WhisperModel.SMALL) }
        val s = repo.settings.first()
        assertEquals(TranslatorId.CLAUDE, s.translator)
        assertEquals("ja", s.sourceLanguage)
        assertEquals(WhisperModel.SMALL, s.localModel)
        repo.update { it.copy(sourceLanguage = null) }
        assertNull(repo.settings.first().sourceLanguage)
    }

    @Test fun defaults_keepAutoBurnInOffAndFollowThePhoneTheme() = runTest {
        val s = repo.settings.first()
        assertFalse(s.autoBurnIn)
        assertEquals(ThemeMode.SYSTEM, s.theme)
    }

    @Test fun autoBurnInAndTheme_persist() = runTest {
        repo.update { it.copy(autoBurnIn = true, theme = ThemeMode.DARK) }
        assertEquals(true to ThemeMode.DARK, repo.settings.first().let { it.autoBurnIn to it.theme })
        repo.update { it.copy(autoBurnIn = false, theme = ThemeMode.LIGHT) }
        assertEquals(false to ThemeMode.LIGHT, repo.settings.first().let { it.autoBurnIn to it.theme })
    }

    @Test fun changingOneSetting_keepsTheOthers() = runTest {
        repo.update { it.copy(autoBurnIn = true, theme = ThemeMode.DARK) }
        repo.update { it.copy(sourceLanguage = "ja") }
        val s = repo.settings.first()
        assertEquals(Triple(true, ThemeMode.DARK, "ja"), Triple(s.autoBurnIn, s.theme, s.sourceLanguage))
    }

    @Test fun newFields_persist() = runTest {
        val style = com.subtitlemaker.app.model.SubtitleStyle(sizePercent = 160, verticalPercent = 50, font = com.subtitlemaker.app.model.SubtitleFont.SERIF)
        repo.update {
            it.copy(
                subtitleStyle = style, deleteOriginalAfterBurn = true, pinnedSources = listOf("picker:a", "app:b"),
                addedApps = listOf("com.x", "com.y"), homeView = com.subtitlemaker.app.ui.HomeView.GRID3,
                homeSort = com.subtitlemaker.app.ui.JobSort.NAME,
            )
        }
        val s = repo.settings.first()
        assertEquals(style, s.subtitleStyle)
        assertEquals(true, s.deleteOriginalAfterBurn)
        assertEquals(listOf("picker:a", "app:b"), s.pinnedSources)
        assertEquals(listOf("com.x", "com.y"), s.addedApps)
        assertEquals(com.subtitlemaker.app.ui.HomeView.GRID3, s.homeView)
        assertEquals(com.subtitlemaker.app.ui.JobSort.NAME, s.homeSort)
    }

    @Test fun parallelJobs_defaultsToTwo_andPersists() = runTest {
        assertEquals(2, repo.settings.first().parallelJobs)
        repo.update { it.copy(parallelJobs = 3) }
        assertEquals(3, repo.settings.first().parallelJobs)
    }

    @Test fun homeTipSeen_defaultsFalse_andPersists() = runTest {
        assertEquals(false, repo.settings.first().homeTipSeen)
        repo.update { it.copy(homeTipSeen = true) }
        assertEquals(true, repo.settings.first().homeTipSeen)
    }

    @Test fun toolSubtitles_defaultsTrue_andPersists() = runTest {
        assertEquals(true, repo.settings.first().toolSubtitles)
        repo.update { it.copy(toolSubtitles = false) }
        assertEquals(false, repo.settings.first().toolSubtitles)
    }

    @Test fun rules_defaultEmpty_andPersist() = runTest {
        val d = repo.settings.first()
        assertEquals(com.subtitlemaker.app.rules.TranslationRules(), d.translationRules)
        assertEquals("", d.replaceRules)
        assertEquals(com.subtitlemaker.app.rules.FileNameRule(), d.fileNames)
        assertNull(d.autoSrtFolder)
        val tr = com.subtitlemaker.app.rules.TranslationRules(com.subtitlemaker.app.rules.TranslationTone.POLITE, "Tony = 토니\nNYC = 뉴욕", "욕설 순화")
        val fn = com.subtitlemaker.app.rules.FileNameRule(srt = "S_", sub = "", capture = "C_", gif = "G_", edit = "E_", cut = "K_", addDate = true)
        repo.update { it.copy(translationRules = tr, replaceRules = "헐 = 어머", fileNames = fn, autoSrtFolder = "content://tree/x") }
        val s = repo.settings.first()
        assertEquals(tr, s.translationRules)
        assertEquals("헐 = 어머", s.replaceRules)
        assertEquals(fn, s.fileNames)
        assertEquals("content://tree/x", s.autoSrtFolder)
        repo.update { it.copy(autoSrtFolder = null) }
        assertNull(repo.settings.first().autoSrtFolder)
    }
}
