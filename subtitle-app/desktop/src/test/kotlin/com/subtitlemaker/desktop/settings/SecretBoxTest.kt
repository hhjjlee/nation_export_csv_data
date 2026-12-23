package com.subtitlemaker.desktop.settings

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretBoxTest {
    private val dir: File = Files.createTempDirectory("secret").toFile()

    /** 늘 실패하는 가짜 1차 금고(DPAPI가 깨진 Windows를 흉내 낸다). */
    private class Broken(private val error: Throwable) : SecretBox {
        override fun seal(plain: String): String = throw error
        override fun open(sealed: String): String? = throw error
    }

    /** 접두사 없는 Base64로 잠그는 가짜 1차 금고(1.0.0이 저장한 DPAPI 값을 흉내 낸다). */
    private class Rot13 : SecretBox {
        override fun seal(plain: String): String =
            java.util.Base64.getEncoder().encodeToString(plain.map { it + 1 }.joinToString("").toByteArray())
        override fun open(sealed: String): String? =
            String(java.util.Base64.getDecoder().decode(sealed)).map { it - 1 }.joinToString("")
    }

    @Test
    fun whenPrimaryCrashesWithLinkageError_sealStillWorks_viaFallback() {
        val box = FallbackSecretBox(Broken(NoClassDefFoundError("no dpapi")), AesSecretBox(File(dir, "k1.bin")))
        val sealed = box.seal("sk-test-123")
        assertTrue("대체 금고로 잠근 값에는 표시가 붙는다", sealed.startsWith("aes:"))
        assertEquals("sk-test-123", box.open(sealed))
    }

    @Test
    fun whenPrimaryCrashesWithUnsatisfiedLink_sealStillWorks() {
        val box = FallbackSecretBox(Broken(UnsatisfiedLinkError("no dpapi")), AesSecretBox(File(dir, "k2.bin")))
        assertEquals("abc", box.open(box.seal("abc")))
    }

    @Test
    fun keptReadingOldUntaggedPrimaryValues_whenPrimaryWorks() {
        val primary = Rot13()
        val box = FallbackSecretBox(primary, AesSecretBox(File(dir, "k3.bin")))
        val old = primary.seal("sk-old") // 표시 없는 1.0.0 값
        assertEquals("sk-old", box.open(old))
    }

    @Test
    fun brokenPrimaryReadingOldValue_returnsNull_doesNotCrash() {
        val box = FallbackSecretBox(Broken(RuntimeException("boom")), AesSecretBox(File(dir, "k4.bin")))
        assertNull(box.open("not-an-aes-tagged-value"))
    }
}
