package com.ireum.renamer;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 사용자가 고친 이름을 기억해 두었다가 같은 제목에 다시 쓴다.
 *
 * 번호·날짜가 붙은 이름은 제목만 기억한다(카메라·화면 캡처처럼 기기가 붙인 이름은 빼고). "Receipt_20240101 → 영수증_20240101"을 한 번 고치면
 * "Receipt_20240102"에도 "영수증_20240102"가 나온다. 번호를 바꿨거나 앞뒤가 없는 이름은 예전처럼 전체 이름 그대로 기억한다.
 * 언어가 빈 값("")인 항목은 모든 언어에 쓰이며, 사용자가 직접 넣는 "내 사전"이 여기에 저장된다.
 */
final class TitleMemory {
    /** SharedPreferences 같은 저장소. 키·값은 문자열이다. */
    interface Store {
        String get(String key);
        void put(String key, String value);
        Map<String, String> all();
    }

    /** 목록에 보여 줄 한 항목. */
    static final class Entry {
        final String key;
        final String language;
        final String original;
        final String korean;
        final boolean generalized;

        Entry(String key, String language, String original, String korean, boolean generalized) {
            this.key = key;
            this.language = language;
            this.original = original;
            this.korean = korean;
            this.generalized = generalized;
        }
    }

    // 제목 단위 항목은 "언어\n\n제목", 전체 이름 항목은 "언어\n이름"이다. 줄바꿈은 이 앱이 처음부터 키에 써 온 문자라
    // 설정 파일(XML)에 안전하게 저장된다. 다른 제어 문자는 설정 파일을 깨뜨릴 수 있어 쓰지 않는다.
    private static final char TITLE_MARK = '\n';
    private final Store store;

    TitleMemory(Store store) {
        this.store = store;
    }

    String recall(String originalStem, String languageTag) {
        String language = language(languageTag);
        String[] languages = language.isEmpty() ? new String[] {""} : new String[] {language, ""};
        for (String candidate : languages) {
            String exact = store.get(exactKey(candidate, originalStem));
            if (exact != null) {
                return exact;
            }
            String title = store.get(titleKey(candidate, originalStem));
            if (title != null) {
                return FilenameRules.translatedStem(originalStem, title);
            }
        }
        return null;
    }

    void remember(String originalStem, String languageTag, String correctedStem) {
        if (FilenameRules.validationError(correctedStem, "") != null) {
            return;
        }
        String language = language(languageTag);
        String prefix = FilenameRules.prefixOf(originalStem);
        String suffix = FilenameRules.suffixOf(originalStem);
        boolean hasCounters = !prefix.isEmpty() || !suffix.isEmpty();
        if (hasCounters && correctedStem.startsWith(prefix) && correctedStem.endsWith(suffix)
                && correctedStem.length() > prefix.length() + suffix.length()) {
            String title = correctedStem.substring(prefix.length(), correctedStem.length() - suffix.length()).trim();
            // 기기가 붙인 이름(IMG, Screenshot …)은 내용을 말해 주지 않으므로 그 파일 이름에만 기억한다.
            if (!title.isEmpty() && !titleText(originalStem).isEmpty()
                    && !TitleDictionary.isGenerated(FilenameRules.title(originalStem))) {
                store.put(titleKey(language, originalStem), title);
                return;
            }
        }
        store.put(exactKey(language, originalStem), correctedStem);
    }

    /** 모든 언어에 쓰이는 "내 사전" 항목을 넣는다. 쓸 수 없는 이름이면 넣지 않는다. */
    void add(String originalTitle, String korean) {
        String text = titleText(originalTitle);
        String value = korean == null ? "" : korean.trim();
        if (text.isEmpty() || value.isEmpty() || FilenameRules.validationError(value, "") != null) {
            return;
        }
        String name = originalTitle.trim();
        boolean hasCounters = !FilenameRules.prefixOf(name).isEmpty() || !FilenameRules.suffixOf(name).isEmpty();
        // "Room 101"의 번호나 IMG 같은 기기 이름은 다른 파일에 넓혀 쓰면 틀린다. 적은 이름 그대로일 때만 쓴다.
        if (hasCounters || TitleDictionary.isGenerated(FilenameRules.title(name))) {
            store.put(exactKey("", name), value);
        } else {
            store.put(titleKey("", text), value);
        }
    }

    Entry[] entries() {
        List<Entry> entries = new ArrayList<>();
        for (Map.Entry<String, String> item : store.all().entrySet()) {
            String key = item.getKey();
            int separator = key.indexOf('\n');
            if (separator < 0) {
                continue;
            }
            String language = key.substring(0, separator);
            String rest = key.substring(separator + 1);
            boolean generalized = !rest.isEmpty() && rest.charAt(0) == TITLE_MARK;
            entries.add(new Entry(key, language, generalized ? rest.substring(1) : rest, item.getValue(), generalized));
        }
        return entries.toArray(new Entry[0]);
    }

    private static String language(String tag) {
        return tag == null ? "" : tag.toLowerCase(Locale.ROOT);
    }

    private static String exactKey(String language, String stem) {
        return language + "\n" + stem;
    }

    private static String titleKey(String language, String stemOrTitle) {
        return language + "\n" + TITLE_MARK + titleText(stemOrTitle);
    }

    /** 대소문자·구분 문자를 가리지 않는 제목. "summer-trip_2"와 "Summer Trip 1"이 같은 제목이 된다. */
    private static String titleText(String stem) {
        return Normalizer.normalize(FilenameRules.title(stem), Normalizer.Form.NFC).toLowerCase(Locale.ROOT).trim();
    }
}
