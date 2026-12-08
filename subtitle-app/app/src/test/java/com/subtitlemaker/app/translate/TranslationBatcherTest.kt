package com.subtitlemaker.app.translate

import com.subtitlemaker.app.model.TokenUsage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class TranslationBatcherTest {
    @Test fun missingIds_retriedOnceOnlyForMissing() = runTest {
        val fake = FakeTranslator(responses = listOf(mapOf(0 to "a"), mapOf(1 to "b")))
        val got = mutableMapOf<Int, String>()
        TranslationBatcher.translateAll(segs(2), fake, onBatch = { m, _ -> got += m })
        assertEquals(mapOf(0 to "a", 1 to "b"), got)
        assertEquals(listOf(listOf(0, 1), listOf(1)), fake.calls.map { c -> c.map { it.id } })
    }

    @Test fun stillMissingAfterRetry_leftNull() = runTest {
        val fake = FakeTranslator(responses = listOf(mapOf(0 to "a"), emptyMap()))
        val got = mutableMapOf<Int, String>()
        var usage = TokenUsage.ZERO
        TranslationBatcher.translateAll(segs(2), fake, onBatch = { m, u -> got += m; usage += u })
        assertEquals(mapOf(0 to "a"), got)
        assertEquals(2, fake.calls.size)
        assertEquals(TokenUsage(2, 2), usage)
    }

    @Test fun blocked_splitsBatchInHalf() = runTest {
        val fake = FakeTranslator(blockWhenContains = 2)
        val got = mutableMapOf<Int, String>()
        TranslationBatcher.translateAll(segs(4), fake, batchSize = 4, onBatch = { m, _ -> got += m })
        assertEquals(setOf(0, 1, 3), got.keys)
        assertEquals(listOf(listOf(0, 1, 2, 3), listOf(0, 1), listOf(2, 3), listOf(2), listOf(3)), fake.calls.map { c -> c.map { it.id } })
    }

    @Test fun onlyUntranslated_sent_andContextFromPreviousBatch() = runTest {
        val fake = FakeTranslator()
        val batches = mutableListOf<Set<Int>>()
        TranslationBatcher.translateAll(segs(14, translated = setOf(0, 1)), fake, batchSize = 6, onBatch = { m, _ -> batches += m.keys })
        assertEquals(listOf((2..7).toList(), (8..13).toList()), fake.calls.map { c -> c.map { it.id } })
        assertEquals(listOf(0, 1), fake.contexts[0].map { it.id })
        assertEquals((3..7).toList(), fake.contexts[1].map { it.id })
        assertEquals(ContextLine(7, "s7", "ko7"), fake.contexts[1].last())
        assertEquals(listOf((2..7).toSet(), (8..13).toSet()), batches)
    }
}
