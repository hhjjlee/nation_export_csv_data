package com.photorenamer.desktop.store

import com.photorenamer.app.settings.SecretCipher
import com.sun.jna.platform.win32.Crypt32Util
import java.util.Base64

/**
 * 윈도우의 DPAPI로 암호화한다. 지금 로그인한 윈도우 계정만 풀 수 있어서, 설정 파일을 다른 PC나 다른 계정으로 가져가면 풀리지 않는다.
 * 결과는 Base64. 풀기에 실패하면 예외를 던진다.
 */
class DpapiCipher : SecretCipher {
    override fun encrypt(plain: String): String = Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(plain.toByteArray(Charsets.UTF_8)))

    override fun decrypt(enc: String): String = String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(enc)), Charsets.UTF_8)
}

/** 이 PC에서 쓸 수 있는 암호화. 윈도우가 아니거나 DPAPI가 실제로 돌지 않으면 null(그러면 키를 디스크에 쓰지 않는다). */
fun platformCipher(osName: String = System.getProperty("os.name").orEmpty()): SecretCipher? {
    if (!osName.startsWith("Windows")) return null
    return try {
        DpapiCipher().takeIf { it.decrypt(it.encrypt(PROBE)) == PROBE }
    } catch (e: Exception) {
        null
    } catch (e: LinkageError) {
        null
    }
}

private const val PROBE = "확인"
