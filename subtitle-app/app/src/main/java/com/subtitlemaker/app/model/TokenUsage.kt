package com.subtitlemaker.app.model

/** 입력·출력 토큰 수. Gemini의 thinking 토큰은 출력에 합산한다. */
data class TokenUsage(val input: Long, val output: Long) {
    operator fun plus(o: TokenUsage) = TokenUsage(input + o.input, output + o.output)

    companion object {
        val ZERO = TokenUsage(0, 0)
    }
}
