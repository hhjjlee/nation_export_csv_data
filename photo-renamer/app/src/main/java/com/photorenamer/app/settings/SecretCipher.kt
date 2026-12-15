package com.photorenamer.app.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretCipher {
    fun encrypt(plain: String): String
    fun decrypt(enc: String): String
}

/**
 * AndroidKeyStore의 AES-256 키로 GCM 암호화한다. 결과는 Base64(IV 12바이트 + 암호문).
 * 풀기에 실패하면 예외를 던지고, 부르는 쪽([SettingsRepository.apiKey])이 '키 없음'으로 다룬다. 풀 때는 키를 새로 만들지 않는다.
 */
class KeystoreCipher : SecretCipher {
    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    /** 폰에 만들어 둔 키. 아직 없으면 null. */
    private fun storedKey(): SecretKey? = (keyStore().getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey

    private fun newKey(): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encryptor(key: SecretKey): Cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }

    override fun encrypt(plain: String): String {
        val cipher = try {
            encryptor(storedKey() ?: newKey())
        } catch (e: GeneralSecurityException) {
            replaceKey()
        } catch (e: ProviderException) {
            replaceKey()
        }
        val iv = cipher.iv
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    /**
     * 폰에 있던 키를 더 쓸 수 없을 때(시스템 복원·업데이트 뒤 드물게 생긴다) 버리고 새로 만든다.
     * 옛 키로 저장해 둔 값은 더 풀 수 없어 '키 없음'으로 보이고, 다시 입력하면 된다.
     * 새 키도 만들 수 없으면 예외가 그대로 나가고, 화면이 저장 실패를 알린다.
     */
    private fun replaceKey(): Cipher {
        try {
            keyStore().deleteEntry(ALIAS)
        } catch (e: Exception) {
            // 지우지 못해도 아래에서 같은 이름으로 새로 만들면 옛 것을 덮어쓴다.
        }
        return encryptor(newKey())
    }

    override fun decrypt(enc: String): String {
        val bytes = Base64.getDecoder().decode(enc)
        val key = storedKey() ?: throw KeyStoreException("저장된 키가 없음")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_SIZE))
        return String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "photo_renamer_api_keys"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
