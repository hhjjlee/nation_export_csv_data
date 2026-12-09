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
    ErrorKind.UNKNOWN -> "알 수 없는 오류가 났어요."
}

/** 오류 문구 아래에 자세한 설명(서버 설명, 찾은 트랙·실패 이유, 파일 구조 등)도 보여 줄 종류. */
fun ErrorKind.showsDetail(): Boolean =
    this == ErrorKind.UNKNOWN || this == ErrorKind.MODEL_UNAVAILABLE || this == ErrorKind.NO_AUDIO || this == ErrorKind.NETWORK ||
        this == ErrorKind.BROKEN_VIDEO

