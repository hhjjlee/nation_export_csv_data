package com.photorenamer.app.net

/** AI 엔진이 공통으로 쓰는 오류 분류. */
sealed class ApiError(msg: String, cause: Throwable? = null) : Exception(msg, cause) {
    class Auth(val code: Int) : ApiError("인증 실패 ($code)")
    class RateLimited(val retryAfterMs: Long?) : ApiError("요청 한도 초과")
    class Server(val code: Int) : ApiError("서버 오류 ($code)")
    class Blocked(val reason: String) : ApiError("응답 차단: $reason")
    class Network(cause: Throwable) : ApiError("네트워크 오류: ${cause.message}", cause)
    class BadResponse(val detail: String) : ApiError("잘못된 응답: $detail")
}

/** Gemini는 기다릴 시간을 헤더가 아니라 본문의 RetryInfo("retryDelay": "34s")로 알려 준다. */
private val RETRY_DELAY = Regex(""""retryDelay"\s*:\s*"(\d+(?:\.\d+)?)s"""")

fun httpError(code: Int, retryAfterHeader: String?, body: String): ApiError = when {
    code == 401 || code == 403 -> ApiError.Auth(code)
    // Gemini는 틀린 키에 400(API_KEY_INVALID)을 돌려준다.
    code == 400 && (body.contains("API_KEY_INVALID") || body.contains("API key not valid")) -> ApiError.Auth(code)
    code == 429 -> ApiError.RateLimited(
        retryAfterHeader?.trim()?.toLongOrNull()?.times(1000)
            ?: RETRY_DELAY.find(body)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1000).toLong() },
    )
    code >= 500 -> ApiError.Server(code)
    else -> ApiError.BadResponse("HTTP $code: ${body.take(300)}")
}
