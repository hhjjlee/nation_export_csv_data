package com.photorenamer.app.ui

import com.photorenamer.app.ui.gallery.edgeScrollStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 끌어서 고르는 동안 손가락이 목록의 위·아래 끝에 가까우면 목록이 따라 움직인다. */
class EdgeScrollTest {
    private fun step(y: Float) = edgeScrollStep(y = y, height = 1000, edge = 100f, maxStep = 20f)

    @Test fun inTheMiddle_doesNotScroll() {
        assertEquals(0f, step(500f))
        assertEquals(0f, step(100f))
        assertEquals(0f, step(900f))
    }

    @Test fun nearTheBottom_scrollsDown_fasterTheCloserToTheEdge() {
        assertEquals(10f, step(950f))
        assertEquals(20f, step(1000f))
        assertTrue(step(960f) > step(940f))
    }

    @Test fun nearTheTop_scrollsUp() {
        assertEquals(-10f, step(50f))
        assertEquals(-20f, step(0f))
    }

    /** 고른 사진 수를 보여 주는 아래 막대 위까지 손가락이 나가도 가장 빠른 속도를 넘지 않는다. */
    @Test fun beyondTheEdges_staysAtFullSpeed() {
        assertEquals(20f, step(1300f))
        assertEquals(-20f, step(-200f))
    }
}
