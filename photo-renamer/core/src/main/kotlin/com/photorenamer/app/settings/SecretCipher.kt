package com.photorenamer.app.settings

/** API 키를 디스크에 쓰기 전에 암호화한다. 폰은 Android Keystore, 윈도우는 DPAPI로 구현한다. */
interface SecretCipher {
    fun encrypt(plain: String): String
    fun decrypt(enc: String): String
}
