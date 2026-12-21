package com.ireum.renamer;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 번역기에 맡기지 않고 정해 둔 한글 이름으로 바로 바꾸는 사전. 제목 전체가 항목과 같을 때만 적용한다
 * (번호·날짜는 따로 떼어 두었다가 다시 붙인다). 비교할 때는 대소문자·공백·붙임표를 보지 않는다.
 * 그래서 "Screen Shot", "screenshot", "iPhone"("i Phone"으로 쪼개져 들어옴)을 한 항목으로 찾는다.
 *
 * 표는 셋이고, 한 제목은 한 표에만 둔다(TitleDictionaryTest가 확인한다).
 * 사람 이름으로 흔하거나 뜻이 둘인 낱말(Bill, Galaxy, Quote …)은 넣지 않는다. 번역기가 문맥 없이도 더 낫다.
 */
final class TitleDictionary {
    /**
     * 기기·앱이 스스로 붙이는 이름과 상표. 원본 언어를 무엇으로 골랐든 같은 뜻이라 항상 적용한다.
     * 이런 제목은 내용을 말해 주지 않으므로, 사용자가 고친 이름을 다른 파일에 넓혀 쓰지 않는다(TitleMemory).
     */
    static final String[][] GENERATED = {
            {"img", "사진"}, {"image", "사진"}, {"photo", "사진"}, {"picture", "사진"}, {"pic", "사진"},
            {"photos", "사진 모음"}, {"images", "사진 모음"}, {"pictures", "사진 모음"}, {"dsc", "사진"}, {"dscn", "사진"},
            {"dscf", "사진"}, {"imag", "사진"}, {"pict", "사진"}, {"pxl", "사진"}, {"mvimg", "사진"},
            {"burst", "연속 촬영"}, {"pano", "파노라마"}, {"panorama", "파노라마"}, {"gopr", "고프로 촬영"}, {"dji", "드론 촬영"},
            {"vid", "동영상"}, {"video", "동영상"}, {"videos", "동영상 모음"}, {"movie", "동영상"}, {"mov", "동영상"},
            {"mvi", "동영상"}, {"clip", "동영상"}, {"screenshot", "화면 캡처"}, {"screenshot from", "화면 캡처"},
            {"screen capture", "화면 캡처"}, {"screen recording", "화면 녹화"}, {"screenrecord", "화면 녹화"},
            {"voice recording", "음성 녹음"}, {"voice memo", "음성 메모"}, {"call recording", "통화 녹음"},
            {"audio", "오디오"}, {"scan", "스캔"}, {"scanned document", "스캔 문서"}, {"document", "문서"}, {"doc", "문서"},
            {"untitled", "제목 없음"}, {"new document", "새 문서"}, {"download", "다운로드"}, {"file", "파일"},
            {"whatsapp", "왓츠앱"}, {"whatsapp image", "왓츠앱 사진"}, {"whatsapp video", "왓츠앱 동영상"},
            {"whatsapp audio", "왓츠앱 오디오"}, {"whatsapp document", "왓츠앱 문서"}, {"kakaotalk", "카카오톡"},
            {"kakaotalk photo", "카카오톡 사진"}, {"kakaotalk video", "카카오톡 동영상"}, {"instagram", "인스타그램"},
            {"facebook", "페이스북"}, {"fb img", "페이스북 사진"}, {"messenger", "메신저"}, {"telegram", "텔레그램"},
            {"snapchat", "스냅챗"}, {"tiktok", "틱톡"}, {"youtube", "유튜브"}, {"twitter", "트위터"}, {"wechat", "위챗"},
            {"zoom", "줌"}, {"skype", "스카이프"}, {"google photos", "구글 포토"}, {"google drive", "구글 드라이브"},
            {"iphone", "아이폰"}, {"ipad", "아이패드"}, {"samsung", "삼성"}, {"スクリーンショット", "화면 캡처"}, {"屏幕截图", "화면 캡처"},
            {"截屏", "화면 캡처"}, {"螢幕截圖", "화면 캡처"}, {"螢幕擷取畫面", "화면 캡처"}, {"captura de pantalla", "화면 캡처"},
            {"captura de tela", "화면 캡처"}, {"captura de ecrã", "화면 캡처"}, {"capture d'écran", "화면 캡처"},
            {"bildschirmfoto", "화면 캡처"}, {"скриншот", "화면 캡처"}, {"снимок экрана", "화면 캡처"},
            {"schermata", "화면 캡처"}, {"schermafbeelding", "화면 캡처"}, {"zrzut ekranu", "화면 캡처"},
            {"ekran görüntüsü", "화면 캡처"}, {"tangkapan layar", "화면 캡처"}, {"ảnh chụp màn hình", "화면 캡처"},
            {"ภาพหน้าจอ", "화면 캡처"}, {"لقطة شاشة", "화면 캡처"}, {"bildschirmaufnahme", "화면 녹화"}, {"写真", "사진"},
            {"照片", "사진"}, {"相片", "사진"}, {"foto", "사진"}, {"fotografía", "사진"}, {"fotografia", "사진"},
            {"фото", "사진"}, {"bild", "사진"}, {"ảnh", "사진"}, {"gambar", "사진"}, {"resim", "사진"},
            {"fotos", "사진 모음"}, {"bilder", "사진 모음"}, {"動画", "동영상"}, {"ビデオ", "동영상"}, {"视频", "동영상"},
            {"影片", "동영상"}, {"видео", "동영상"},
    };

    /** 영어 낱말. 원본 언어를 모르거나 영어일 때만 쓴다. */
    static final String[][] ENGLISH = {
            {"selfie", "셀카"}, {"portrait", "인물 사진"}, {"snapshot", "스냅 사진"}, {"capture", "캡처"}, {"copy", "사본"},
            {"backup", "백업"}, {"draft", "초안"}, {"final", "최종본"}, {"sample", "샘플"}, {"test", "테스트"},
            {"temp", "임시"}, {"profile picture", "프로필 사진"}, {"profile photo", "프로필 사진"}, {"avatar", "아바타"},
            {"logo", "로고"}, {"icon", "아이콘"}, {"wallpaper", "배경화면"}, {"background", "배경"}, {"banner", "배너"},
            {"thumbnail", "썸네일"}, {"invoice", "청구서"}, {"utility bill", "공과금 고지서"}, {"receipt", "영수증"},
            {"contract", "계약서"}, {"agreement", "계약서"}, {"resume", "이력서"}, {"cv", "이력서"},
            {"cover letter", "커버 레터"}, {"report", "보고서"}, {"weekly report", "주간 보고서"},
            {"monthly report", "월간 보고서"}, {"annual report", "연간 보고서"},
            {"quarterly stock inventory report", "분기별 재고 현황 보고서"}, {"meeting notes", "회의록"},
            {"meeting minutes", "회의록"}, {"minutes", "회의록"}, {"agenda", "안건"}, {"project proposal", "프로젝트 제안서"},
            {"proposal", "제안서"}, {"business plan", "사업 계획서"}, {"plan", "계획"}, {"presentation", "발표 자료"},
            {"slides", "슬라이드"}, {"slide", "슬라이드"}, {"spreadsheet", "스프레드시트"}, {"user guide", "사용 안내서"},
            {"user manual", "사용 설명서"}, {"manual", "매뉴얼"}, {"guide", "안내서"}, {"handbook", "핸드북"},
            {"brochure", "안내 책자"}, {"flyer", "전단지"}, {"poster", "포스터"}, {"schedule", "일정표"},
            {"timetable", "시간표"}, {"budget", "예산안"}, {"statement", "명세서"}, {"bank statement", "은행 거래내역서"},
            {"payslip", "급여 명세서"}, {"tax return", "세금 신고서"}, {"certificate", "증명서"}, {"passport", "여권"},
            {"id card", "신분증"}, {"driver license", "운전면허증"}, {"drivers license", "운전면허증"},
            {"driving licence", "운전면허증"}, {"application form", "신청서"}, {"form", "양식"}, {"quotation", "견적서"},
            {"estimate", "견적서"}, {"purchase order", "발주서"}, {"delivery note", "납품서"},
            {"packing list", "포장 명세서"}, {"ticket", "티켓"}, {"boarding pass", "탑승권"}, {"reservation", "예약"},
            {"booking confirmation", "예약 확인서"}, {"order confirmation", "주문 확인서"}, {"note", "메모"},
            {"notes", "메모"}, {"memo", "메모"}, {"todo list", "할 일 목록"}, {"shopping list", "장보기 목록"},
            {"checklist", "체크리스트"}, {"diary", "일기"}, {"journal", "일지"}, {"letter", "편지"}, {"email", "이메일"},
            {"summer vacation", "여름휴가"}, {"family vacation", "가족 여행"}, {"vacation", "휴가"},
            {"vacation photos", "여행 사진"}, {"holiday", "휴가"}, {"trip", "여행"}, {"travel", "여행"},
            {"travel diary", "여행 일기"}, {"road trip", "로드 트립"}, {"family", "가족"}, {"family photo", "가족사진"},
            {"family photos", "가족사진 모음"}, {"friends", "친구들"}, {"birthday", "생일"}, {"birthday party", "생일 파티"},
            {"wedding", "결혼식"}, {"graduation", "졸업식"}, {"party", "파티"}, {"concert", "콘서트"},
            {"christmas", "크리스마스"}, {"new year", "새해"}, {"breakfast", "아침 식사"}, {"lunch", "점심 식사"},
            {"dinner", "저녁 식사"}, {"food", "음식"}, {"sunrise", "일출"}, {"sunset", "일몰"}, {"beach", "해변"},
            {"mountain", "산"}, {"city", "도시"}, {"night", "밤"}, {"baby", "아기"}, {"cat", "고양이"}, {"dog", "강아지"},
            {"ana de armas", "아나 데 아르마스"},
    };

    /** 영어가 아닌 낱말. 원본 언어와 상관없이 쓴다. */
    static final String[][] ANY_LANGUAGE = {
            {"領収書", "영수증"}, {"领收书", "영수증"}, {"收据", "영수증"}, {"recibo", "영수증"}, {"reçu", "영수증"},
            {"quittung", "영수증"}, {"квитанция", "영수증"}, {"ricevuta", "영수증"}, {"請求書", "청구서"}, {"发票", "청구서"},
            {"factura", "청구서"}, {"facture", "청구서"}, {"rechnung", "청구서"}, {"fattura", "청구서"}, {"履歴書", "이력서"},
            {"简历", "이력서"}, {"currículum", "이력서"}, {"curriculum vitae", "이력서"}, {"lebenslauf", "이력서"},
            {"契約書", "계약서"}, {"合同", "계약서"}, {"contrato", "계약서"}, {"contrat", "계약서"}, {"vertrag", "계약서"},
            {"contratto", "계약서"}, {"報告書", "보고서"}, {"报告", "보고서"}, {"informe", "보고서"}, {"rapport", "보고서"},
            {"bericht", "보고서"}, {"relazione", "보고서"}, {"会議議事録", "회의록"}, {"会议纪要", "회의록"}, {"議事録", "회의록"},
            {"会議録", "회의록"}, {"acta de reunión", "회의록"}, {"compte rendu de réunion", "회의록"}, {"夏休み", "여름휴가"},
            {"vacaciones de verano", "여름휴가"}, {"vacances d'été", "여름휴가"}, {"家族旅行", "가족 여행"}, {"家庭旅行", "가족 여행"},
            {"旅行", "여행"}, {"旅游", "여행"}, {"viaje", "여행"}, {"voyage", "여행"}, {"reise", "여행"}, {"誕生日", "생일"},
            {"生日", "생일"}, {"cumpleaños", "생일"}, {"anniversaire", "생일"}, {"geburtstag", "생일"},
            {"compleanno", "생일"}, {"結婚式", "결혼식"}, {"婚礼", "결혼식"}, {"boda", "결혼식"}, {"mariage", "결혼식"},
            {"hochzeit", "결혼식"}, {"matrimonio", "결혼식"}, {"卒業式", "졸업식"}, {"毕业典礼", "졸업식"}, {"graduación", "졸업식"},
            {"abschlussfeier", "졸업식"}, {"家族", "가족"}, {"家庭", "가족"}, {"familia", "가족"}, {"famille", "가족"},
            {"familie", "가족"}, {"famiglia", "가족"}, {"vacaciones", "휴가"}, {"vacances", "휴가"}, {"urlaub", "휴가"},
            {"vacanze", "휴가"},
    };

    private static final Map<String, String> GENERATED_BY_KEY = index(GENERATED);
    private static final Map<String, String> ENGLISH_BY_KEY = index(ENGLISH);
    private static final Map<String, String> ANY_BY_KEY = index(ANY_LANGUAGE);

    private TitleDictionary() { }

    /** 대소문자·공백·붙임표·아포스트로피 모양을 가리지 않고 비교하기 위한 값. */
    static String key(String words) {
        String text = Normalizer.normalize(words, Normalizer.Form.NFC).toLowerCase(Locale.ROOT)
                .replace('\u2019', '\'');
        StringBuilder key = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c) && c != '-' && c != '_') {
                key.append(c);
            }
        }
        return key.toString();
    }

    /** [words]에 대응하는 한글 이름. 없으면 null. [tag]는 원본 언어(모르면 null). */
    static String lookup(String words, String tag) {
        String key = key(words);
        String generated = GENERATED_BY_KEY.get(key);
        if (generated != null) {
            return generated;
        }
        if (tag == null || tag.equals("en")) {
            String english = ENGLISH_BY_KEY.get(key);
            if (english != null) {
                return english;
            }
        }
        return ANY_BY_KEY.get(key);
    }

    /** 기기·앱이 붙인 이름인가. (예: IMG, Screenshot, スクリーンショット, KakaoTalk) */
    static boolean isGenerated(String words) {
        return GENERATED_BY_KEY.containsKey(key(words));
    }

    private static Map<String, String> index(String[][] entries) {
        Map<String, String> map = new HashMap<>(entries.length * 2);
        for (String[] entry : entries) {
            // Map.putIfAbsent는 안드로이드 7(API 24)부터 있다. 이 앱은 안드로이드 6에서도 돈다.
            String key = key(entry[0]);
            if (!map.containsKey(key)) {
                map.put(key, entry[1]);
            }
        }
        return map;
    }
}
