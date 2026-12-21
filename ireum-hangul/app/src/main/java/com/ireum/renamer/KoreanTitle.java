package com.ireum.renamer;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Separates camera counters and timestamps before translating the complete title. */
final class KoreanTitle {
    private static final String COUNTER = "(?:\\d{1,16}(?:[_.:-]\\d{1,16})*|\\(\\d+\\)|\\[\\d+\\])";
    private static final Pattern PREFIX = Pattern.compile("^(?:" + COUNTER + "[ _.-]+)+");
    private static final Pattern SUFFIX = Pattern.compile("(?:[ _.-]+" + COUNTER + ")+$");
    private static final Pattern FOREIGN = Pattern.compile("[\\p{L}&&[^가-힣ᄀ-ᇿㄱ-ㅎㅏ-ㅣ]]");
    private static final Pattern BREAKS = Pattern.compile("[_\\s]+|(?<=\\p{L})[-.]+(?=\\p{L})");
    private static final Pattern CAMEL = Pattern.compile("(?<=\\p{Ll})(?=\\p{Lu}\\p{Ll})");
    private final String prefix;
    private final String suffix;
    final String words;

    KoreanTitle(String stem) {
        String text = Normalizer.normalize(stem, Normalizer.Form.NFC).trim();
        Matcher first = PREFIX.matcher(text);
        prefix = first.find() ? first.group() : "";
        String remainder = text.substring(prefix.length());
        Matcher last = SUFFIX.matcher(remainder);
        suffix = last.find() ? last.group() : "";
        String title = remainder.substring(0, remainder.length() - suffix.length());
        title = CAMEL.matcher(title).replaceAll(" ");
        words = BREAKS.matcher(title).replaceAll(" ").trim();
    }

    boolean needsTranslation() {
        return FOREIGN.matcher(words).find();
    }

    String complete(String result) {
        return prefix + result + suffix;
    }

    String curated(String tag) {
        String title = words.toLowerCase(Locale.ROOT);
        if (tag == null || tag.equals("en")) {
            switch (title) {
                case "img":
                case "photo":
                case "image": return "사진";
                case "photos": return "사진 모음";
                case "vid":
                case "video": return "동영상";
                case "screenshot":
                case "screen shot": return "화면 캡처";
                case "screen recording": return "화면 녹화";
                case "voice recording": return "음성 녹음";
                case "summer vacation": return "여름휴가";
                case "family vacation": return "가족 여행";
                case "family photo": return "가족사진";
                case "family photos": return "가족사진 모음";
                case "vacation photos": return "여행 사진";
                case "travel diary": return "여행 일기";
                case "meeting notes": 
                case "meeting minutes": return "회의록";
                case "weekly report": return "주간 보고서";
                case "monthly report": return "월간 보고서";
                case "annual report": return "연간 보고서";
                case "quarterly stock inventory report": return "분기별 재고 현황 보고서";
                case "project proposal": return "프로젝트 제안서";
                case "business plan": return "사업 계획서";
                case "user guide": return "사용 안내서";
                case "invoice": return "청구서";
                case "receipt": return "영수증";
                case "ana de armas": return "아나 데 아르마스";
            }
        }
        switch (title) {
            case "スクリーンショット":
            case "屏幕截图":
            case "螢幕截圖": return "화면 캡처";
            case "夏休み":
            case "vacaciones de verano":
            case "vacances d'été": return "여름휴가";
            case "家族旅行":
            case "家庭旅行": return "가족 여행";
            case "会議議事録":
            case "会议纪要": return "회의록";
            default: return null;
        }
    }

    static String refine(String translated) {
        String text = Normalizer.normalize(translated, Normalizer.Form.NFC)
                .replaceAll("[\\s\\p{Z}]+", " ").trim();
        if (text.length() > 2 && ((text.startsWith("\"") && text.endsWith("\""))
                || (text.startsWith("“") && text.endsWith("”")))) {
            text = text.substring(1, text.length() - 1).trim();
        }
        return text.replaceAll(" +([,.)\\]])", "$1")
                .replaceAll("([(\\[]) +", "$1")
                .replaceAll("([가-힣]) (을|를|의|에서|으로|에게|은|는)(?= |$)", "$1$2")
                .replace("스크린 샷", "화면 캡처")
                .replace("스크린샷", "화면 캡처")
                .replace("여름 휴가", "여름휴가")
                .replace("가족 사진", "가족사진");
    }
}
