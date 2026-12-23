package com.subtitlemaker.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 받아쓰기·번역 엔진이 공통으로 쓰는 오류 분류. */
sealed class ApiError(msg: String, cause: Throwable? = null) : Exception(msg, cause) {
    class Auth(val code: Int) : ApiError("인증 실패 ($code)")
    class RateLimited(val retryAfterMs: Long?) : ApiError("요청 한도 초과")
    /** [detail]은 서버가 준 설명(예: "This model is currently experiencing high demand."). */
    class Server(val code: Int, val detail: String? = null) :
        ApiError(if (detail.isNullOrBlank()) "서버 오류 ($code)" else "서버 오류 ($code): $detail")
    class Blocked(val reason: String) : ApiError("응답 차단: $reason")
    class Network(cause: Throwable) : ApiError("네트워크 오류: ${cause.message}", cause)
    class BadResponse(val detail: String) : ApiError("잘못된 응답: $detail")
    /** 모델 이름이 없거나 종료된 모델(HTTP 404). [detail]은 서버가 준 설명(대개 대신 쓸 모델 이름이 들어 있다). */
    class ModelUnavailable(val detail: String) : ApiError(detail)
    /**
     * API 계정의 크레딧(선불 잔액)이 떨어졌다(Gemini: HTTP 402, Claude: 400 "credit balance is too low").
     * 계정 전체의 문제라 기다리거나 다른 모델로 바꿔도 같다. [detail]은 서버가 준 설명(충전 안내 주소가 들어 있다).
     */
    class Billing(val code: Int, val detail: String) : ApiError(detail)
}

fun httpError(code: Int, retryAfterHeader: String?, body: String): ApiError = when {
    code == 402 -> ApiError.Billing(code, errorMessageOf(body) ?: "HTTP 402")
    code == 400 && body.contains("credit balance", ignoreCase = true) -> ApiError.Billing(code, errorMessageOf(body) ?: body.take(300))
    code == 401 || code == 403 -> ApiError.Auth(code)
    code == 429 -> ApiError.RateLimited(retryAfterHeader?.trim()?.toLongOrNull()?.times(1000))
    code == 404 -> ApiError.ModelUnavailable(errorMessageOf(body) ?: "HTTP 404")
    code >= 500 -> ApiError.Server(code, errorMessageOf(body))
    else -> ApiError.BadResponse("HTTP $code: ${body.take(300)}")
}

/** Google·OpenAI 형식 오류 본문 {"error":{"message":...}}에서 message를 꺼낸다. */
internal fun errorMessageOf(body: String): String? = runCatching {
    Json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
}.getOrNull()?.takeIf { it.isNotBlank() }
