package com.ireum.renamer;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RenameSessionRowTest {
    private static RenameSession.Row row(String name) {
        return new RenameSession.Row(new DocumentFiles.Entry(null, name, false, null), null);
    }

    @Test public void photosWithoutAName_areSentToTheAi() {
        assertTrue(row("IMG_1.jpg").wantsContentName());
    }

    @Test public void translatedNames_canBeReplacedByTheAi() {
        RenameSession.Row row = row("IMG_1.jpg");
        row.proposedStem = "사진_1";
        row.automatic = true;
        assertTrue(row.wantsContentName());
    }

    @Test public void namesTheUserTyped_areNeverSentOrOverwritten() {
        RenameSession.Row row = row("IMG_1.jpg");
        row.proposedStem = "우리 강아지";
        row.automatic = false;
        assertFalse(row.wantsContentName());
    }

    @Test public void photosTheAiAlreadyNamed_areNotSentAgain() {
        RenameSession.Row row = row("IMG_1.jpg");
        row.proposedStem = "해변 노을_1";
        row.automatic = row.ai = true;
        assertFalse(row.wantsContentName());
    }

    @Test public void finishedRowsAndNonPhotos_areSkipped() {
        RenameSession.Row done = row("IMG_1.jpg");
        done.done = true;
        assertFalse(done.wantsContentName());
        assertFalse(row("report.pdf").wantsContentName());
        assertFalse(row(null).wantsContentName());
    }
}
