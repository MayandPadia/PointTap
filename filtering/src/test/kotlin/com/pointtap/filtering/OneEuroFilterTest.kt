package com.pointtap.filtering

import com.pointtap.core.model.NormalizedPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class OneEuroFilterTest {

    @Test
    fun firstSamplePassesThroughUnchanged() {
        val filter = OneEuroFilter(minCutoff = 1.2f, beta = 0.04f)
        assertEquals(0.42f, filter.filter(0.42f, 100L), 1e-6f)
    }

    @Test
    fun reducesJitterWhenHoldingSteady() {
        val filter = OneEuroFilter(minCutoff = 1.0f, beta = 0.02f)
        val raw = listOf(0.50f, 0.53f, 0.47f, 0.52f, 0.48f, 0.53f, 0.47f, 0.51f, 0.49f, 0.52f)
        var t = 0L
        val filtered = raw.map { sample ->
            t += 33L
            filter.filter(sample, t)
        }

        val rawJitter = raw.zipWithNext().sumOf { (a, b) -> abs(b - a).toDouble() }
        val filteredJitter = filtered.zipWithNext().sumOf { (a, b) -> abs(b - a).toDouble() }
        assertTrue("Expected jitter to shrink (raw=$rawJitter, filtered=$filteredJitter)", filteredJitter < rawJitter * 0.45)
    }

    @Test
    fun tracksLargeFastStepQuickly() {
        val filter = OneEuroFilter2D()
        filter.applySmoothingLevel(0.4f)
        filter.filter(NormalizedPoint(0.2f, 0.2f), 0L)
        val afterOne = filter.filter(NormalizedPoint(0.8f, 0.8f), 33L)
        val afterTwo = filter.filter(NormalizedPoint(0.8f, 0.8f), 66L)
        val afterThree = filter.filter(NormalizedPoint(0.8f, 0.8f), 99L)

        assertTrue("Expected quick response on fast jump (afterOne=$afterOne)", afterOne.x > 0.35f)
        assertTrue("Expected rapid convergence by ~100ms (afterThree=$afterThree)", afterThree.x > 0.65f)
        assertTrue(afterTwo.x > afterOne.x)
    }

    @Test
    fun resetClearsPriorHistory() {
        val filter = OneEuroFilter2D()
        filter.filter(NormalizedPoint(0.1f, 0.1f), 0L)
        filter.reset()
        val fresh = filter.filter(NormalizedPoint(0.9f, 0.85f), 100L)
        assertEquals(0.9f, fresh.x, 1e-5f)
        assertEquals(0.85f, fresh.y, 1e-5f)
    }
}
