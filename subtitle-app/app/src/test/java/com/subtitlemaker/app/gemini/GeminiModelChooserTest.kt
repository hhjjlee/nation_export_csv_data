package com.subtitlemaker.app.gemini

import com.subtitlemaker.app.net.ApiError
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GeminiModelChooserTest {
    private val gone = "This model models/gemini-2.5-flash is no longer available to new users. " +
        "Please update your code to use models/gemini-3.5-flash-lite for the latest features and improvements."

    // 설정에 남은 옛 모델이 종료됐으면 기본 모델(gemini-flash-latest)로 바꿔 이어서 하고, 바뀐 것을 알린다.
    @Test fun retiredModel_switchesToDefault_andReports() = runTest {
        val replaced = mutableListOf<Pair<String, String>>()
        val chooser = GeminiModelChooser("gemini-2.5-flash") { old, new -> replaced += old to new }
        val tried = mutableListOf<String>()
        val result = chooser.run { m ->
            tried += m
            if (m == "gemini-2.5-flash") throw ApiError.ModelUnavailable(gone)
            "ok:$m"
        }
        assertEquals("ok:gemini-flash-latest", result)
        assertEquals(listOf("gemini-2.5-flash", "gemini-flash-latest"), tried)
        assertEquals("gemini-flash-latest", chooser.current)
        assertEquals(listOf("gemini-2.5-flash" to "gemini-flash-latest"), replaced)
    }

    // 기본 모델마저 막혔으면 Google 오류 문구가 추천한 모델을 쓴다.
    @Test fun defaultAlsoRetired_usesGoogleSuggestion() = runTest {
        val chooser = GeminiModelChooser("gemini-flash-latest")
        val result = chooser.run { m ->
            if (m == "gemini-flash-latest") throw ApiError.ModelUnavailable(gone)
            "ok:$m"
        }
        assertEquals("ok:gemini-3.5-flash-lite", result)
        assertEquals("gemini-3.5-flash-lite", chooser.current)
    }

    // 다음 청크부터는 바뀐 모델로 바로 부른다(같은 404를 되풀이하지 않는다).
    @Test fun laterCalls_useReplacedModelDirectly() = runTest {
        val chooser = GeminiModelChooser("gemini-2.5-flash")
        chooser.run { m -> if (m == "gemini-2.5-flash") throw ApiError.ModelUnavailable(gone) else m }
        val tried = mutableListOf<String>()
        chooser.run { m -> tried += m; m }
        assertEquals(listOf("gemini-flash-latest"), tried)
    }

    @Test fun noCandidateLeft_rethrows_withoutLooping() {
        val chooser = GeminiModelChooser("gemini-2.5-flash")
        val tried = mutableListOf<String>()
        assertThrows(ApiError.ModelUnavailable::class.java) {
            runBlocking { chooser.run<String> { m -> tried += m; throw ApiError.ModelUnavailable(gone) } }
        }
        assertEquals(listOf("gemini-2.5-flash", "gemini-flash-latest", "gemini-3.5-flash-lite"), tried)
    }

    @Test fun otherErrors_doNotSwitchModel() {
        val chooser = GeminiModelChooser("gemini-2.5-flash")
        assertThrows(ApiError.Auth::class.java) { runBlocking { chooser.run<String> { throw ApiError.Auth(403) } } }
        assertEquals("gemini-2.5-flash", chooser.current)
    }
}
