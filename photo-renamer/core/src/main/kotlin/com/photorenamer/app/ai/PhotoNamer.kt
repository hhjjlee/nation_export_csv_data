package com.photorenamer.app.ai

import com.photorenamer.app.model.TokenUsage

/** AI에 보낼 이미지. 원본을 줄여 압축한 사본의 Base64. */
class EncodedImage(val base64: String, val mimeType: String = "image/jpeg")

/** AI가 지은 제목과, 사진 안에 글자로 적혀 있던 날짜(YYYY-MM-DD, 없으면 null). */
data class Suggestion(val title: String, val contentDate: String?)

data class NamingResult(val suggestion: Suggestion, val usage: TokenUsage)

/** 사진 한 장을 보고 제목을 짓는 엔진. 한 장당 요청 한 번이라 이름이 서로 뒤섞이지 않는다. */
interface PhotoNamer {
    /** [titleRules]는 사용자가 저장해 둔 이름 규칙, [extraInstruction]은 설정에 적은 추가 지시다. */
    suspend fun suggest(image: EncodedImage, extraInstruction: String, titleRules: List<String> = emptyList()): NamingResult
}
