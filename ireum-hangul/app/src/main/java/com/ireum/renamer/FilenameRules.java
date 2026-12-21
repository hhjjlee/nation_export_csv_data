package com.ireum.renamer;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class FilenameRules {
    private static final String[] COMPOUND = {
            ".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst", ".tar.lz", ".nii.gz"
    };
    private static final int MAX_EXTENSION = 16;
    /**
     * 기기·메신저가 만드는 이름: 글자 뒤에 번호나 식별자만 이어진다(DSC00123, IMG-20240101-WA0001, IMG_E1234).
     * 번호가 글자에 바로 붙은 이름도 글자만 번역하도록 나눈다. 뒤에 설명이 붙은 이름(IMG_1234_해변)은 해당하지 않는다.
     * 글자 하나짜리 머리말(P1000123)은 품번·문서 번호와 구별할 수 없어 넣지 않는다.
     */
    private static final String TAIL = "(?:[ _.\\-](?:[A-Za-z]{1,3}\\d+|\\d+|\\(\\d+\\)))*";
    private static final Pattern DEVICE = Pattern.compile("(?i)(?:(IMG)([ _\\-]?)(E?\\d{3,}" + TAIL + ")"
            + "|(VID|PXL|MVIMG|PANO|BURST|DSCN|DSCF|DSC|IMAG|GOPR|PICT|MOV|MVI|DJI)([ _\\-]?)(\\d{3,}" + TAIL + "))");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern RESERVED = Pattern.compile("[\\p{Cc}\\\\/:*?\"<>|]");
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern SEPARATORS = Pattern.compile("[_.]+|(?<=\\p{L})-+(?=\\p{L})");
    private static final Pattern CAMEL = Pattern.compile("(?<=\\p{Ll})(?=\\p{Lu})|(?<=[A-Z])(?=[A-Z][a-z])");
    private static final String NUMBER = "(?:\\d+(?:[.\\-]\\d+)*|\\(\\d+\\)|\\[\\d+\\])";
    private static final Pattern WHATSAPP = Pattern.compile("(?i)(WhatsApp (?:Image|Video|Audio|Document|PTT))"
            + "( \\d{4}-\\d{2}-\\d{2} at \\d{1,2}[.:]\\d{2}[.:]\\d{2}(?: ?(?:AM|PM))?(?: \\(\\d+\\))?)");
    private static final Pattern LEADING = Pattern.compile("^(?:" + NUMBER + "[ _\\-]+)+");
    private static final Pattern TRAILING = Pattern.compile("(?:[ _\\-]+" + NUMBER + ")+$|\\(\\d+\\)$");

    private FilenameRules() {
    }

    static String extension(String name) {
        if (name == null) {
            return "";
        }
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return "";
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (String compound : COMPOUND) {
            if (name.length() > compound.length() && lower.endsWith(compound)) {
                return name.substring(name.length() - compound.length());
            }
        }
        String tail = name.substring(dot);
        return looksLikeExtension(tail) ? tail : "";
    }

    /**
     * 마지막 마침표 뒤가 확장자처럼 보이는지. 확장자 없는 이름("Dr. Kim notes")의 마침표 뒤를 확장자로 보면
     * 그 부분이 번역에서 빠진 채 그대로 붙어 버린다. 확장자에는 공백이 없고 길지 않다.
     */
    private static boolean looksLikeExtension(String tail) {
        if (tail.length() > MAX_EXTENSION + 1) {
            return false;
        }
        for (int i = 1; i < tail.length(); i++) {
            char c = tail.charAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                return false;
            }
        }
        return true;
    }

    static String stem(String name) {
        return name == null ? "" : name.substring(0, name.length() - extension(name).length());
    }

    static String completeName(String stem, String extension) {
        return stem + extension;
    }

    static String validationError(String stem, String extension) {
        if (stem == null || stem.trim().isEmpty()) {
            return "파일 이름을 입력하세요.";
        }
        if (stem.equals(".") || stem.equals("..") || stem.endsWith(".") || !stem.equals(stem.trim())) {
            return "이름 앞뒤의 공백과 끝의 마침표를 지워 주세요.";
        }
        String full = completeName(stem, extension);
        if (RESERVED.matcher(full).find()) {
            return "파일 이름에 사용할 수 없는 문자가 있어요.  \\ / : * ? \" < > |";
        }
        if (full.getBytes(StandardCharsets.UTF_8).length > 255) {
            return "확장자를 포함한 파일 이름이 너무 길어요. 이름을 줄여 주세요.";
        }
        return null;
    }

    static String title(String stem) {
        Parts parts = new Parts(stem);
        String spaced = SEPARATORS.matcher(parts.text).replaceAll(" ");
        return compact(CAMEL.matcher(spaced).replaceAll(" "));
    }

    /** 번역하지 않고 그대로 두는 앞쪽 번호·날짜. */
    static String prefixOf(String stem) {
        return new Parts(stem).prefix;
    }

    /** 번역하지 않고 그대로 두는 뒤쪽 번호·날짜. */
    static String suffixOf(String stem) {
        return new Parts(stem).suffix;
    }

    static String translatedStem(String originalStem, String translated) {
        if (translated == null) {
            throw new IllegalArgumentException("번역 결과가 비어 있어요.");
        }
        Parts parts = new Parts(originalStem);
        String title = compact(RESERVED.matcher(translated).replaceAll(" "));
        title = title.replaceAll("[. ]+$", "");
        if (title.isEmpty()) {
            throw new IllegalArgumentException("새 이름이 비어 있어요. 번역과 규칙을 확인하세요.");
        }
        return Normalizer.normalize(parts.prefix + title + parts.suffix, Normalizer.Form.NFC);
    }

    /**
     * 내용을 보고 지은 [title]로 만든 새 이름. 번호·날짜는 [translatedStem]처럼 그대로 붙인다.
     * 원래 이름에 글자가 하나도 없으면(20240101_123456) 통째로 뒤에 남긴다. 그러지 않으면 비슷한 사진의 이름이 겹친다.
     */
    static String describedStem(String originalStem, String title) {
        if (LETTER.matcher(new Parts(originalStem).text).find()) {
            return translatedStem(originalStem, title);
        }
        return Normalizer.normalize(translatedStem("", title) + "_" + originalStem.trim(), Normalizer.Form.NFC);
    }

    private static String compact(String value) {
        return SPACE.matcher(value).replaceAll(" ").trim();
    }

    // Keep identifiers on the outside of the text sent to the translation model.
    private static final class Parts {
        final String prefix;
        final String text;
        final String suffix;

        Parts(String stem) {
            Matcher device = DEVICE.matcher(stem);
            if (device.matches()) {
                int group = device.group(1) != null ? 1 : 4;
                String separator = device.group(group + 1);
                prefix = "";
                text = device.group(group);
                suffix = (separator.isEmpty() ? "_" : separator) + device.group(group + 2);
                return;
            }
            Matcher chat = WHATSAPP.matcher(stem);
            if (chat.matches()) {
                prefix = "";
                text = chat.group(1);
                suffix = chat.group(2);
                return;
            }
            Matcher head = LEADING.matcher(stem);
            int start = head.find() ? head.end() : 0;
            Matcher tail = TRAILING.matcher(stem);
            int end = tail.find() ? tail.start() : stem.length();
            if (end <= start || stem.substring(start, end).trim().isEmpty()) {
                start = 0;
                end = stem.length();
            }
            prefix = stem.substring(0, start);
            text = stem.substring(start, end);
            suffix = stem.substring(end);
        }
    }
}
