package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class KoreanTitleTest {
    /** 앱이 실제로 거치는 길: 파일 이름 → 제목 → 사전 찾기. */
    private static String curated(String stem, String tag) {
        return new KoreanTitle(FilenameRules.title(stem)).curated(tag);
    }

    // ── 기존 사전 항목은 그대로 ─────────────────────────────────

    @Test public void curated_existingEntriesStillWork() {
        assertEquals("사진", curated("IMG_20240101_123456", null));
        assertEquals("화면 캡처", curated("Screenshot_20240101-120000", "en"));
        assertEquals("화면 캡처", curated("Screen Shot", null));
        assertEquals("여름휴가", curated("Summer Vacation", "en"));
        assertEquals("영수증", curated("receipt", "en"));
        assertEquals("아나 데 아르마스", curated("Ana de Armas", null));
        assertEquals("화면 캡처", curated("スクリーンショット", "ja"));
        assertEquals("여름휴가", curated("夏休み", null));
        assertEquals("회의록", curated("会议纪要", "zh"));
        assertEquals("여름휴가", curated("Vacances d'été", "fr"));
    }

    @Test public void curated_unknownTitlesAreLeftToTheTranslator() {
        assertNull(curated("Quarterly Marketing Plan Review", "en"));
        assertNull(curated("Zzyzx", null));
    }

    @Test public void curated_englishEntriesDoNotApplyToOtherLanguages() {
        assertNull(curated("receipt", "fr"));
    }

    // ── 늘린 사전 ──────────────────────────────────────────────

    @Test public void curated_cameraAndMessengerNames() {
        assertEquals("사진", curated("DSC00123", null));
        assertEquals("사진", curated("IMG-20240101-WA0001", null));
        assertEquals("동영상", curated("VID-20240101-WA0002", null));
        assertEquals("사진", curated("PXL_20240101_123456789", null));
        assertEquals("사진", curated("MVIMG_20240101_120000", null));
        assertEquals("왓츠앱 사진", curated("WhatsApp Image 2024-01-01 at 10.00.00", null));
        assertEquals("화면 캡처", curated("Screenshot from 2024-01-01 12-00-00", "en"));
        assertEquals("화면 녹화", curated("Screen_Recording_20240101", "en"));
        assertEquals("카카오톡 사진", curated("KakaoTalk_Photo_2024-01-01-12-00-00", "en"));
    }

    @Test public void curated_brandNamesAreNotCutAtCapitals() {
        assertEquals("아이폰", curated("iPhone", null));
        assertEquals("유튜브", curated("YouTube", "en"));
        assertEquals("카카오톡", curated("KakaoTalk_20240101", "en"));
        assertEquals("왓츠앱", curated("WhatsApp", "en"));
    }

    @Test public void curated_everydayDocuments() {
        assertEquals("계약서", curated("Contract", "en"));
        assertEquals("이력서", curated("Resume_2024", "en"));
        assertEquals("견적서", curated("Quotation", "en"));
        assertEquals("급여 명세서", curated("Pay Slip", "en"));
        assertEquals("운전면허증", curated("driver license", "en"));
        assertEquals("탑승권", curated("Boarding-Pass", "en"));
    }

    @Test public void curated_ignoresCaseAndSpacing() {
        assertEquals("화면 캡처", curated("SCREEN   shot", null));
        assertEquals("화면 캡처", curated("screen-shot", null));
        assertEquals("회의록", curated("Meeting_Notes", "en"));
    }

    @Test public void curated_otherLanguages() {
        assertEquals("화면 캡처", curated("Captura de pantalla", "es"));
        assertEquals("화면 캡처", curated("Capture d'écran", "fr"));
        assertEquals("화면 캡처", curated("Capture d’écran", "fr"));
        assertEquals("화면 캡처", curated("Bildschirmfoto", "de"));
        assertEquals("화면 캡처", curated("Скриншот", "ru"));
        assertEquals("영수증", curated("領収書", "ja"));
        assertEquals("생일", curated("cumpleaños", "es"));
        assertEquals("결혼식", curated("結婚式", null));
    }

    // ── 번역 흐름 ──────────────────────────────────────────────

    @Test public void needsTranslation_onlyForNonKoreanLetters() {
        assertTrue(new KoreanTitle("Beach Day").needsTranslation());
        assertFalse(new KoreanTitle("해변의 하루").needsTranslation());
        assertFalse(new KoreanTitle("2024 0101").needsTranslation());
    }

    @Test public void complete_putsCountersBack() {
        KoreanTitle title = new KoreanTitle("20240101_Beach_Day_(2)");
        assertEquals("20240101_해변의 하루_(2)", title.complete("해변의 하루"));
    }

    // ── 번역 결과 다듬기 ───────────────────────────────────────

    @Test public void refine_normalizesCommonTranslationArtifacts() {
        assertEquals("화면 캡처", KoreanTitle.refine("스크린 샷"));
        assertEquals("화면 캡처", KoreanTitle.refine("스크린샷"));
        assertEquals("가족사진", KoreanTitle.refine("가족 사진"));
        assertEquals("여름휴가", KoreanTitle.refine("\"여름 휴가\""));
        assertEquals("해변 (여름)", KoreanTitle.refine("해변 （여름）"));
        assertEquals("회의록, 최종", KoreanTitle.refine("회의록，최종"));
    }

    /** 흔한 틀린 표기. 표준 표기는 '캡처'다. */
    @Test public void refine_fixesTheCommonCaptureSpelling() {
        assertEquals("화면 캡처", KoreanTitle.refine("화면 캡쳐"));
        assertEquals("캡처 모음", KoreanTitle.refine("캡쳐 모음"));
    }

    @Test public void refine_dropsTrailingFullStop() {
        assertEquals("오늘의 회의", KoreanTitle.refine("오늘의 회의。"));
    }
}
