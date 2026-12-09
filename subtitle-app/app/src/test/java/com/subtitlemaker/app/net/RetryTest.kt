package com.subtitlemaker.app.net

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

    @Test fun serverError_keepsGoogleMessage() {
        val busy = httpError(503, null, """{"error":{"code":503,"message":"This model is currently experiencing high demand.","status":"UNAVAILABLE"}}""")
        assertTrue(busy is ApiError.Server)
        assertEquals(503, (busy as ApiError.Server).code)
        assertTrue(busy.message, busy.message!!.contains("high demand"))
    }

    @Test fun httpError_mapping() {
        assertTrue(httpError(401, null, "") is ApiError.Auth)
        assertTrue(httpError(403, null, "") is ApiError.Auth)
        assertEquals(7_000L, (httpError(429, "7", "") as ApiError.RateLimited).retryAfterMs)
        assertEquals(null, (httpError(429, "soon", "") as ApiError.RateLimited).retryAfterMs)
        assertTrue(httpError(500, null, "") is ApiError.Server)
        assertTrue(httpError(400, null, "bad") is ApiError.BadResponse)
        val gone = httpError(404, null, """{"error":{"code":404,"message":"This model models/x is no longer available."}}""")
        assertEquals("This model models/x is no longer available.", (gone as ApiError.ModelUnavailable).detail)
        assertEquals("HTTP 404", (httpError(404, null, "<html>") as ApiError.ModelUnavailable).detail)
    }
}
