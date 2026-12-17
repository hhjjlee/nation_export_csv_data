package com.subtitlemaker.app.net

import kotlinx.coroutines.delay

/**
 * 일시적인 오류(한도 초과·서버·네트워크)만 지수 백오프로 다시 시도한다.
 * 인터넷이 끊긴 경우(휴대폰이 와이파이↔데이터를 바꾸거나 잠깐 신호가 없을 때)는 더 오래 기다린다:
 * [networkAttempts]번까지, 한 번에 최대 [maxDelayMs](모두 합쳐 약 3분).
 */
suspend fun <T> withRetry(
    maxAttempts: Int = 4,
    baseDelayMs: Long = 2_000,
    networkAttempts: Int = 8,
    maxDelayMs: Long = 60_000,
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
            val limit = if (e is ApiError.Network) maxOf(maxAttempts, networkAttempts) else maxAttempts
            if (!retryable || attempt >= limit) throw e
            val wait = (e as? ApiError.RateLimited)?.retryAfterMs ?: (baseDelayMs shl (attempt - 1).coerceAtMost(20)).coerceAtMost(maxDelayMs)
            sleep(wait)
        }
    }
}
