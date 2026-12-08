package com.subtitlemaker.app.gemini

import com.subtitlemaker.app.net.ApiError

/**
 * Google이 모델을 내려 404(ModelUnavailable)가 나면 다른 모델로 바꿔 그 자리에서 다시 부른다.
 * 후보 순서: 기본 모델([DEFAULT]) → Google 오류 문구가 추천한 모델. 한 번 실패한 모델은 다시 쓰지 않는다.
 * 바꾼 모델로 성공하면 [onReplaced]로 알려 설정에 저장하게 한다.
 */
class GeminiModelChooser(
    initial: String,
    private val onReplaced: suspend (old: String, new: String) -> Unit = { _, _ -> },
) {
    var current: String = initial
        private set
    private val failed = mutableSetOf<String>()

    suspend fun <T> run(block: suspend (model: String) -> T): T {
        val start = current
        while (true) {
            val model = current
            try {
                val result = block(model)
                if (model != start) onReplaced(start, model)
                return result
            } catch (e: ApiError.ModelUnavailable) {
                failed += model
                current = candidates(e.detail).firstOrNull { it !in failed } ?: throw e
            }
        }
    }

    companion object {
        const val DEFAULT = "gemini-flash-latest"
        private val SUGGESTED = Regex("""use models/([A-Za-z0-9._-]*[A-Za-z0-9])""")

        internal fun candidates(detail: String): List<String> =
            listOfNotNull(DEFAULT, SUGGESTED.find(detail)?.groupValues?.get(1)).distinct()
    }
}
