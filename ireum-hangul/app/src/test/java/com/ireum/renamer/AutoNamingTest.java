package com.ireum.renamer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class AutoNamingTest {
    private static RenameSession.Row row(String name) {
        return new RenameSession.Row(new DocumentFiles.Entry(null, name, false, null), null);
    }

    @Test public void theShareShortcutIsRecognisedByItsComponent() {
        assertTrue(AutoNaming.isAutoShare("com.ireum.renamer.ShareAutoName"));
        assertFalse(AutoNaming.isAutoShare("com.ireum.renamer.MainActivity"));
        assertFalse(AutoNaming.isAutoShare(null));
    }

    @Test public void photosGoToTheAiOnlyWhenItIsReady() {
        RenameSession.Row photo = row("IMG_1.jpg");
        RenameSession.Row document = row("report.pdf");
        List<RenameSession.Row> rows = Arrays.asList(photo, document);
        assertEquals(Arrays.asList(photo), AutoNaming.aiTargets(rows, true));
        assertTrue(AutoNaming.aiTargets(rows, false).isEmpty());
    }

    @Test public void translationTakesEverythingStillWithoutAName() {
        RenameSession.Row named = row("IMG_1.jpg");
        named.proposedStem = "해변 노을_1";
        RenameSession.Row waiting = row("report.pdf");
        RenameSession.Row done = row("IMG_2.jpg");
        done.done = true;
        assertEquals(Arrays.asList(waiting), AutoNaming.translateTargets(Arrays.asList(named, waiting, done)));
    }

    @Test public void namesTheUserTypedAreLeftAlone() {
        RenameSession.Row typed = row("IMG_1.jpg");
        typed.proposedStem = "우리 강아지";
        typed.automatic = false;
        assertTrue(AutoNaming.aiTargets(Arrays.asList(typed), true).isEmpty());
        assertTrue(AutoNaming.translateTargets(Arrays.asList(typed)).isEmpty());
    }
}
