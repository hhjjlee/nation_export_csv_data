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
        /**
         * Windows에서는 사용자 계정에 묶인 DPAPI로 잠그되, 그 기능을 쓸 수 없는 Windows(드물게 DPAPI 라이브러리가 없거나
         * 막힌 환경)에서도 프로그램이 죽지 않도록 AES 키 파일로 물러선다. 그 밖의 운영체제에서는 처음부터 AES 키 파일을 쓴다.
         */
        fun forThisComputer(dir: File): SecretBox {
            val aes = AesSecretBox(File(dir, "key.bin"))
            return if (System.getProperty("os.name").orEmpty().startsWith("Windows")) FallbackSecretBox(DpapiSecretBox(), aes) else aes
        }
    }
}

/**
 * 1차 금고로 잠그고 풀되, 1차 금고가 아예 작동하지 않으면(예: Windows인데 DPAPI 라이브러리를 못 불러옴) 조용히 2차 금고로
 * 물러선다. 2차 금고로 잠근 값에는 [TAG]를 붙여, 다음에 열 때 어느 금고로 잠갔는지 알 수 있게 한다.
 * 표시가 없는 값은 1차 금고로 잠근 것으로 보고 1차로 연다(이전 버전이 저장한 값과도 호환된다).
 */
class FallbackSecretBox(private val primary: SecretBox, private val fallback: SecretBox) : SecretBox {
    override fun seal(plain: String): String = try {
        primary.seal(plain)
    } catch (_: Throwable) {
        // 네이티브 라이브러리를 못 불러오는 등 어떤 문제로도 저장이 막히면 안 되므로 Throwable까지 받는다.
        TAG + fallback.seal(plain)
    }

    override fun open(sealed: String): String? =
        if (sealed.startsWith(TAG)) {
            fallback.open(sealed.removePrefix(TAG))
        } else {
            try {
                primary.open(sealed)
            } catch (_: Throwable) {
                null
            }
        }

    private companion object {
        const val TAG = "aes:"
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
