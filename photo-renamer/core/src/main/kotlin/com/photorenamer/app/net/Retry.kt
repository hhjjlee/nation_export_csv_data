package com.photorenamer.app.net

import kotlinx.coroutines.delay

/**
 * 일시적인 오류(한도 초과·서버·네트워크)만 지수 백오프로 다시 시도한다.
 * 서버가 [maxWaitMs]보다 오래 기다리라고 하면(하루 한도가 끝난 경우 등) 기다리지 않고 바로 알린다.
 */
suspend fun <T> withRetry(
    maxAttempts: Int = 4,
    baseDelayMs: Long = 2_000,
    maxWaitMs: Long = 60_000,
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
            if (wait > maxWaitMs) throw e
            sleep(wait)
        }
    }
}
