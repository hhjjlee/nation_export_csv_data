package com.photorenamer.app.ui

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import com.photorenamer.app.settings.ApiKeyType
import com.photorenamer.app.settings.SecretCipher
import com.photorenamer.app.settings.SettingsRepository
import com.photorenamer.app.testing.MainDispatcherRule
import com.photorenamer.app.testing.ReverseBase64Cipher
import com.photorenamer.app.ui.settings.SettingsViewModel
import java.io.File
import java.security.KeyStoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val store by lazy { PreferenceDataStoreFactory.create(scope = ioScope) { File(tmp.root, "s.preferences_pb") } }

    private val created = mutableListOf<SettingsViewModel>()
    private fun vm(cipher: SecretCipher) = SettingsViewModel(SettingsRepository(store, cipher)).also { created += it }

    /** 설정을 지켜보는 일이 완전히 끝난 뒤에 저장소를 닫는다(GalleryViewModelTest와 같은 이유). */
    @After fun tearDown() = runBlocking {
        withTimeout(10_000) {
            created.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() }
            ioScope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test fun saveKey_storesIt_andSaysSo() = runTest {
        val vm = vm(ReverseBase64Cipher())

        vm.saveKey(ApiKeyType.GEMINI, "dummy-value-123")

        assertEquals("키를 저장했어요.", vm.message.filterNotNull().first())
        assertEquals(setOf(ApiKeyType.GEMINI), vm.storedKeys.first { it.isNotEmpty() })
    }

    /** 폰의 키 저장소가 망가져 암호화에 실패해도 앱이 죽지 않고 알려 준다. */
    @Test fun saveKey_whenThePhonesKeyStoreFails_tellsTheUser_insteadOfCrashing() = runTest {
        val broken = object : SecretCipher {
            override fun encrypt(plain: String): String = throw KeyStoreException("키 저장소 오류")
            override fun decrypt(enc: String): String = throw KeyStoreException("키 저장소 오류")
        }
        val vm = vm(broken)

        vm.saveKey(ApiKeyType.GEMINI, "dummy-value-123")

        assertEquals("키를 저장하지 못했어요. 폰을 다시 시작한 뒤 한 번 더 시도해 주세요.", vm.message.filterNotNull().first())
        assertNull(SettingsRepository(store, ReverseBase64Cipher()).apiKey(ApiKeyType.GEMINI))
    }
}
