package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

public class TitleDictionaryTest {
    @Test public void tables_haveNoDuplicateOrBlankEntries() {
        for (String[][] table : new String[][][] {TitleDictionary.ENGLISH, TitleDictionary.ANY_LANGUAGE}) {
            Set<String> seen = new HashSet<>();
            for (String[] entry : table) {
                assertEquals(2, entry.length);
                String key = TitleDictionary.key(entry[0]);
                assertFalse("빈 키: " + entry[0], key.isEmpty());
                assertTrue("중복 항목: " + entry[0], seen.add(key));
                assertFalse("빈 값: " + entry[0], entry[1].trim().isEmpty());
            }
        }
    }

    @Test public void values_areAlreadyValidKoreanFileNames() {
        for (String[][] table : new String[][][] {TitleDictionary.ENGLISH, TitleDictionary.ANY_LANGUAGE}) {
            for (String[] entry : table) {
                assertNull("파일 이름으로 쓸 수 없음: " + entry[1], FilenameRules.validationError(entry[1], ""));
                assertEquals("앞뒤 공백/이중 공백: " + entry[1], entry[1].trim().replaceAll(" +", " "), entry[1]);
                assertEquals(entry[1], KoreanTitle.refine(entry[1]));
            }
        }
    }

    @Test public void englishEntries_doNotLeakIntoOtherLanguages() {
        assertEquals("영수증", TitleDictionary.lookup("receipt", null));
        assertEquals("영수증", TitleDictionary.lookup("Receipt", "en"));
        assertNull(TitleDictionary.lookup("receipt", "de"));
        assertEquals("영수증", TitleDictionary.lookup("Quittung", "de"));
    }

    @Test public void key_ignoresCaseSpacingAndApostropheStyle() {
        assertEquals(TitleDictionary.key("Capture d'écran"), TitleDictionary.key("capture d’écran"));
        assertEquals(TitleDictionary.key("Screen Shot"), TitleDictionary.key("screen-shot"));
    }
}
