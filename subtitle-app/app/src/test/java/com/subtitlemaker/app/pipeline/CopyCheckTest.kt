package com.subtitlemaker.app.pipeline

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyCheckTest {
    // 다 복사됐으면(바이트 수가 같으면) 문제없다.
    @Test fun fullCopy_noProblem() = assertNull(CopyCheck.require(copiedBytes = 1_000L, expectedBytes = 1_000L))

    // 원본 크기를 몰라도(공급자가 안 알려줌) 뭔가는 복사됐으면 문제없다고 본다.
    @Test fun unknownExpectedSize_anyNonEmptyCopy_noProblem() = assertNull(CopyCheck.require(copiedBytes = 500L, expectedBytes = -1L))

    // 큰 파일을 복사하다 연결이 끊겨 일부만(0바이트 포함) 복사된 경우를 걸러낸다.
    @Test fun partialCopy_ofHugeFile_isRejected() {
        val tenGB = 10_000_000_000L
        val msg = CopyCheck.require(copiedBytes = 3_200_000_000L, expectedBytes = tenGB)!!
        assertTrue(msg, "3.2GB" in msg)
        assertTrue(msg, "10.0GB" in msg)
    }

    // 빈 파일(0바이트)은 원본 크기를 몰라도 늘 문제다.
    @Test fun emptyFile_isAlwaysRejected() {
        val msg = CopyCheck.require(copiedBytes = 0L, expectedBytes = -1L)!!
        assertTrue(msg, "빈 파일" in msg)
    }

    @Test fun describe_formatsBytesReadably() {
        assertTrue(CopyCheck.describe(1_500_000_000L, 10_000_000_000L), "1.5GB" in CopyCheck.describe(1_500_000_000L, 10_000_000_000L))
        assertTrue(CopyCheck.describe(50_000_000L, -1L), "크기 모름" in CopyCheck.describe(50_000_000L, -1L))
    }
}
