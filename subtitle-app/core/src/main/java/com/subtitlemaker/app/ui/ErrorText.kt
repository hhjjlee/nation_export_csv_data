package com.subtitlemaker.app.ui

import com.subtitlemaker.app.data.ErrorKind

/** 사용자에게 보여 줄 오류 문구. MISSING_KEY는 [engine](예: "Gemini")을 넣는다. */
fun ErrorKind.messageKo(engine: String? = null): String = when (this) {
    ErrorKind.AUTH -> "API 키가 올바르지 않아요. 설정에서 키를 확인해 주세요."
    ErrorKind.MISSING_KEY -> "설정에서 ${engine ?: "필요한"} API 키를 입력해 주세요."
    ErrorKind.QUOTA -> "사용량 한도를 넘었어요. 잠시 후 다시 시도해 주세요."
    ErrorKind.NETWORK -> "인터넷 연결을 확인한 뒤 다시 시도해 주세요."
    ErrorKind.NO_AUDIO -> "이 동영상에서 소리를 꺼내지 못했어요."
    ErrorKind.STORAGE -> "저장 공간이 부족해요."
    ErrorKind.MODEL_MISSING -> "설정에서 폰 내 받아쓰기 모델을 먼저 내려받아 주세요."
    ErrorKind.MODEL_UNAVAILABLE -> "선택한 모델을 쓸 수 없어요. 설정에서 다른 모델을 골라 주세요."
    ErrorKind.BROKEN_VIDEO -> "동영상 파일이 완전하지 않아요(영상 정보가 없어요). 다운로드가 끝난 파일인지 확인한 뒤 다시 시도해 주세요."
    ErrorKind.BILLING -> "${engine?.let { "$it " } ?: ""}API 크레딧(선불 잔액)이 다 떨어졌어요. " +
        "결제 페이지에서 충전한 뒤 다시 시도하거나, 설정에서 다른 엔진이나 다른 API 키로 바꿔 주세요."
    ErrorKind.SOURCE_MISSING -> "원본 동영상을 찾을 수 없어요. 지워졌거나, 다른 폴더로 옮겨졌거나, 이름이 바뀐 것 같아요. " +
        "이 작업을 지우고 동영상을 다시 가져와 주세요."
    ErrorKind.UNKNOWN -> "알 수 없는 오류가 났어요."
}

/** 잔액 부족 오류의 서버 설명([detail])으로 어느 엔진의 계정인지. 모르면 null. */
fun billingEngineOf(detail: String?): String? {
    val d = detail?.lowercase() ?: return null
    return when {
        "ai.studio" in d || "gemini" in d || "ai studio" in d -> "Gemini"
        "anthropic" in d || "claude" in d -> "Claude"
        "groq" in d -> "Groq"
        else -> null
    }
}

/** 오류 문구 아래에 자세한 설명(서버 설명, 찾은 트랙·실패 이유, 파일 구조 등)도 보여 줄 종류. */
fun ErrorKind.showsDetail(): Boolean =
    this == ErrorKind.UNKNOWN || this == ErrorKind.MODEL_UNAVAILABLE || this == ErrorKind.NO_AUDIO || this == ErrorKind.NETWORK ||
        this == ErrorKind.BROKEN_VIDEO || this == ErrorKind.BILLING || this == ErrorKind.SOURCE_MISSING

