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

    /** 사전에 있는 이름이면 그 한글 이름, 없으면 null(번역기에 맡긴다). */
    String curated(String tag) {
        return TitleDictionary.lookup(words, tag);
    }

    static String refine(String translated) {
        String text = Normalizer.normalize(translated, Normalizer.Form.NFC)
                .replaceAll("[\\s\\p{Z}]+", " ").trim();
        if (text.length() > 2 && ((text.startsWith("\"") && text.endsWith("\""))
                || (text.startsWith("“") && text.endsWith("”")))) {
            text = text.substring(1, text.length() - 1).trim();
        }
        text = text.replace('（', '(').replace('）', ')').replace("，", ", ")
                .replace('［', '[').replace('］', ']').replaceAll("[。．]+$", "")
                .replaceAll("[\\s\\p{Z}]+", " ").trim();
        return text.replaceAll(" +([,.)\\]])", "$1")
                .replaceAll("([(\\[]) +", "$1")
                .replaceAll("([가-힣]) (을|를|의|에서|으로|에게|은|는)(?= |$)", "$1$2")
                .replace("스크린 샷", "화면 캡처")
                .replace("스크린샷", "화면 캡처")
                .replace("캡쳐", "캡처")
                .replace("여름 휴가", "여름휴가")
                .replace("가족 사진", "가족사진");
    }
}
