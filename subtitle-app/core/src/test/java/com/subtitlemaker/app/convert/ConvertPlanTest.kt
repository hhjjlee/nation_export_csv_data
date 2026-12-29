package com.subtitlemaker.app.convert

import org.junit.Assert.assertEquals
import org.junit.Test

class ConvertPlanTest {
    private fun t(id: Long) = ConvertTask(id, ConvertKind.UPSCALE, "content://v/$id", "v$id.mp4", upscale = 1080)
    private val tasks = listOf(t(1), t(2), t(3), t(4))

    @Test
    fun startsUpToLimitInOrder() {
        assertEquals(listOf(1L, 2L), ConvertPlan.next(tasks, emptySet(), 2).map { it.id })
    }

    @Test
    fun fillsFreeSlotsOnly() {
        assertEquals(listOf(3L), ConvertPlan.next(tasks, setOf(1L, 2L), 3).map { it.id })
        assertEquals(emptyList<Long>(), ConvertPlan.next(tasks, setOf(1L, 2L), 2).map { it.id })
    }

    @Test
    fun cancelledRunningTaskStillHoldsItsSlotUntilItStops() {
        // 9번은 목록에서 빠졌지만(취소) 아직 멈추는 중이다.
        assertEquals(listOf(1L), ConvertPlan.next(tasks, setOf(9L), 2).map { it.id })
    }

    @Test
    fun limitIsClamped() {
        assertEquals(1, ConvertPlan.next(tasks, emptySet(), 0).size)
        assertEquals(ConvertPlan.MAX, ConvertPlan.next(tasks + t(5) + t(6), emptySet(), 99).size)
        assertEquals(2, ConvertPlan.clamp(2))
    }
}
