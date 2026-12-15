package com.photorenamer.app.learn

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.testing.ReverseBase64Cipher
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRuleLearnerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") }, ReverseBase64Cipher())
    }
    private val corrections = listOf(TitleCorrection("스타벅스 영수증", "스타벅스 영수증 4500원"))

    /** 만들어진 엔진들: (엔진, 키, 모델). */
    private val created = mutableListOf<Triple<Engine, String, String>>()
    private val learner by lazy {
        SettingsRuleLearner(repo) { engine, key, model ->
            created += Triple(engine, key, model)
            RuleLearner { _, existing -> listOf("$engine/$model/${existing.size}") }
        }
    }

    @After fun tearDown() = scope.cancel()

    @Test fun usesKeyAndModelOfTheSelectedEngine() = runTest {
        repo.setApiKey(ApiKeyType.GEMINI, "g-dummy")
        repo.setApiKey(ApiKeyType.CLAUDE, "c-dummy")

        assertEquals(listOf("GEMINI/gemini-flash-latest/0"), learner.learn(corrections, emptyList()))

        repo.update { it.copy(engine = Engine.CLAUDE, claudeModel = "claude-haiku-5-5") }
        assertEquals(listOf("CLAUDE/claude-haiku-5-5/1"), learner.learn(corrections, listOf("가")))

        assertEquals(
            listOf(Triple(Engine.GEMINI, "g-dummy", "gemini-flash-latest"), Triple(Engine.CLAUDE, "c-dummy", "claude-haiku-5-5")),
            created,
        )
    }

    @Test fun missingKey_isAnAuthError() = runTest {
        repo.setApiKey(ApiKeyType.CLAUDE, "c-dummy") // 고른 엔진(Gemini)의 키는 없다
        try {
            learner.learn(corrections, emptyList())
            fail("키가 없으면 실패해야 한다")
        } catch (e: ApiError.Auth) {
            assertTrue(created.isEmpty())
        }
    }
}
