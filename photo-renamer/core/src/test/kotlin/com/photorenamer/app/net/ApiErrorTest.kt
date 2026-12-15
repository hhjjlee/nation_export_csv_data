package com.photorenamer.app.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiErrorTest {
    @Test fun unauthorizedAndForbiddenAreAuthErrors() {
        assertTrue(httpError(401, null, "") is ApiError.Auth)
        assertTrue(httpError(403, null, "") is ApiError.Auth)
    }

    @Test fun geminiInvalidKeyComesAs400ButIsAnAuthError() {
        val body = """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"reason":"API_KEY_INVALID"}]}}"""
        assertTrue(httpError(400, null, body) is ApiError.Auth)
    }

    @Test fun other400IsBadResponse() = assertTrue(httpError(400, null, """{"error":{"message":"bad image"}}""") is ApiError.BadResponse)

    @Test fun rateLimit_readsRetryAfterHeaderInSeconds() =
        assertEquals(7_000L, (httpError(429, "7", "") as ApiError.RateLimited).retryAfterMs)

    @Test fun rateLimit_readsGeminiRetryDelayFromBody() {
        val body = """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"34s"}]}}"""
        assertEquals(34_000L, (httpError(429, null, body) as ApiError.RateLimited).retryAfterMs)
    }

    @Test fun rateLimit_readsFractionalRetryDelay() =
        assertEquals(1_500L, (httpError(429, null, """{"retryDelay": "1.5s"}""") as ApiError.RateLimited).retryAfterMs)

    @Test fun rateLimit_withoutHintHasNoDelay() = assertEquals(null, (httpError(429, null, "{}") as ApiError.RateLimited).retryAfterMs)

    @Test fun serverErrors() = assertEquals(503, (httpError(503, null, "") as ApiError.Server).code)

    @Test fun otherCodesAreBadResponse() = assertTrue(httpError(404, null, "nope") is ApiError.BadResponse)
}
