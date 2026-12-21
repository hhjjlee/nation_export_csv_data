package com.ireum.renamer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.LinkedHashSet;

public class FolderWatchTest {
    @Test public void queryLooksOnlyAtChosenFoldersAfterTheLastLook() {
        assertEquals("bucket_id IN (?,?) AND date_added > ?", FolderWatch.selection(2));
        assertEquals("bucket_id IN (?) AND date_added > ?", FolderWatch.selection(1));
        assertArrayEquals(new String[]{"11", "22", "1700000000"},
                FolderWatch.arguments(new LinkedHashSet<>(Arrays.asList("11", "22")), 1_700_000_000L));
    }

    @Test public void watchingNeedsAndroid7() {
        assertFalse(FolderWatch.supported(23));
        assertTrue(FolderWatch.supported(24));
        assertTrue(FolderWatch.supported(35));
    }

    @Test public void noticeSaysHowManyPhotosWait() {
        assertEquals("새 사진 1장", FolderWatch.title(1));
        assertEquals("새 사진 12장", FolderWatch.title(12));
        assertEquals("눌러서 한글 이름을 지어요. 적용은 확인한 뒤에 해요.", FolderWatch.TEXT);
    }

    @Test public void tooManyPhotosAreCapped() {
        assertEquals(200, FolderWatch.LIMIT);
    }
}
