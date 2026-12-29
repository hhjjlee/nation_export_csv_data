package com.subtitlemaker.app.translate

import com.subtitlemaker.app.model.TokenUsage

object Pricing {
    /** 100만 토큰당 (입력, 출력) 달러. */
    private val perMillion = mapOf(
        "claude-opus-5-5" to (4.0 to 20.0),
        "claude-sonnet-5-5" to (2.0 to 10.0),
        "claude-haiku-5-5" to (0.10 to 0.50),
    )

    /** Claude 예상 비용(달러). Gemini 등 표가 없는 모델은 null(토큰 수만 보여 준다). */
    fun claudeUsd(model: String, u: TokenUsage): Double? {
        val (inRate, outRate) = perMillion[model] ?: return null
        return u.input * inRate / 1_000_000 + u.output * outRate / 1_000_000
    }
}
