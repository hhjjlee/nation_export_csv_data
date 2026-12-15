package com.photorenamer.app.net

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryTest {
    @Test fun retries_rateLimited_thenSucceeds() = runTest {
        var n = 0
        val waits = mutableListOf<Long>()
        val r = withRetry(sleep = { waits += it }) { if (++n < 3) throw ApiError.RateLimited(null) else "ok" }
        assertEquals("ok", r)
        assertEquals(listOf(2_000L, 4_000L), waits)
    }

    @Test fun rateLimited_usesRetryAfter() = runTest {
        var n = 0
        val waits = mutableListOf<Long>()
        withRetry(sleep = { waits += it }) { if (++n < 2) throw ApiError.RateLimited(7_000) else "ok" }
        assertEquals(listOf(7_000L), waits)
    }

    @Test fun network_isRetried() = runTest {
        var n = 0
        withRetry(sleep = {}) { if (++n < 2) throw ApiError.Network(IOException("x")) else "ok" }
        assertEquals(2, n)
    }

    @Test fun auth_notRetried() {
        var n = 0
        assertThrows(ApiError.Auth::class.java) { runBlocking { withRetry(sleep = {}) { n++; throw ApiError.Auth(401) } } }
        assertEquals(1, n)
    }

    @Test fun blocked_notRetried() {
        var n = 0
        assertThrows(ApiError.Blocked::class.java) { runBlocking { withRetry(sleep = {}) { n++; throw ApiError.Blocked("SAFETY") } } }
        assertEquals(1, n)
    }

    @Test fun gives_up_after_maxAttempts() {
        var n = 0
        assertThrows(ApiError.Server::class.java) { runBlocking { withRetry(sleep = {}) { n++; throw ApiError.Server(503) } } }
        assertEquals(4, n)
    }

    @Test fun httpError_mapping() {
        assertTrue(httpError(401, null, "") is ApiError.Auth)
        assertTrue(httpError(403, null, "") is ApiError.Auth)
        assertEquals(7_000L, (httpError(429, "7", "") as ApiError.RateLimited).retryAfterMs)
        assertEquals(null, (httpError(429, "soon", "") as ApiError.RateLimited).retryAfterMs)
        assertTrue(httpError(500, null, "") is ApiError.Server)
        assertTrue(httpError(400, null, "bad") is ApiError.BadResponse)
    }

    @Test fun rateLimited_withVeryLongWait_isNotRetried() {
        // 하루 한도가 끝난 경우처럼 한참 기다려야 하면 붙잡고 있지 않고 바로 알린다.
        var n = 0
        assertThrows(ApiError.RateLimited::class.java) {
            runBlocking { withRetry(sleep = {}) { n++; throw ApiError.RateLimited(3_600_000) } }
        }
        assertEquals(1, n)
    }
}
