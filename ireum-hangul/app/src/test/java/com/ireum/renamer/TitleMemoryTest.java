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

    @Test public void cameraAndScreenshotNames_areRememberedForThatFileOnly() {
        // 기기가 붙인 이름은 내용을 말해 주지 않는다. 한 장을 고쳤다고 모든 카메라 사진에 같은 이름을 붙이면 안 된다.
        memory.remember("DSC00123", "", "우리 강아지_00123");
        assertEquals("우리 강아지_00123", memory.recall("DSC00123", ""));
        assertNull(memory.recall("DSC00999", ""));
        memory.remember("Screenshot_20240101-120000", "en", "은행 이체 확인_20240101-120000");
        assertNull(memory.recall("Screenshot_20240102-090000", "en"));
        memory.remember("スクリーンショット 2024-01-01", "ja", "지도 2024-01-01");
        assertNull(memory.recall("スクリーンショット 2024-01-02", "ja"));
    }

    @Test public void storedKeys_useOnlyCharactersTheSettingsFileCanHold() {
        memory.remember("Receipt_20240101", "en", "영수증_20240101");
        memory.remember("Family Dinner", "en", "가족 저녁 식사");
        memory.add("Grandma House", "외갓집");
        assertEquals(3, data.size());
        for (String key : data.keySet()) {
            for (char c : key.toCharArray()) {
                assertTrue("제어 문자가 들어간 키", c == '\n' || c >= 0x20);
            }
        }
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

    @Test public void myDictionaryEntriesWithNumbers_applyToThatNameOnly() {
        // "Room 101"의 101은 번호가 아니라 이름의 일부다. 제목만 떼어 "Room 205"에까지 쓰면 안 된다.
        memory.add("Room 101", "101호");
        assertEquals("101호", memory.recall("Room 101", null));
        assertEquals("101호", memory.recall("Room 101", "en"));
        assertNull(memory.recall("Room 205", "en"));
    }

    @Test public void myDictionaryEntriesForDeviceNames_applyToThatNameOnly() {
        memory.add("IMG_0001", "우리 강아지");
        assertEquals("우리 강아지", memory.recall("IMG_0001", "en"));
        assertNull(memory.recall("IMG_0002", "en"));
        memory.add("IMG", "카메라 사진");
        assertNull(memory.recall("IMG_0002", "en"));
        assertEquals("카메라 사진", memory.recall("IMG", null));
    }
}
