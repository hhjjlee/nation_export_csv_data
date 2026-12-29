package com.subtitlemaker.app.pipeline

import com.subtitlemaker.app.data.ErrorKind
import com.subtitlemaker.app.data.Stage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoResumeTest {
    @Test fun networkFailure_isResumed() = assertTrue(AutoResume.shouldResume(Stage.FAILED, ErrorKind.NETWORK, triesSoFar = 0))

    @Test fun stopsAfterLimit() = assertFalse(AutoResume.shouldResume(Stage.FAILED, ErrorKind.NETWORK, triesSoFar = AutoResume.MAX_TRIES))

    @Test fun otherFailures_areNotResumed() {
        assertFalse(AutoResume.shouldResume(Stage.FAILED, ErrorKind.AUTH, 0))
        assertFalse(AutoResume.shouldResume(Stage.FAILED, ErrorKind.QUOTA, 0))
        assertFalse(AutoResume.shouldResume(Stage.FAILED, null, 0))
    }

    @Test fun cancelledOrDone_areNotResumed() {
        assertFalse(AutoResume.shouldResume(Stage.CANCELLED, ErrorKind.NETWORK, 0))
        assertFalse(AutoResume.shouldResume(Stage.DONE, null, 0))
    }
}
