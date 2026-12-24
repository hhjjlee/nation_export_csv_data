package com.subtitlemaker.app.ui

import com.subtitlemaker.app.data.ErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorTextTest {
    @Test fun errorMessages_allKorean_nonEmpty() = ErrorKind.entries.forEach {
        val m = it.messageKo()
        assertTrue(m.isNotBlank())
        assertTrue(m.any { c -> c in '가'..'힣' })
    }

    @Test fun missingKey_namesEngine() =
        assertEquals("설정에서 Gemini API 키를 입력해 주세요.", ErrorKind.MISSING_KEY.messageKo("Gemini"))

    @Test fun exactCopy() {
        assertEquals("API 키가 올바르지 않아요. 설정에서 키를 확인해 주세요.", ErrorKind.AUTH.messageKo())
        assertEquals("인터넷 연결을 확인한 뒤 다시 시도해 주세요.", ErrorKind.NETWORK.messageKo())
        assertEquals("설정에서 폰 내 받아쓰기 모델을 먼저 내려받아 주세요.", ErrorKind.MODEL_MISSING.messageKo())
        assertEquals("선택한 모델을 쓸 수 없어요. 설정에서 다른 모델을 골라 주세요.", ErrorKind.MODEL_UNAVAILABLE.messageKo())
        assertEquals("이 동영상에서 소리를 꺼내지 못했어요.", ErrorKind.NO_AUDIO.messageKo())
        assertEquals("동영상 파일이 완전하지 않아요(영상 정보가 없어요). 다운로드가 끝난 파일인지 확인한 뒤 다시 시도해 주세요.", ErrorKind.BROKEN_VIDEO.messageKo())
    }

    // 소리 오류도 무엇을 찾았고 왜 실패했는지 보여 준다(원인을 알 수 있게).
    @Test fun detailShown_forKindsWithUsefulDetail() = assertEquals(
        setOf(ErrorKind.UNKNOWN, ErrorKind.MODEL_UNAVAILABLE, ErrorKind.NO_AUDIO, ErrorKind.NETWORK, ErrorKind.BROKEN_VIDEO, ErrorKind.BILLING, ErrorKind.SOURCE_MISSING),
        ErrorKind.entries.filter { it.showsDetail() }.toSet(),
    )

    // 잔액 부족: 알 수 없는 오류가 아니라 무엇을 해야 하는지 알려 준다(어느 엔진인지 넣는다).
    @Test fun billing_saysCreditsRanOut_andWhatToDo() {
        val m = ErrorKind.BILLING.messageKo("Gemini")
        assertTrue(m, m.contains("Gemini") && m.contains("크레딧") && m.contains("충전"))
        assertTrue(m, m.contains("설정") && m.contains("다른"))
        val plain = ErrorKind.BILLING.messageKo()
        assertTrue(plain, plain.contains("API") && plain.contains("크레딧"))
    }

    @Test fun billingEngine_fromServerMessage() {
        assertEquals("Gemini", billingEngineOf("Your prepayment credits are depleted. Please go to AI Studio at https://ai.studio/projects"))
        assertEquals("Claude", billingEngineOf("Your credit balance is too low to access the Anthropic API."))
        assertEquals(null, billingEngineOf("HTTP 402"))
        assertEquals(null, billingEngineOf(null))
    }
}
