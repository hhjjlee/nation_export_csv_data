package com.photorenamer.desktop.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class DpapiTest {
    private val onWindows = System.getProperty("os.name").startsWith("Windows")

    @Test fun dpapi_roundTrips() {
        assumeTrue(onWindows)
        val cipher = DpapiCipher()

        for (secret in listOf("AIza-secret-123", "sk-ant-한글도-😀", "x".repeat(500))) assertEquals(secret, cipher.decrypt(cipher.encrypt(secret)))
    }

    @Test fun dpapi_outputDiffersFromInput() {
        assumeTrue(onWindows)
        val enc = DpapiCipher().encrypt("AIza-secret-123")

        assertFalse(enc.contains("AIza"))
        assertFalse(String(java.util.Base64.getDecoder().decode(enc), Charsets.ISO_8859_1).contains("secret"))
    }

    @Test fun dpapi_ofGarbage_fails() {
        assumeTrue(onWindows)

        assertNull(runCatching { DpapiCipher().decrypt("AAAA") }.getOrNull())
    }

    @Test fun platformCipher_onWindows_works() {
        assumeTrue(onWindows)

        assertNotNull(platformCipher())
    }

    @Test fun platformCipher_offWindows_isNull() {
        assertNull(platformCipher("Linux"))
        assertNull(platformCipher("Mac OS X"))
    }
}
