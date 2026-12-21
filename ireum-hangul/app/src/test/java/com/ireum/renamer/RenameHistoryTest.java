package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class RenameHistoryTest {
    private String saved = "";
    private final RenameHistory history = new RenameHistory(new RenameHistory.Store() {
        @Override public String load() { return saved; }
        @Override public void save(String value) { saved = value; }
    });

    @Test public void newestEntriesComeFirst() {
        history.add(new RenameHistory.Entry(1, "content://a/1", "IMG_1.jpg", "해변_1.jpg"));
        history.add(new RenameHistory.Entry(2, "content://a/2", "IMG_2.jpg", "산_2.jpg"));
        List<RenameHistory.Entry> list = history.list();
        assertEquals(2, list.size());
        assertEquals("산_2.jpg", list.get(0).newName);
        assertEquals("IMG_1.jpg", list.get(1).oldName);
    }

    @Test public void survivesReloadingFromTheStore() {
        history.add(new RenameHistory.Entry(5, "content://a/1", "한글 \"따옴표\".jpg", "b\ttab.jpg"));
        RenameHistory again = new RenameHistory(new RenameHistory.Store() {
            @Override public String load() { return saved; }
            @Override public void save(String value) { saved = value; }
        });
        assertEquals("한글 \"따옴표\".jpg", again.list().get(0).oldName);
        assertEquals("b\ttab.jpg", again.list().get(0).newName);
    }

    @Test public void renamingTheSameFileAgain_keepsBothSteps() {
        history.add(new RenameHistory.Entry(1, "content://a/1", "IMG_1.jpg", "해변.jpg"));
        history.add(new RenameHistory.Entry(2, "content://a/1", "해변.jpg", "바다.jpg"));
        List<RenameHistory.Entry> list = history.list();
        assertEquals(2, list.size());
        assertEquals("해변.jpg", list.get(0).oldName);
    }

    @Test public void listIsCappedAtTheLimit() {
        List<RenameHistory.Entry> many = new java.util.ArrayList<>();
        for (int i = 0; i < RenameHistory.LIMIT + 25; i++) {
            many.add(new RenameHistory.Entry(i, "content://a/" + i, "a" + i + ".jpg", "b" + i + ".jpg"));
        }
        history.addAll(many);
        List<RenameHistory.Entry> list = history.list();
        assertEquals(RenameHistory.LIMIT, list.size());
        assertEquals("b" + (RenameHistory.LIMIT + 24) + ".jpg", list.get(0).newName);
    }

    @Test public void clear_removesEverything() {
        history.add(new RenameHistory.Entry(1, "content://a/1", "a.jpg", "b.jpg"));
        history.clear();
        assertTrue(history.list().isEmpty());
    }

    @Test public void corruptedStore_isTreatedAsEmpty() {
        saved = "{broken";
        assertTrue(history.list().isEmpty());
        history.add(new RenameHistory.Entry(1, "content://a/1", "a.jpg", "b.jpg"));
        assertEquals(1, history.list().size());
    }

    @Test public void undoStem_givesTheOldNameOnlyWhileTheFileStillHasTheNewName() {
        RenameHistory.Entry entry = new RenameHistory.Entry(1, "content://a/1", "IMG_1.jpg", "해변_1.jpg");
        assertEquals("IMG_1", entry.undoStem("해변_1.jpg"));
        // 그 뒤에 또 바꿨거나 다른 파일이면 건드리지 않는다.
        assertEquals(null, entry.undoStem("바다_1.jpg"));
        assertEquals(null, entry.undoStem("IMG_1.jpg"));
        assertEquals(null, entry.undoStem(null));
    }

    @Test public void undoStem_refusesWhatARenameCannotRestore() {
        // 확장자가 달라졌으면 이름만 바꿔서는 되돌릴 수 없다.
        assertEquals(null, new RenameHistory.Entry(1, "content://a/1", "a.png", "b.jpg").undoStem("b.jpg"));
        // 지금은 파일 이름으로 쓸 수 없는 옛 이름.
        assertEquals(null, new RenameHistory.Entry(1, "content://a/1", "a:b.jpg", "b.jpg").undoStem("b.jpg"));
    }

    @Test public void addAll_keepsTheGivenOrderWithTheLastOneNewest() {
        history.addAll(java.util.Arrays.asList(
                new RenameHistory.Entry(7, "content://a/1", "a.jpg", "가.jpg"),
                new RenameHistory.Entry(7, "content://a/2", "b.jpg", "나.jpg")));
        assertEquals("나.jpg", history.list().get(0).newName);
        assertEquals(2, history.list().size());
    }

    @Test public void batches_groupFilesRenamedInOneRun() {
        history.addAll(java.util.Arrays.asList(
                new RenameHistory.Entry(100, "content://a/1", "a.jpg", "가.jpg"),
                new RenameHistory.Entry(100, "content://a/2", "b.jpg", "나.jpg")));
        history.add(new RenameHistory.Entry(200, "content://a/3", "c.jpg", "다.jpg"));
        List<List<RenameHistory.Entry>> batches = RenameHistory.batches(history.list());
        assertEquals(2, batches.size());
        assertEquals(1, batches.get(0).size());
        assertEquals(200, batches.get(0).get(0).time);
        assertEquals(2, batches.get(1).size());
    }

    @Test public void aLargeBatch_staysFullyUndoable() {
        List<RenameHistory.Entry> many = new java.util.ArrayList<>();
        for (int i = 0; i < 1500; i++) {
            many.add(new RenameHistory.Entry(9, "content://a/" + i, "a" + i + ".jpg", "b" + i + ".jpg"));
        }
        history.addAll(many);
        assertEquals(1500, history.list().size());
        assertEquals(1, RenameHistory.batches(history.list()).size());
    }
}
