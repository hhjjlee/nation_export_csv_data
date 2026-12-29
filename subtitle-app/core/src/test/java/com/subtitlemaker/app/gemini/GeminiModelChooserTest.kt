package com.subtitlemaker.app.gemini

import com.subtitlemaker.app.net.ApiError
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GeminiModelChooserTest {
    // 실제 휴대폰에서 받은 404 문구 그대로.
    private val gone = "This model models/gemini-2.5-flash is no longer available to new users. " +
        "Please update your code to use models/gemini-3.5-flash-lite for the latest features and improvements."
    private fun busy() = ApiError.Server(503, "This model is currently experiencing high demand.")

    // 키로 받은 모델 목록(가상). 이미지·음성·임베딩·Pro는 받아쓰기 후보가 아니다.
    private val listed = listOf(
        "gemini-2.5-flash", "gemini-3.5-flash-lite", "gemini-3.5-flash", "gemini-3.8-flash",
        "gemini-3.8-flash-image", "gemini-3.5-flash-tts", "gemini-3.8-flash-live", "gemini-embedding-001", "gemini-3.8-pro",
    )

    // 설정의 모델이 종료(404)됐으면 Google이 오류 문구로 추천한 모델부터 쓰고, 성공하면 설정에 저장하게 알린다.
    @Test fun retiredModel_triesGoogleSuggestionFirst_andSavesIt() = runTest {
        val replaced = mutableListOf<Pair<String, String>>()
        val chooser = GeminiModelChooser("gemini-2.5-flash", listModels = { listed }) { old, new -> replaced += old to new }
        val tried = mutableListOf<String>()
        val result = chooser.run { m ->
            tried += m
            if (m == "gemini-2.5-flash") throw ApiError.ModelUnavailable(gone)
            "ok:$m"
        }
        assertEquals("ok:gemini-3.5-flash-lite", result)
        assertEquals(listOf("gemini-2.5-flash", "gemini-3.5-flash-lite"), tried)
        assertEquals("gemini-3.5-flash-lite", chooser.current)
        assertEquals(listOf("gemini-2.5-flash" to "gemini-3.5-flash-lite"), replaced)
    }

    // 추천 모델도 붐비면(503) 키로 받은 목록의 Flash 모델을 최신 순으로 시도한다.
    @Test fun busyFallback_movesOnToNewestFlashFromModelList() = runTest {
        val replaced = mutableListOf<Pair<String, String>>()
        val chooser = GeminiModelChooser("gemini-2.5-flash", listModels = { listed }) { old, new -> replaced += old to new }
        val tried = mutableListOf<String>()
        val result = chooser.run { m ->
            tried += m
            when (m) {
                "gemini-2.5-flash" -> throw ApiError.ModelUnavailable(gone)
                "gemini-3.5-flash-lite", "gemini-3.8-flash" -> throw busy()
                else -> "ok:$m"
            }
        }
        assertEquals("ok:gemini-3.5-flash", result)
        assertEquals(listOf("gemini-2.5-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.5-flash"), tried)
        assertEquals(listOf("gemini-2.5-flash" to "gemini-3.5-flash"), replaced)
    }

    // 추천도 없고 목록도 못 받으면 앱에 넣어 둔 기본 후보를 쓴다.
    @Test fun noSuggestion_listUnavailable_usesBuiltInFallbacks() = runTest {
        val chooser = GeminiModelChooser("gemini-2.0-flash", listModels = { throw IOException("offline") })
        val tried = mutableListOf<String>()
        val result = chooser.run { m ->
            tried += m
            if (m == "gemini-2.0-flash") throw ApiError.ModelUnavailable("This model models/gemini-2.0-flash is no longer available.")
            "ok:$m"
        }
        assertEquals("ok:${GeminiModelChooser.DEFAULT}", result)
        assertEquals(listOf("gemini-2.0-flash", GeminiModelChooser.DEFAULT), tried)
    }

    // 모두 실패하면 같은 모델을 되풀이하지 않고 멈추며, 시도한 모델과 오류를 모두 알려 준다(원인을 알 수 있게).
    @Test fun everythingFails_stops_andReportsEachAttempt() {
        val chooser = GeminiModelChooser("gemini-2.5-flash", listModels = { listed })
        val tried = mutableListOf<String>()
        val e = assertThrows(ApiError.ModelUnavailable::class.java) {
            runBlocking {
                chooser.run<String> { m ->
                    tried += m
                    if (m == "gemini-2.5-flash") throw ApiError.ModelUnavailable(gone) else throw busy()
                }
            }
        }
        assertEquals(
            listOf("gemini-2.5-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.5-flash", GeminiModelChooser.DEFAULT),
            tried,
        )
        assertTrue(tried.size <= GeminiModelChooser.MAX_ATTEMPTS)
        tried.forEach { assertTrue(e.detail, it in e.detail) }
        assertTrue(e.detail, "no longer available" in e.detail)
        assertTrue(e.detail, "high demand" in e.detail)
    }

    // 내가 고른 모델이 잠깐 붐빌 때는 이번 작업만 다른 모델로 하고 설정은 바꾸지 않는다.
    @Test fun busyChosenModel_switchesForThisRun_butDoesNotSave() = runTest {
        val replaced = mutableListOf<Pair<String, String>>()
        val chooser = GeminiModelChooser("gemini-3.8-flash", listModels = { listed }) { old, new -> replaced += old to new }
        val result = chooser.run { m -> if (m == "gemini-3.8-flash") throw busy() else "ok:$m" }
        assertEquals("ok:gemini-3.5-flash", result)
        assertEquals("gemini-3.5-flash", chooser.current)
        assertEquals(emptyList<Pair<String, String>>(), replaced)
    }

    @Test fun quotaOnChosenModel_switchesForThisRun() = runTest {
        val chooser = GeminiModelChooser("gemini-3.8-flash", listModels = { listed })
        val result = chooser.run { m -> if (m == "gemini-3.8-flash") throw ApiError.RateLimited(null) else "ok:$m" }
        assertEquals("ok:gemini-3.5-flash", result)
    }

    // 일시적인 오류로만 다 실패했으면 원래 오류(서버 바쁨)를 그대로 올려 보낸다.
    @Test fun busyEverywhere_keepsOriginalErrorKind() {
        val chooser = GeminiModelChooser("gemini-3.8-flash", listModels = { listed })
        assertThrows(ApiError.Server::class.java) { runBlocking { chooser.run<String> { throw busy() } } }
    }

    // 다음 청크부터는 바뀐 모델로 바로 부른다(같은 실패를 되풀이하지 않는다).
    @Test fun laterCalls_useReplacedModelDirectly() = runTest {
        val chooser = GeminiModelChooser("gemini-2.5-flash", listModels = { listed })
        chooser.run { m -> if (m == "gemini-2.5-flash") throw ApiError.ModelUnavailable(gone) else m }
        val tried = mutableListOf<String>()
        chooser.run { m -> tried += m; m }
        assertEquals(listOf("gemini-3.5-flash-lite"), tried)
    }

    // 키·인터넷 문제는 모델을 바꿔도 소용없다: 바로 올려 보낸다.
    @Test fun authAndNetworkErrors_doNotSwitchModel() {
        for (error in listOf(ApiError.Auth(403), ApiError.Network(IOException("down")))) {
            val chooser = GeminiModelChooser("gemini-3.5-flash", listModels = { listed })
            val tried = mutableListOf<String>()
            assertThrows(error.javaClass) { runBlocking { chooser.run<String> { m -> tried += m; throw error } } }
            assertEquals(listOf("gemini-3.5-flash"), tried)
            assertEquals("gemini-3.5-flash", chooser.current)
        }
    }

    // 400은 내가 고른 모델에서는 요청 문제라 그대로 올리고, 대신 쓰던 모델에서는(오디오 미지원 등) 다음 후보로 넘어간다.
    @Test fun badRequest_rethrownOnChosenModel_skippedOnFallback() = runTest {
        val tried = mutableListOf<String>()
        assertThrows(ApiError.BadResponse::class.java) {
            runBlocking { GeminiModelChooser("gemini-3.5-flash", listModels = { listed }).run<String> { m -> tried += m; throw ApiError.BadResponse("HTTP 400: bad") } }
        }
        assertEquals(listOf("gemini-3.5-flash"), tried)

        val chooser = GeminiModelChooser("gemini-2.5-flash", listModels = { listed })
        val result = chooser.run { m ->
            when (m) {
                "gemini-2.5-flash" -> throw ApiError.ModelUnavailable(gone)
                "gemini-3.5-flash-lite" -> throw ApiError.BadResponse("HTTP 400: audio not supported")
                else -> "ok:$m"
            }
        }
        assertEquals("ok:gemini-3.8-flash", result)
    }

    // 잔액 부족은 계정 전체의 문제라 다른 모델로 바꿔도 같다: 바꾸지 않고 바로 알린다.
    @Test fun billing_doesNotSwitchModels() = runTest {
        val chooser = GeminiModelChooser("gemini-2.5-flash", listModels = { listed }) { _, _ -> }
        val tried = mutableListOf<String>()
        try {
            chooser.run { m ->
                tried += m
                throw ApiError.Billing(402, "Your prepayment credits are depleted.")
            }
            fail("잔액 부족은 그대로 올라와야 한다")
        } catch (_: ApiError.Billing) {
        }
        assertEquals(listOf("gemini-2.5-flash"), tried)
    }
}
