package com.photorenamer.app.rename

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorMessagesTest {
    /** 파일을 다루는 쪽이 이미 사용자에게 보일 말을 골라 던진 오류는 그 말 그대로 보여 준다. */
    @Test fun userFacingError_isShownAsWritten() {
        assertEquals("다른 프로그램이 쓰고 있어요.", UserFacingError("다른 프로그램이 쓰고 있어요.").messageKo())
    }
}
