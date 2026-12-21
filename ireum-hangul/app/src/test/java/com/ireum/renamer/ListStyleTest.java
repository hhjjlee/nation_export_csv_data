package com.ireum.renamer;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ListStyleTest {
    @Test public void storedNumbersKeepTheOldStyles() {
        assertEquals(ListStyle.CARD, ListStyle.from(0));
        assertEquals(ListStyle.COMPACT, ListStyle.from(1));
        assertEquals(ListStyle.COMPARE, ListStyle.from(2));
    }

    @Test public void unknownNumbersFallBackToCards() {
        assertEquals(ListStyle.CARD, ListStyle.from(-1));
        assertEquals(ListStyle.CARD, ListStyle.from(99));
    }

    @Test public void everyStyleHasALabelInOrder() {
        String[] labels = ListStyle.labels();
        assertEquals(ListStyle.values().length, labels.length);
        assertEquals("카드형", labels[0]);
        assertEquals("그리드형 (2열)", labels[ListStyle.GRID.ordinal()]);
        assertEquals("작은 그리드형 (3열)", labels[ListStyle.SMALL_GRID.ordinal()]);
    }

    @Test public void listStylesShowOneFilePerLine() {
        for (ListStyle style : new ListStyle[]{ListStyle.CARD, ListStyle.COMPACT, ListStyle.COMPARE,
                ListStyle.NAMES}) {
            assertEquals(1, style.columns);
            assertEquals(7, style.lineCount(7));
        }
    }

    @Test public void gridsPackFilesIntoLines() {
        assertEquals(0, ListStyle.GRID.lineCount(0));
        assertEquals(1, ListStyle.GRID.lineCount(1));
        assertEquals(2, ListStyle.GRID.lineCount(4));
        assertEquals(3, ListStyle.GRID.lineCount(5));
        assertEquals(2, ListStyle.SMALL_GRID.lineCount(6));
        assertEquals(3, ListStyle.SMALL_GRID.lineCount(7));
    }

    @Test public void lastGridLineHoldsOnlyWhatIsLeft() {
        assertEquals(3, ListStyle.SMALL_GRID.firstIndex(1));
        assertEquals(4, ListStyle.GRID.firstIndex(2));
        assertEquals(3, ListStyle.SMALL_GRID.itemsOnLine(0, 7));
        assertEquals(1, ListStyle.SMALL_GRID.itemsOnLine(2, 7));
        assertEquals(0, ListStyle.SMALL_GRID.itemsOnLine(3, 7));
        assertEquals(2, ListStyle.GRID.itemsOnLine(1, 4));
    }

    @Test public void photoStylesShowPictures() {
        assertEquals(true, ListStyle.GRID.pictures);
        assertEquals(true, ListStyle.PHOTO.pictures);
        assertEquals(false, ListStyle.CARD.pictures);
        assertEquals(1, ListStyle.PHOTO.columns);
    }
}
