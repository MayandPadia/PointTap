package com.pointtap.overlay

import com.pointtap.core.model.DockAction
import com.pointtap.core.model.DockSide

data class DpRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(xDp: Float, yDp: Float): Boolean =
        xDp in left..right && yDp in top..bottom
}

data class DockButtonBounds(
    val action: DockAction,
    val label: String,
    val rect: DpRect,
)

/**
 * Single source of truth for Dock tab, 2x4 expanded button grid (72 dp each),
 * and Paused badge geometry/hit-testing in exact dp coordinates.
 */
object DockLayout {

    const val TAB_SIZE_DP = 64f
    const val BUTTON_SIZE_DP = 72f
    const val GAP_DP = 8f
    const val PANEL_PADDING_DP = 8f
    const val PAUSED_BADGE_SIZE_DP = 68f
    const val EDGE_MARGIN_DP = 6f

    private val ORDERED_ACTIONS: List<Pair<DockAction, String>> = listOf(
        DockAction.TAP to "Tap",
        DockAction.LONG_PRESS to "Long",
        DockAction.SCROLL to "Scroll",
        DockAction.DRAG to "Drag",
        DockAction.BACK to "Back",
        DockAction.HOME to "Home",
        DockAction.RECENTS to "Recents",
        DockAction.PAUSE to "Pause",
    )

    fun tabRect(widthDp: Float, heightDp: Float, side: DockSide): DpRect {
        val top = ((heightDp - TAB_SIZE_DP) / 2f).coerceAtLeast(24f)
        val left = if (side == DockSide.LEFT) {
            EDGE_MARGIN_DP
        } else {
            (widthDp - TAB_SIZE_DP - EDGE_MARGIN_DP).coerceAtLeast(0f)
        }
        return DpRect(left, top, left + TAB_SIZE_DP, top + TAB_SIZE_DP)
    }

    fun pausedBadgeRect(widthDp: Float, heightDp: Float, side: DockSide): DpRect {
        val top = ((heightDp - PAUSED_BADGE_SIZE_DP) / 2f).coerceAtLeast(24f)
        val left = if (side == DockSide.LEFT) {
            EDGE_MARGIN_DP
        } else {
            (widthDp - PAUSED_BADGE_SIZE_DP - EDGE_MARGIN_DP).coerceAtLeast(0f)
        }
        return DpRect(left, top, left + PAUSED_BADGE_SIZE_DP, top + PAUSED_BADGE_SIZE_DP)
    }

    fun panelRect(widthDp: Float, heightDp: Float, side: DockSide): DpRect {
        val panelW = PANEL_PADDING_DP * 2f + BUTTON_SIZE_DP * 2f + GAP_DP
        val panelH = PANEL_PADDING_DP * 2f + BUTTON_SIZE_DP * 4f + GAP_DP * 3f
        val left = if (side == DockSide.LEFT) {
            EDGE_MARGIN_DP
        } else {
            (widthDp - panelW - EDGE_MARGIN_DP).coerceAtLeast(0f)
        }
        val maxTop = (heightDp - panelH - 16f).coerceAtLeast(16f)
        val top = ((heightDp - panelH) / 2f).coerceIn(16f, maxTop)
        return DpRect(left, top, left + panelW, top + panelH)
    }

    fun gridButtons(widthDp: Float, heightDp: Float, side: DockSide): List<DockButtonBounds> {
        val panel = panelRect(widthDp, heightDp, side)
        return ORDERED_ACTIONS.mapIndexed { idx, (action, label) ->
            val col = idx % 2
            val row = idx / 2
            val left = panel.left + PANEL_PADDING_DP + col * (BUTTON_SIZE_DP + GAP_DP)
            val top = panel.top + PANEL_PADDING_DP + row * (BUTTON_SIZE_DP + GAP_DP)
            DockButtonBounds(
                action = action,
                label = label,
                rect = DpRect(left, top, left + BUTTON_SIZE_DP, top + BUTTON_SIZE_DP),
            )
        }
    }

    fun hitTestButton(
        xDp: Float,
        yDp: Float,
        widthDp: Float,
        heightDp: Float,
        side: DockSide,
    ): DockAction? {
        return gridButtons(widthDp, heightDp, side)
            .firstOrNull { it.rect.contains(xDp, yDp) }
            ?.action
    }
}
