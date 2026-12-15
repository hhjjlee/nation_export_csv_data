package com.photorenamer.desktop.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileRefTest {
    @Test fun roundTrips_namesWithKoreanEmojiAndSeparators() {
        val refs = listOf(
            FileRef("C:\\Users\\홍길동\\Pictures\\2026 여행 🏖️", "바다 사진 | 1:2%.JPG", 1_765_432_100_123, 4_812_345),
            FileRef("/home/u/사진", "a:b:c.png", 0, 0),
            FileRef("\\\\server\\share\\폴더", "이름+더하기 & 퍼센트%20.webp", Long.MAX_VALUE, Long.MAX_VALUE),
        )

        for (r in refs) assertEquals(r, FileRef.decode(r.encode()))
    }

    @Test fun encode_isTheSameEveryTime_soTheSameFileKeepsItsAddress() {
        val r = FileRef("C:\\사진", "a.jpg", 10, 20)

        assertEquals(r.encode(), r.copy().encode())
    }

    @Test fun decode_ofSomethingElse_isNull() {
        val others = listOf(
            "", "content://media/external/images/media/12", "pcfile:", "pcfile:1:2:a", "pcfile:x:2:a:b", "pcfile:1:y:a:b",
            "pcfile:1:2:a:b:c", "pcfile:1:2:%ZZ:b", "pcfile:1:2::b", "pcfile:1:2:a:",
        )

        for (s in others) assertNull(s, FileRef.decode(s))
    }
}
