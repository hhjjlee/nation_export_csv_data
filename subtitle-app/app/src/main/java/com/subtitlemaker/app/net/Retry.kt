package com.subtitlemaker.app.net

import kotlinx.coroutines.delay

/** 일시적인 오류(한도 초과·서버·네트워크)만 지수 백오프로 다시 시도한다. */
suspend fun <T> withRetry(
    maxAttempts: Int = 4,
    baseDelayMs: Long = 2_000,
    sleep: suspend (Long) -> Unit = { delay(it) },
    block: suspend () -> T,
): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: ApiError) {
            val retryable = e is ApiError.RateLimited || e is ApiError.Server || e is ApiError.Network
            attempt++
            if (!retryable || attempt >= maxAttempts) throw e
            val wait = (e as? ApiError.RateLimited)?.retryAfterMs ?: (baseDelayMs shl (attempt - 1))
            sleep(wait)
        }
    }
}
