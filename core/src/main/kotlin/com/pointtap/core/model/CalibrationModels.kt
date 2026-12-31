package com.pointtap.core.model

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Comfortable hand-pointing quadrilateral in upright, mirrored camera coordinates [0, 1].
 * Corner order: top-left, top-right, bottom-right, bottom-left.
 */
data class CalibrationProfile(
    val topLeft: NormalizedPoint,
    val topRight: NormalizedPoint,
    val bottomRight: NormalizedPoint,
    val bottomLeft: NormalizedPoint,
    val targetLeft: Float = 0f,
    val targetTop: Float = 0f,
    val targetRight: Float = 1f,
    val targetBottom: Float = 1f,
    val calibratedAtMs: Long = 0L,
) {
    companion object {
        /** Default comfortable region centered in the camera frame before user calibration. */
        val DEFAULT = CalibrationProfile(
            topLeft = NormalizedPoint(0.22f, 0.24f),
            topRight = NormalizedPoint(0.78f, 0.24f),
            bottomRight = NormalizedPoint(0.78f, 0.78f),
            bottomLeft = NormalizedPoint(0.22f, 0.78f),
            calibratedAtMs = 0L,
        )
    }

    val isCustomCalibrated: Boolean get() = calibratedAtMs > 0L

    fun corners(): List<NormalizedPoint> = listOf(topLeft, topRight, bottomRight, bottomLeft)
}

/**
 * Cursor responsiveness and appearance tuning used in Milestone 2+.
 */
data class PointerTuning(
    val smoothing: Float = 0.55f,     // 0f (snappiest) .. 1f (smoothest)
    val sensitivity: Float = 1.0f,    // 0.6f .. 1.8f gain around screen center
    val cursorSizeDp: Float = 32f,    // 24f .. 48f (default 32 dp per spec)
)

/**
 * Maps a raw upright mirrored fingertip coordinate in camera space onto normalized screen space [0, 1].
 *
 * Uses a 3x3 projective homography computed from the 4 calibrated corners (DLT / Gaussian elimination)
 * so tilted or trapezoidal pointing regions still map accurately to all 4 screen corners.
 * Falls back cleanly to a clamped axis-aligned bounding box if the quad is degenerate or concave.
 */
class CalibrationMapper(
    private val profile: CalibrationProfile,
) {
    private val homography: DoubleArray? = computeHomographyToUnitSquare(
        profile.topLeft,
        profile.topRight,
        profile.bottomRight,
        profile.bottomLeft,
    )

    fun mapToScreen(
        rawPoint: NormalizedPoint,
        sensitivity: Float = 1.0f,
    ): NormalizedPoint {
        val unscaled = mapUnitSquare(rawPoint)
        val gain = sensitivity.coerceIn(0.5f, 2.5f)
        val sx = ((unscaled.x - 0.5f) * gain + 0.5f).coerceIn(0f, 1f)
        val sy = ((unscaled.y - 0.5f) * gain + 0.5f).coerceIn(0f, 1f)
        return NormalizedPoint(sx, sy)
    }

    private fun mapUnitSquare(p: NormalizedPoint): NormalizedPoint {
        val h = homography
        val rawUv = if (h != null) {
            val x = p.x.toDouble()
            val y = p.y.toDouble()
            val denom = h[6] * x + h[7] * y + 1.0
            if (abs(denom) > 1e-6) {
                val u = (h[0] * x + h[1] * y + h[2]) / denom
                val v = (h[3] * x + h[4] * y + h[5]) / denom
                if (u.isFinite() && v.isFinite()) {
                    u.toFloat() to v.toFloat()
                } else null
            } else null
        } else null

        val (u, v) = rawUv ?: mapBoundingBoxUnclamped(p)
        val screenX = profile.targetLeft + u * (profile.targetRight - profile.targetLeft)
        val screenY = profile.targetTop + v * (profile.targetBottom - profile.targetTop)
        return NormalizedPoint(
            x = screenX.coerceIn(0f, 1f),
            y = screenY.coerceIn(0f, 1f),
        )
    }

    private fun mapBoundingBoxUnclamped(p: NormalizedPoint): Pair<Float, Float> {
        val xs = listOf(profile.topLeft.x, profile.topRight.x, profile.bottomRight.x, profile.bottomLeft.x)
        val ys = listOf(profile.topLeft.y, profile.topRight.y, profile.bottomRight.y, profile.bottomLeft.y)
        val minX = xs.minOrNull() ?: 0f
        val maxX = xs.maxOrNull() ?: 1f
        val minY = ys.minOrNull() ?: 0f
        val maxY = ys.maxOrNull() ?: 1f
        val spanX = max(maxX - minX, MIN_VALID_SPAN)
        val spanY = max(maxY - minY, MIN_VALID_SPAN)
        return ((p.x - minX) / spanX) to ((p.y - minY) / spanY)
    }

    companion object {
        private const val MIN_VALID_SPAN = 0.08f

        fun isValidQuad(
            tl: NormalizedPoint,
            tr: NormalizedPoint,
            br: NormalizedPoint,
            bl: NormalizedPoint,
        ): Boolean {
            val pts = listOf(tl, tr, br, bl)
            val minX = pts.minOf { it.x }
            val maxX = pts.maxOf { it.x }
            val minY = pts.minOf { it.y }
            val maxY = pts.maxOf { it.y }
            if (maxX - minX < MIN_VALID_SPAN || maxY - minY < MIN_VALID_SPAN) {
                return false
            }
            // Check consistent winding / convexity (clockwise in screen space where y grows down).
            val crosses = List(4) { i ->
                val a = pts[i]
                val b = pts[(i + 1) % 4]
                val c = pts[(i + 2) % 4]
                (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
            }
            val positive = crosses.count { it > 1e-4f }
            val negative = crosses.count { it < -1e-4f }
            return positive == 4 || negative == 4
        }

        private fun computeHomographyToUnitSquare(
            tl: NormalizedPoint,
            tr: NormalizedPoint,
            br: NormalizedPoint,
            bl: NormalizedPoint,
        ): DoubleArray? {
            if (!isValidQuad(tl, tr, br, bl)) return null

            val src = arrayOf(
                tl.x.toDouble() to tl.y.toDouble(),
                tr.x.toDouble() to tr.y.toDouble(),
                br.x.toDouble() to br.y.toDouble(),
                bl.x.toDouble() to bl.y.toDouble(),
            )
            val dst = arrayOf(
                0.0 to 0.0,
                1.0 to 0.0,
                1.0 to 1.0,
                0.0 to 1.0,
            )

            // Solve 8x8 linear system A * h = b where h = [h0, h1, h2, h3, h4, h5, h6, h7] (h8 = 1).
            val a = Array(8) { DoubleArray(8) }
            val b = DoubleArray(8)
            for (i in 0 until 4) {
                val (sx, sy) = src[i]
                val (dx, dy) = dst[i]
                val r1 = i * 2
                val r2 = r1 + 1

                a[r1][0] = sx
                a[r1][1] = sy
                a[r1][2] = 1.0
                a[r1][6] = -dx * sx
                a[r1][7] = -dx * sy
                b[r1] = dx

                a[r2][3] = sx
                a[r2][4] = sy
                a[r2][5] = 1.0
                a[r2][6] = -dy * sx
                a[r2][7] = -dy * sy
                b[r2] = dy
            }

            return solveGaussian(a, b)
        }

        private fun solveGaussian(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
            val n = b.size
            val aug = Array(n) { r ->
                DoubleArray(n + 1) { c -> if (c < n) a[r][c] else b[r] }
            }

            for (col in 0 until n) {
                var pivotRow = col
                var maxVal = abs(aug[col][col])
                for (row in col + 1 until n) {
                    val v = abs(aug[row][col])
                    if (v > maxVal) {
                        maxVal = v
                        pivotRow = row
                    }
                }
                if (maxVal < 1e-10) return null

                if (pivotRow != col) {
                    val tmp = aug[col]
                    aug[col] = aug[pivotRow]
                    aug[pivotRow] = tmp
                }

                val pivot = aug[col][col]
                for (row in col + 1 until n) {
                    val factor = aug[row][col] / pivot
                    for (c in col..n) {
                        aug[row][c] -= factor * aug[col][c]
                    }
                }
            }

            val solution = DoubleArray(n)
            for (row in n - 1 downTo 0) {
                var sum = aug[row][n]
                for (c in row + 1 until n) {
                    sum -= aug[row][c] * solution[c]
                }
                solution[row] = sum / aug[row][row]
            }
            return solution
        }
    }
}
