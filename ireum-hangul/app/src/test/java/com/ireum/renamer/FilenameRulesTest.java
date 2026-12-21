package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class FilenameRulesTest {
    // ── 확장자 ───────────────────────────────────────────────

    @Test public void extension_ofOrdinaryFiles() {
        assertEquals(".jpg", FilenameRules.extension("photo.jpg"));
        assertEquals(".JPG", FilenameRules.extension("사진.JPG"));
        assertEquals(".tar.gz", FilenameRules.extension("backup.tar.gz"));
        assertEquals(".jpg", FilenameRules.extension("사진.여행 모음.jpg"));
    }

    @Test public void extension_noneForHiddenOrTrailingDot() {
        assertEquals("", FilenameRules.extension(".hidden"));
        assertEquals("", FilenameRules.extension("end."));
        assertEquals("", FilenameRules.extension("plain"));
        assertEquals("", FilenameRules.extension(null));
    }

    /** 확장자 없는 이름의 마침표 뒤를 확장자로 보면, 이름 일부가 번역에서 빠지고 그대로 붙는다. */
    @Test public void extension_isNotTakenFromTheMiddleOfAnExtensionlessName() {
        assertEquals("", FilenameRules.extension("Dr. Kim notes"));
        assertEquals("", FilenameRules.extension("Meeting v1.2 final notes"));
        assertEquals("", FilenameRules.extension("St. Mary's Church"));
    }

    @Test public void stem_followsExtension() {
        assertEquals("Dr. Kim notes", FilenameRules.stem("Dr. Kim notes"));
        assertEquals("photo", FilenameRules.stem("photo.jpg"));
    }

    // ── 카메라·메신저가 만든 이름 ───────────────────────────────

    /** 번호가 글자에 바로 붙은 카메라 이름은 글자만 번역 대상으로 삼고, 번호는 읽기 좋게 구분해 붙인다. */
    @Test public void cameraCode_withoutSeparator_isSplitIntoTitleAndNumber() {
        assertEquals("DSC", FilenameRules.title("DSC00123"));
        assertEquals("사진_00123", FilenameRules.translatedStem("DSC00123", "사진"));
        assertEquals("사진_1234", FilenameRules.translatedStem("IMG1234", "사진"));
    }

    @Test public void cameraCode_ofMessengers_keepsTheWholeIdentifier() {
        assertEquals("IMG", FilenameRules.title("IMG-20240101-WA0001"));
        assertEquals("사진-20240101-WA0001", FilenameRules.translatedStem("IMG-20240101-WA0001", "사진"));
        assertEquals("VID", FilenameRules.title("VID-20240101-WA0002"));
    }

    @Test public void cameraCode_ofPhones_keepsEditedMarker() {
        assertEquals("IMG", FilenameRules.title("IMG_E1234"));
        assertEquals("사진_E1234", FilenameRules.translatedStem("IMG_E1234", "사진"));
    }

    @Test public void cameraCode_followedByADescription_isLeftAlone() {
        assertEquals("IMG 1234 Beach Day", FilenameRules.title("IMG_1234_Beach_Day"));
        assertEquals("DSC 0001 우리 가족", FilenameRules.title("DSC_0001_우리_가족"));
    }

    @Test public void whatsAppNames_keepTheirDateAndTime() {
        // 대문자 경계에서 쪼개져도("Whats App") 사전은 공백을 보지 않고 찾으므로 날짜·시간만 떨어지면 된다.
        assertEquals("whatsappimage", TitleDictionary.key(FilenameRules.title("WhatsApp Image 2024-01-01 at 10.00.00")));
        assertEquals("왓츠앱 사진 2024-01-01 at 10.00.00",
                FilenameRules.translatedStem("WhatsApp Image 2024-01-01 at 10.00.00", "왓츠앱 사진"));
        assertEquals("whatsappvideo", TitleDictionary.key(FilenameRules.title("WhatsApp Video 2024-01-01 at 10.00.00 (1)")));
    }

    @Test public void ordinaryNames_areNotTreatedAsCameraCodes() {
        assertEquals("Report2024", FilenameRules.title("Report2024"));
        assertEquals("Room101", FilenameRules.title("Room101"));
        assertEquals("ABC123", FilenameRules.title("ABC123"));
    }

    // ── 기존 동작이 그대로인지 ──────────────────────────────────

    @Test public void title_stripsCountersAndSeparators() {
        assertEquals("Summer Vacation", FilenameRules.title("01_Summer_Vacation_(2)"));
        assertEquals("Screenshot", FilenameRules.title("Screenshot_20240101-120000"));
    }

    @Test public void translatedStem_putsCountersBack() {
        assertEquals("01_여름휴가_(2)", FilenameRules.translatedStem("01_Summer_Vacation_(2)", "여름휴가"));
        assertEquals("화면 캡처_20240101-120000", FilenameRules.translatedStem("Screenshot_20240101-120000", "화면 캡처"));
    }

    @Test public void validation_rejectsBadNames() {
        assertNull(FilenameRules.validationError("여름 휴가", ".jpg"));
        assertEquals("파일 이름을 입력하세요.", FilenameRules.validationError("  ", ".jpg"));
        assertEquals("파일 이름에 사용할 수 없는 문자가 있어요.  \\ / : * ? \" < > |",
                FilenameRules.validationError("a/b", ".jpg"));
    }
}
