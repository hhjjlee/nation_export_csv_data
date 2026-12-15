package com.photorenamer.app.rename

import com.photorenamer.app.media.ImageUnreadable
import com.photorenamer.app.media.NotAnImage
import com.photorenamer.app.net.ApiError

const val AUTH_MESSAGE = "API 키가 올바르지 않아요. 설정에서 확인해 주세요."

/** 사용자에게 그대로 보여 줄 말을 이미 골라 담은 오류. 파일을 다루는 쪽이 이유를 가장 잘 알 때 쓴다. */
class UserFacingError(val text: String, cause: Throwable? = null) : Exception(text, cause)

/** 사용자에게 보여 줄 오류 문구. */
fun Throwable.messageKo(): String = when (this) {
    is UserFacingError -> text
    is ApiError.Auth -> AUTH_MESSAGE
    is ApiError.RateLimited -> "요청 한도를 넘었어요. 잠시 후 다시 시도해 주세요."
    is ApiError.Server -> "AI 서버에 문제가 있어요. 잠시 후 다시 시도해 주세요."
    is ApiError.Blocked -> "AI가 이 사진의 처리를 거절했어요. 이름을 직접 적을 수 있어요."
    is ApiError.Network -> "인터넷 연결을 확인한 뒤 다시 시도해 주세요."
    is ApiError.BadResponse -> "AI의 답을 이해하지 못했어요. 다시 시도해 주세요."
    is ImageUnreadable -> "사진을 열 수 없어요."
    is NotAnImage -> "이미지 파일이 아니라서 저장하지 않았어요."
    is SecurityException -> "이 사진을 수정할 권한이 없어요."
    else -> "문제가 생겼어요: ${message ?: javaClass.simpleName}"
}
