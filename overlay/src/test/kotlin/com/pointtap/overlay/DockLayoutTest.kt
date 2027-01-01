package com.pointtap.overlay

import com.pointtap.core.model.DockAction
import com.pointtap.core.model.DockSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DockLayoutTest {

    @Test
    fun dockTabIs64DpOnChosenEdge() {
        val right = DockLayout.tabRect(400f, 800f, DockSide.RIGHT)
        assertEquals(64f, right.width, 0.01f)
        assertEquals(64f, right.height, 0.01f)
        assertTrue(right.right <= 400f)
        assertTrue(right.left > 300f)

        val left = DockLayout.tabRect(400f, 800f, DockSide.LEFT)
        assertEquals(64f, left.width, 0.01f)
        assertTrue(left.left >= 0f && left.left < 20f)
    }

    @Test
    fun gridContainsAllEight72DpButtonsAndHitTestsCleanly() {
        val buttons = DockLayout.gridButtons(400f, 800f, DockSide.RIGHT)
        assertEquals(8, buttons.size)
        buttons.forEach { btn ->
            assertEquals(72f, btn.rect.width, 0.01f)
            assertEquals(72f, btn.rect.height, 0.01f)
            val hit = DockLayout.hitTestButton(btn.rect.centerX, btn.rect.centerY, 400f, 800f, DockSide.RIGHT)
            assertEquals(btn.action, hit)
        }
        assertNull(DockLayout.hitTestButton(10f, 10f, 400f, 800f, DockSide.RIGHT))
        assertEquals(DockAction.PAUSE, buttons.last().action)
    }
}
