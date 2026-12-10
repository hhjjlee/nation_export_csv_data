package com.subtitlemaker.app.gemini

import com.subtitlemaker.app.net.ApiError
import kotlinx.coroutines.CancellationException

/**
 * 고른 Gemini 모델이 계속 실패하면 다른 모델로 바꿔 그 자리에서 다시 부른다.
 *
 * - 바꾸는 경우: 모델 종료(404), 재시도 뒤에도 계속되는 서버 붐빔(5xx)·한도 초과(429),
 *   대신 쓰던 모델이 요청을 받지 못할 때(400). 키·인터넷·안전 차단 문제는 바꿔도 소용없어 그대로 올린다.
 * - 후보 순서: ① 오류 문구가 추천한 모델 → ② 키로 받은 모델 목록의 Flash 모델(새 버전 먼저)
 *   → ③ 앱에 넣어 둔 기본 후보. 한 번 실패한 모델은 다시 쓰지 않고 모두 [MAX_ATTEMPTS]개까지만 시도한다.
 * - 고른 모델이 종료(404)돼 다른 모델로 성공하면 [onReplaced]로 알려 설정에 저장하게 한다.
 *   잠깐 붐빈 것뿐이면 이번 작업에서만 바꾸고 저장하지 않는다.
 * - 모두 실패하면, 고른 모델이 종료된 경우 시도한 모델과 오류를 모두 적은 [ApiError.ModelUnavailable]을,
 *   아니면 고른 모델의 처음 오류를 던진다.
 */
class GeminiModelChooser(
    initial: String,
    private val listModels: suspend () -> List<String> = { emptyList() },
    private val onReplaced: suspend (old: String, new: String) -> Unit = { _, _ -> },
) {
    var current: String = initial
        private set
    private val failed = LinkedHashMap<String, ApiError>()
    private val suggested = mutableListOf<String>()
    private var listed: List<String>? = null

    suspend fun <T> run(block: suspend (model: String) -> T): T {
        val chosen = current
        while (true) {
            val model = current
            try {
                val result = block(model)
                if (model != chosen && failed[chosen] is ApiError.ModelUnavailable) onReplaced(chosen, model)
                return result
            } catch (e: ApiError) {
                if (!switchable(e, isChosen = model == chosen)) throw e
                failed[model] = e
                suggested += suggestionsIn(e)
                current = nextCandidate() ?: throw givenUp(chosen)
            }
        }
    }

    private fun switchable(e: ApiError, isChosen: Boolean): Boolean = when (e) {
        is ApiError.ModelUnavailable, is ApiError.Server, is ApiError.RateLimited -> true
        is ApiError.BadResponse -> !isChosen
        else -> false
    }

    private suspend fun nextCandidate(): String? {
        if (failed.size >= MAX_ATTEMPTS) return null
        suggested.firstOrNull { it !in failed }?.let { return it }
        val fromList = listed ?: try {
            flashModels(listModels())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }.also { listed = it }
        fromList.firstOrNull { it !in failed }?.let { return it }
        return FALLBACKS.firstOrNull { it !in failed }
    }

    private fun givenUp(chosen: String): ApiError {
        val original = failed.getValue(chosen)
        if (original !is ApiError.ModelUnavailable) return original
        val lines = failed.entries.joinToString("\n") { (model, e) -> "• $model: ${describe(e)}" }
        return ApiError.ModelUnavailable("자동으로 다른 모델도 시도했지만 모두 실패했어요.\n$lines")
    }

    companion object {
        const val DEFAULT = "gemini-flash-latest"
        const val MAX_ATTEMPTS = 6

        /** 추천도 목록도 없을 때 쓰는 기본 후보. */
        private val FALLBACKS = listOf(DEFAULT, "gemini-3.5-flash", "gemini-3.5-flash-lite")
        private val SUGGESTED = Regex("""use models/([A-Za-z0-9._-]*[A-Za-z0-9])""")
        private val VERSION = Regex("""^gemini-(\d+(?:\.\d+)*)""")

        /** 받아쓰기·번역에 맞지 않는 모델(이미지·음성 생성, 실시간, 임베딩 등). */
        private val NOT_FOR_TEXT = listOf("image", "tts", "live", "audio", "embedding", "robotics", "computer-use")

        internal fun suggestionsIn(e: ApiError): List<String> {
            val text = (e as? ApiError.ModelUnavailable)?.detail ?: e.message.orEmpty()
            return SUGGESTED.findAll(text).map { it.groupValues[1] }.toList()
        }

        /** 모델 목록에서 Flash 모델만 골라 새 버전 먼저, 같은 버전이면 Lite·미리보기를 뒤로 둔다. */
        internal fun flashModels(ids: List<String>): List<String> = ids
            .filter { it.startsWith("gemini-") && "flash" in it && NOT_FOR_TEXT.none { bad -> bad in it } }
            .distinct()
            .sortedWith(
                Comparator<String> { a, b -> compareVersions(versionOf(b), versionOf(a)) }
                    .thenBy { "lite" in it }
                    .thenBy { "preview" in it || "exp" in it },
            )

        private fun versionOf(id: String): List<Int> =
            VERSION.find(id)?.groupValues?.get(1)?.split('.')?.map { it.toInt() }.orEmpty()

        private fun compareVersions(a: List<Int>, b: List<Int>): Int {
            for (i in 0 until maxOf(a.size, b.size)) {
                val c = (a.getOrNull(i) ?: 0).compareTo(b.getOrNull(i) ?: 0)
                if (c != 0) return c
            }
            return 0
        }

        private fun describe(e: ApiError): String {
            val text = ((e as? ApiError.ModelUnavailable)?.detail ?: e.message.orEmpty()).replace('\n', ' ')
            return if (text.length <= 160) text else text.take(160) + "…"
        }
    }
}
