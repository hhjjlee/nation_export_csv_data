package com.subtitlemaker.app.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 고른 작업들의 이름을 한꺼번에 바꾸는 규칙: 앞·뒤에 붙이기, 찾아 바꾸기, 새 이름 + 번호. 확장자는 그대로. */
class BatchRenameTest {
    @Test fun prefixAndSuffix_keepExtension() =
        assertEquals(listOf("2026_a_ko.mp4", "2026_b_ko.mkv"), BatchRename.apply(listOf("a.mp4", "b.mkv"), RenameRule(prefix = "2026_", suffix = "_ko")))

    @Test fun findAndReplace_removesTag() =
        assertEquals(listOf("clip.mp4"), BatchRename.apply(listOf("clip[1080p].mp4"), RenameRule(find = "[1080p]", replace = "")))

    @Test fun findAndReplace_everyOccurrence() =
        assertEquals(listOf("my trip 1.mp4"), BatchRename.apply(listOf("my_trip_1.mp4"), RenameRule(find = "_", replace = " ")))

    @Test fun newName_numbersInOrder_paddedToTwoDigits() =
        assertEquals(listOf("여행_01.mp4", "여행_02.mp4", "여행_03.avi"), BatchRename.apply(listOf("x.mp4", "y.mp4", "z.avi"), RenameRule(newBase = "여행")))

    @Test fun newName_paddingGrowsWithCount() {
        val out = BatchRename.apply(List(120) { "v$it.mp4" }, RenameRule(newBase = "a"))
        assertEquals("a_001.mp4", out.first())
        assertEquals("a_120.mp4", out.last())
    }

    @Test fun rulesCombine_newNameThenReplaceThenAffixes() =
        assertEquals(listOf("[A] trip-01 end.mp4"), BatchRename.apply(listOf("x.mp4"), RenameRule(newBase = "trip", find = "_", replace = "-", prefix = "[A] ", suffix = " end")))

    @Test fun forbiddenCharacters_becomeUnderscore() =
        assertEquals(listOf("a_b_c.mp4"), BatchRename.apply(listOf("abc.mp4"), RenameRule(find = "b", replace = "_b?")))

    @Test fun emptyResult_keepsOriginalName() =
        assertEquals(listOf("abc.mp4"), BatchRename.apply(listOf("abc.mp4"), RenameRule(find = "abc", replace = "")))

    @Test fun duplicates_getNumberedSuffix() =
        assertEquals(listOf("x.mp4", "x (2).mp4", "x (3).mp4"), BatchRename.apply(listOf("a.mp4", "a.mp4", "a.mp4"), RenameRule(find = "a", replace = "x")))

    @Test fun noExtension_staysWithout() =
        assertEquals(listOf("pre_name"), BatchRename.apply(listOf("name"), RenameRule(prefix = "pre_")))

    @Test fun isEmpty_whenNothingToChange() {
        assertTrue(RenameRule().isEmpty)
        assertTrue(RenameRule(find = "", replace = "x").isEmpty)
        assertFalse(RenameRule(prefix = "x").isEmpty)
        assertFalse(RenameRule(newBase = "trip").isEmpty)
    }
}

class BatchRenameTakenTest {
    @org.junit.Test fun avoidsNamesOfOtherFiles() {
        val out = BatchRename.apply(listOf("a.mp4", "b.mp4"), RenameRule(newBase = "x"), taken = setOf("x_01.mp4", "X_02.MP4"))
        org.junit.Assert.assertEquals(listOf("x_01 (2).mp4", "x_02 (2).mp4"), out)
    }
}
