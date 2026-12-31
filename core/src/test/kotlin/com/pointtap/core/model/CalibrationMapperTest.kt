package com.pointtap.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationMapperTest {

    @Test
    fun mapsAllFourSkewedCornersToUnitSquareCorners() {
        val profile = CalibrationProfile(
            topLeft = NormalizedPoint(0.20f, 0.25f),
            topRight = NormalizedPoint(0.75f, 0.20f),
            bottomRight = NormalizedPoint(0.82f, 0.78f),
            bottomLeft = NormalizedPoint(0.18f, 0.72f),
            calibratedAtMs = 1L,
        )
        val mapper = CalibrationMapper(profile)

        val tl = mapper.mapToScreen(profile.topLeft)
        val tr = mapper.mapToScreen(profile.topRight)
        val br = mapper.mapToScreen(profile.bottomRight)
        val bl = mapper.mapToScreen(profile.bottomLeft)

        assertEquals(0f, tl.x, 1e-3f)
        assertEquals(0f, tl.y, 1e-3f)
        assertEquals(1f, tr.x, 1e-3f)
        assertEquals(0f, tr.y, 1e-3f)
        assertEquals(1f, br.x, 1e-3f)
        assertEquals(1f, br.y, 1e-3f)
        assertEquals(0f, bl.x, 1e-3f)
        assertEquals(1f, bl.y, 1e-3f)
    }

    @Test
    fun degenerateQuadFallsBackToBoundingBoxWithoutCrashing() {
        val tiny = CalibrationProfile(
            topLeft = NormalizedPoint(0.5f, 0.5f),
            topRight = NormalizedPoint(0.51f, 0.5f),
            bottomRight = NormalizedPoint(0.51f, 0.51f),
            bottomLeft = NormalizedPoint(0.5f, 0.51f),
            calibratedAtMs = 1L,
        )
        assertFalse(CalibrationMapper.isValidQuad(tiny.topLeft, tiny.topRight, tiny.bottomRight, tiny.bottomLeft))
        val mapper = CalibrationMapper(tiny)
        val mapped = mapper.mapToScreen(NormalizedPoint(0.505f, 0.505f))
        assertTrue(mapped.x in 0f..1f && mapped.y in 0f..1f)
    }

    @Test
    fun sensitivityScalesAroundScreenCenterAndClamps() {
        val mapper = CalibrationMapper(CalibrationProfile.DEFAULT)
        val nearRight = NormalizedPoint(0.65f, 0.51f)
        val normal = mapper.mapToScreen(nearRight, sensitivity = 1.0f)
        val high = mapper.mapToScreen(nearRight, sensitivity = 1.8f)

        assertTrue(high.x > normal.x)
        assertEquals(0.5f, mapper.mapToScreen(NormalizedPoint(0.5f, 0.51f), sensitivity = 1.8f).x, 1e-3f)
        assertEquals(1f, mapper.mapToScreen(NormalizedPoint(0.95f, 0.5f), sensitivity = 1.8f).x, 1e-4f)
    }
}
