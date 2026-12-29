package com.subtitlemaker.app.export

import com.subtitlemaker.app.data.Stage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBurnInTest {
    @Test fun finishedSubtitles_areQueuedWhenTheSettingIsOn() {
        assertTrue(AutoBurnIn.shouldQueue(enabled = true, stage = Stage.DONE, lines = 120))
    }

    @Test fun nothingIsQueuedWhenTheSettingIsOff() {
        assertFalse(AutoBurnIn.shouldQueue(enabled = false, stage = Stage.DONE, lines = 120))
    }

    @Test fun jobsThatDidNotFinish_areNotQueued() {
        Stage.entries.filter { it != Stage.DONE }.forEach { stage ->
            assertFalse("$stage", AutoBurnIn.shouldQueue(enabled = true, stage = stage, lines = 120))
        }
    }

    @Test fun aVideoWithNoSubtitleLines_isNotQueued() {
        assertFalse(AutoBurnIn.shouldQueue(enabled = true, stage = Stage.DONE, lines = 0))
    }
}
