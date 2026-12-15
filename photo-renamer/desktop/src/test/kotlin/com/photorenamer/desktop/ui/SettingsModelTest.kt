package com.photorenamer.desktop.ui

import com.photorenamer.app.gemini.GeminiModelInfo
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.Engine
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.app.testing.ReverseBase64Cipher
import com.photorenamer.desktop.shell.SendTo
import com.photorenamer.desktop.store.DesktopSettings
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsModelTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file: Path get() = tmp.root.toPath().resolve("settings.json")
    private val sendToDir: Path get() = tmp.root.toPath().resolve("SendTo")
    private val exe: Path get() = tmp.root.toPath().resolve("PhotoRenamer.exe")

    @After fun tearDown() = scope.cancel()

    private fun settings(cipher: SecretCipher? = ReverseBase64Cipher()) = DesktopSettings(file, cipher)

    private fun model(
        settings: DesktopSettings = settings(),
        sendTo: SendTo? = null,
        models: suspend (String) -> List<GeminiModelInfo> = { emptyList() },
    ) = SettingsModel(settings, sendTo, scope, listGeminiModels = models)

    @Test fun savedKey_isStoredEncrypted_andOnlyReportedAsStored() = runBlocking {
        val m = model()
        assertEquals(emptySet<ApiKeyType>(), m.storedKeys.value)

        m.saveKey(ApiKeyType.GEMINI, "my-secret-key").join()

        assertEquals(setOf(ApiKeyType.GEMINI), m.storedKeys.value)
        assertEquals("키를 저장했어요.", m.message.value)
        assertFalse(Files.readString(file).contains("my-secret-key"))
        assertEquals("다음에 켜도 남아 있다", setOf(ApiKeyType.GEMINI), model().storedKeys.value)
    }

    @Test fun clearingAKey_removesIt() = runBlocking {
        val m = model()
        m.saveKey(ApiKeyType.CLAUDE, "k").join()

        m.saveKey(ApiKeyType.CLAUDE, null).join()

        assertEquals(emptySet<ApiKeyType>(), m.storedKeys.value)
        assertEquals("키를 지웠어요.", m.message.value)
    }

    @Test fun saveKey_whenItCannotBeEncrypted_saysSo_andKeepsNothing() = runBlocking {
        val broken = object : SecretCipher {
            override fun encrypt(plain: String): String = error("암호화 실패")
            override fun decrypt(enc: String): String = error("복호화 실패")
        }
        val m = model(settings(broken))

        m.saveKey(ApiKeyType.GEMINI, "my-secret-key").join()

        assertEquals("키를 저장하지 못했어요. 프로그램을 다시 켠 뒤 한 번 더 시도해 주세요.", m.message.value)
        assertEquals(emptySet<ApiKeyType>(), m.storedKeys.value)
        assertFalse(Files.exists(file) && Files.readString(file).contains("my-secret-key"))
    }

    @Test fun withoutCipher_keysLastOnlyForThisRun() = runBlocking {
        val m = model(settings(cipher = null))
        assertFalse(m.keepsKeys)

        m.saveKey(ApiKeyType.GEMINI, "my-secret-key").join()

        assertEquals(setOf(ApiKeyType.GEMINI), m.storedKeys.value)
        assertFalse(Files.exists(file) && Files.readString(file).contains("my-secret-key"))
        assertEquals(emptySet<ApiKeyType>(), model(settings(cipher = null)).storedKeys.value)
    }

    @Test fun update_isPersisted() = runBlocking {
        val m = model()

        m.update { it.copy(engine = Engine.CLAUDE, extraInstruction = "제목은 영어로") }.join()

        assertEquals(Engine.CLAUDE, m.state.value.engine)
        val reread = settings().settings.first()
        assertEquals(Engine.CLAUDE to "제목은 영어로", reread.engine to reread.extraInstruction)
    }

    @Test fun rules_canBeAddedEditedRemoved() = runBlocking {
        val m = model()

        m.addRule("영수증은 가게 이름 뒤에 금액을 붙인다").join()
        m.addRule("  여행 사진은   도시 이름으로 시작한다 ").join()
        m.addRule("영수증은 가게 이름 뒤에 금액을 붙인다.").join()
        assertEquals(listOf("영수증은 가게 이름 뒤에 금액을 붙인다", "여행 사진은 도시 이름으로 시작한다"), m.state.value.titleRules)

        m.replaceRule("여행 사진은 도시 이름으로 시작한다", "여행 사진은 나라 이름으로 시작한다").join()
        m.removeRule("영수증은 가게 이름 뒤에 금액을 붙인다").join()

        assertEquals(listOf("여행 사진은 나라 이름으로 시작한다"), m.state.value.titleRules)
        assertEquals(listOf("여행 사진은 나라 이름으로 시작한다"), settings().titleRules())
    }

    @Test fun setSendTo_installsAndRemovesTheLink() = runBlocking {
        val sendTo = SendTo(sendToDir, exe) { link, _ -> Files.write(link, byteArrayOf(1)) }
        val m = model(sendTo = sendTo)
        assertTrue(m.sendToAvailable)
        assertFalse(m.sendToOn.value)

        m.setSendTo(true).join()

        assertTrue(m.sendToOn.value)
        assertTrue(Files.exists(sendTo.link))

        m.setSendTo(false).join()

        assertFalse(m.sendToOn.value)
        assertFalse(Files.exists(sendTo.link))
    }

    @Test fun setSendTo_whenTheLinkCannotBeMade_saysSo() = runBlocking {
        val m = model(sendTo = SendTo(sendToDir, exe) { _, _ -> error("만들 수 없음") })

        m.setSendTo(true).join()

        assertFalse(m.sendToOn.value)
        assertEquals("'보내기' 메뉴에 넣지 못했어요.", m.message.value)
    }

    @Test fun anExistingLink_isShownAsOn() {
        val sendTo = SendTo(sendToDir, exe) { link, _ -> Files.write(link, byteArrayOf(1)) }
        sendTo.install()

        assertTrue(model(sendTo = sendTo).sendToOn.value)
        assertFalse(model(sendTo = null).sendToAvailable)
    }

    @Test fun loadGeminiModels_needsAKeyFirst() = runBlocking {
        val asked = mutableListOf<String>()
        val m = model(models = { asked += it; listOf(GeminiModelInfo("gemini-flash-latest", "Flash")) })

        m.loadGeminiModels().join()

        assertEquals("먼저 Gemini API 키를 저장해 주세요.", m.message.value)
        assertEquals(emptyList<String>(), asked)

        m.saveKey(ApiKeyType.GEMINI, "k1").join()
        m.loadGeminiModels().join()

        assertEquals(listOf("k1"), asked)
        assertEquals(listOf("gemini-flash-latest"), m.geminiModels.value.map { it.id })
    }
}
