package com.photorenamer.app.ai

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.photorenamer.app.net.ApiError
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.testing.ReverseBase64Cipher
import com.photorenamer.app.testing.result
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

class SettingsNamerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val repo by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { File(tmp.root, "s.preferences_pb") }, ReverseBase64Cipher())
    }

    /** 만들어진 엔진들: (엔진, 키, 모델). */
    private val created = mutableListOf<Triple<Engine, String, String>>()
    private val namer by lazy {
        SettingsNamer(repo) { engine, key, model ->
            created += Triple(engine, key, model)
            object : PhotoNamer {
                override suspend fun suggest(image: EncodedImage, extraInstruction: String, titleRules: List<String>) =
                    result("$engine/$model/${titleRules.size}")
            }
        }
    }
    private val image = EncodedImage("AAAA")

    @After fun tearDown() = scope.cancel()

    @Test fun usesKeyAndModelOfTheSelectedEngine() = runTest {
        repo.setApiKey(ApiKeyType.GEMINI, "g-dummy")
        repo.setApiKey(ApiKeyType.CLAUDE, "c-dummy")

        assertEquals("GEMINI/gemini-flash-latest/0", namer.suggest(image, "").suggestion.title)

        repo.update { it.copy(engine = Engine.CLAUDE, claudeModel = "claude-haiku-5-5") }
        // 저장된 이름 규칙도 고른 엔진까지 그대로 전달된다.
        assertEquals("CLAUDE/claude-haiku-5-5/2", namer.suggest(image, "", listOf("가", "나")).suggestion.title)

        assertEquals(
            listOf(Triple(Engine.GEMINI, "g-dummy", "gemini-flash-latest"), Triple(Engine.CLAUDE, "c-dummy", "claude-haiku-5-5")),
            created,
        )
    }

    @Test fun missingKey_isAnAuthError() = runTest {
        repo.setApiKey(ApiKeyType.CLAUDE, "c-dummy") // 고른 엔진(Gemini)의 키는 없다
        try {
            namer.suggest(image, "")
            fail("키가 없으면 실패해야 한다")
        } catch (e: ApiError.Auth) {
            assertTrue(created.isEmpty())
        }
    }

    @Test fun sameSettings_reuseTheSameEngine() = runTest {
        repo.setApiKey(ApiKeyType.GEMINI, "g-dummy")
        repeat(3) { namer.suggest(image, "") }
        assertEquals(1, created.size)
    }

    /** 미리보기 도중 설정에서 키를 고치면, 다시 시도할 때 새 키를 써야 한다. */
    @Test fun changedKey_isPickedUpOnTheNextRequest() = runTest {
        repo.setApiKey(ApiKeyType.GEMINI, "wrong")
        namer.suggest(image, "")
        repo.setApiKey(ApiKeyType.GEMINI, "right")
        namer.suggest(image, "")
        assertEquals(listOf("wrong", "right"), created.map { it.second })
    }
}
