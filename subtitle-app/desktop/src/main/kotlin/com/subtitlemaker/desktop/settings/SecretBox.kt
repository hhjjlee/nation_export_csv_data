package com.subtitlemaker.desktop.settings

import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** API 키를 디스크에 평문으로 남기지 않게 잠그고 푼다. 풀지 못하면(다른 사용자·다른 PC·망가짐) null. */
interface SecretBox {
    fun seal(plain: String): String
    fun open(sealed: String): String?

    companion object {
        /** Windows에서는 사용자 계정에 묶인 DPAPI, 그 밖에서는 설정 폴더의 키 파일로 잠근다. */
        fun forThisComputer(dir: File): SecretBox =
            if (System.getProperty("os.name").orEmpty().startsWith("Windows")) DpapiSecretBox() else AesSecretBox(File(dir, "key.bin"))
    }
}

/** Windows DPAPI(CryptProtectData): 이 Windows 사용자 계정으로만 풀 수 있다. */
class DpapiSecretBox : SecretBox {
    override fun seal(plain: String): String =
        Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(plain.toByteArray(Charsets.UTF_8)))

    override fun open(sealed: String): String? = try {
        String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(sealed)), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    } catch (_: UnsatisfiedLinkError) {
        null
    }
}

/** AES-256-GCM. 키는 [keyFile]에 처음 쓸 때 만든다(소유자만 읽게). 결과는 Base64(IV 12바이트 + 암호문). */
class AesSecretBox(private val keyFile: File) : SecretBox {
    private val key: SecretKeySpec by lazy { SecretKeySpec(loadOrCreateKey(), "AES") }

    override fun seal(plain: String): String {
        val iv = ByteArray(IV_SIZE).also { RANDOM.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        return Base64.getEncoder().encodeToString(iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    override fun open(sealed: String): String? = try {
        val bytes = Base64.getDecoder().decode(sealed)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_SIZE)) }
        String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    private fun loadOrCreateKey(): ByteArray {
        if (keyFile.isFile && keyFile.length() == 32L) return keyFile.readBytes()
        keyFile.parentFile?.mkdirs()
        val bytes = ByteArray(32).also { RANDOM.nextBytes(it) }
        keyFile.writeBytes(bytes)
        keyFile.setReadable(false, false)
        keyFile.setReadable(true, true)
        keyFile.setWritable(false, false)
        keyFile.setWritable(true, true)
        return bytes
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        val RANDOM = SecureRandom()
    }
}
