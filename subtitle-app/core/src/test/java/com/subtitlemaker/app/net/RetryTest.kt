package com.subtitlemaker.app.net

import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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

    // 실제 휴대폰에서 받은 Gemini 402 응답 그대로: 선불 크레딧이 다 떨어졌다.
    private val prepaid = """{
  "error": {
    "code": 402,
    "message": "Your prepayment credits are depleted. Please go to AI Studio at https://ai.studio/projects to manage your project and billing. Learn more at https://ai.google.dev/gemini-api/docs/billing#prepay.",
    "status": "RESOURCE_EXHAUSTED"
  }
}"""

    @Test fun http402_isBilling_withGoogleMessage() {
        val e = httpError(402, null, prepaid)
        assertTrue(e is ApiError.Billing)
        assertEquals(402, (e as ApiError.Billing).code)
        assertTrue(e.detail, e.detail.startsWith("Your prepayment credits are depleted."))
    }

    // Anthropic은 잔액이 모자라면 400과 "credit balance is too low"를 준다.
    @Test fun claudeLowCredit_isBilling() {
        val body = """400: {"type":"error","error":{"type":"invalid_request_error","message":"Your credit balance is too low to access the Anthropic API. Please go to Plans & Billing to upgrade or purchase credits."}}"""
        assertTrue(httpError(400, null, body) is ApiError.Billing)
    }

    // 잔액이 없으면 기다려도 소용없으니 다시 시도하지 않는다.
    @Test fun billing_isNotRetried() = runTest {
        var calls = 0
        try {
            withRetry(sleep = {}) {
                calls++
                throw ApiError.Billing(402, "depleted")
            }
            fail("잔액 부족은 그대로 올라와야 한다")
        } catch (_: ApiError.Billing) {
        }
        assertEquals(1, calls)
    }

    @Test fun network_waitsLongerAndCapsAtAMinute() = runTest {
        var n = 0
        val waits = mutableListOf<Long>()
        val e = runCatching { withRetry(sleep = { waits += it }) { n++; throw ApiError.Network(IOException("x")) } }.exceptionOrNull()
        assertTrue(e is ApiError.Network)
        assertEquals(8, n)
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 60_000L, 60_000L), waits)
    }

    @Test fun server_keepsShortBudget() = runTest {
        var n = 0
        runCatching { withRetry(sleep = {}) { n++; throw ApiError.Server(503) } }
        assertEquals(4, n)
    }
}
