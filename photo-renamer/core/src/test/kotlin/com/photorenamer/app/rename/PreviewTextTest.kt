package com.photorenamer.app.rename

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 미리보기 화면의 문구: 이름을 바꾸는 사진과 사본으로 저장하는 사진이 섞일 수 있다. */
class PreviewTextTest {
    @Test fun confirm_whenEveryPhotoIsRenamed_readsAsBefore() {
        assertEquals("3장 이름 바꾸기", PreviewText.confirm(renames = 3, copies = 0))
    }

    @Test fun confirm_whenEveryPhotoIsSavedAsACopy() {
        assertEquals("2장 저장", PreviewText.confirm(renames = 0, copies = 2))
    }

    @Test fun confirm_whenMixed_countsBoth() {
        assertEquals("5장 이름 바꾸기·저장", PreviewText.confirm(renames = 3, copies = 2))
    }

    @Test fun confirm_whenNothingIsIncluded() {
        assertEquals("바꿀 사진이 없어요", PreviewText.confirm(renames = 0, copies = 0))
    }

    @Test fun working_saysWhatIsBeingDone() {
        assertEquals("이름을 바꾸는 중…", PreviewText.working(renames = 3, copies = 0))
        assertEquals("사본을 저장하는 중…", PreviewText.working(renames = 0, copies = 2))
        assertEquals("이름을 바꾸고 사본을 저장하는 중…", PreviewText.working(renames = 3, copies = 2))
    }

    @Test fun copyNotice_isAbsentWhenEveryPhotoHasItsOriginal() {
        assertNull(PreviewText.copyNotice(copies = 0, fullAccess = true))
        assertNull(PreviewText.copyNotice(copies = 0, fullAccess = false))
    }

    @Test fun copyNotice_saysWhereCopiesGo() {
        assertEquals(
            "갤러리에 원본이 없는 2장은 'Pictures/사진 이름 정리'에 새 이름으로 저장돼요.",
            PreviewText.copyNotice(copies = 2, fullAccess = true),
        )
    }

    /** 사진을 일부만 볼 수 있어서 원본을 못 찾았을 수 있으면, 어떻게 하면 되는지도 알려 준다. */
    @Test fun copyNotice_withoutFullAccess_addsHowToAvoidCopies() {
        assertEquals(
            "갤러리에 원본이 없는 1장은 'Pictures/사진 이름 정리'에 새 이름으로 저장돼요. " +
                "모든 사진 접근을 허용하면 갤러리 사진은 사본 없이 이름만 바꿀 수 있어요.",
            PreviewText.copyNotice(copies = 1, fullAccess = false),
        )
    }
}
