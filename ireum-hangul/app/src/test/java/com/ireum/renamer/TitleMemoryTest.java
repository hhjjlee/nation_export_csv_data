package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Map;
import java.util.TreeMap;
import org.junit.Test;

public class TitleMemoryTest {
    private final Map<String, String> data = new TreeMap<>();
    private final TitleMemory memory = new TitleMemory(new TitleMemory.Store() {
        @Override public String get(String key) { return data.get(key); }
        @Override public void put(String key, String value) { data.put(key, value); }
        @Override public Map<String, String> all() { return new TreeMap<>(data); }
    });

    @Test public void plainNames_areRememberedExactlyAsBefore() {
        memory.remember("Family Dinner", "en", "가족 저녁 식사");
        assertEquals("가족 저녁 식사", memory.recall("Family Dinner", "en"));
        assertNull(memory.recall("Family Dinner", "fr"));
        assertNull(memory.recall("Family Lunch", "en"));
        // 예전 저장 형식 그대로라서 이미 저장된 기억도 계속 쓸 수 있다.
        assertEquals("가족 저녁 식사", data.get("en\nFamily Dinner"));
    }

    @Test public void numberedNames_generalizeToTheNextNumber() {
        memory.remember("Receipt_20240101", "en", "영수증_20240101");
        assertEquals("영수증_20240102", memory.recall("Receipt_20240102", "en"));
        assertEquals("영수증_20240101", memory.recall("Receipt_20240101", "en"));
        assertNull(memory.recall("Receipt_20240102", "fr"));
        assertNull(memory.recall("Invoice_20240102", "en"));
    }

    @Test public void cameraCodes_generalizeToo() {
        memory.remember("DSC00123", "", "우리 강아지_00123");
        assertEquals("우리 강아지_00999", memory.recall("DSC00999", ""));
    }

    @Test public void changedNumbers_areRememberedForThatNameOnly() {
        memory.remember("Receipt_20240101", "en", "영수증 모음_1");
        assertEquals("영수증 모음_1", memory.recall("Receipt_20240101", "en"));
        assertNull(memory.recall("Receipt_20240102", "en"));
    }

    @Test public void titleMatching_ignoresCaseAndSeparators() {
        memory.remember("Summer Trip 1", "en", "여름 여행 1");
        // 번호 앞의 구분 문자는 새 파일의 것을 그대로 쓴다.
        assertEquals("여름 여행_2", memory.recall("summer-trip_2", "en"));
    }

    @Test public void myDictionaryEntries_applyToEveryLanguageAndNumber() {
        memory.add("Grandma House", "외갓집");
        assertEquals("외갓집", memory.recall("Grandma House", "en"));
        assertEquals("외갓집_7", memory.recall("grandma_house_7", "fr"));
        assertEquals("외갓집", memory.recall("Grandma House", null));
    }

    @Test public void languageSpecificMemory_winsOverMyDictionary() {
        memory.add("Receipt", "영수증");
        memory.remember("Receipt", "en", "결제 영수증");
        assertEquals("결제 영수증", memory.recall("Receipt", "en"));
        assertEquals("영수증", memory.recall("Receipt", "fr"));
    }

    @Test public void invalidNames_areNotRemembered() {
        memory.remember("Receipt_1", "en", "영수증/1");
        memory.add("Bad", "a:b");
        memory.add("   ", "빈 제목");
        assertTrue(data.isEmpty());
    }

    @Test public void displayText_showsTheOriginalTitleAndLanguage() {
        memory.remember("Receipt_20240101", "en", "영수증_20240101");
        memory.add("Grandma House", "외갓집");
        TitleMemory.Entry[] entries = memory.entries();
        assertEquals(2, entries.length);
        for (TitleMemory.Entry entry : entries) {
            if (entry.language.isEmpty()) {
                assertEquals("grandma house", entry.original);
                assertEquals("외갓집", entry.korean);
            } else {
                assertEquals("en", entry.language);
                assertEquals("receipt", entry.original);
                assertEquals("영수증", entry.korean);
            }
        }
    }
}
