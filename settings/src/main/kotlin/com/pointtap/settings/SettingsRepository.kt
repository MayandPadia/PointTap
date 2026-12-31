package com.pointtap.settings

import android.content.Context
import android.content.SharedPreferences
import com.pointtap.core.model.CalibrationProfile
import com.pointtap.core.model.NormalizedPoint
import com.pointtap.core.model.PointerTuning
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PointTapPreferences(
    val calibration: CalibrationProfile = CalibrationProfile.DEFAULT,
    val tuning: PointerTuning = PointerTuning(),
    val holdDurationMs: Long = 800L,
    val isDarkTheme: Boolean = true,
    val showFaceOverlay: Boolean = true,
    val showLandmarks: Boolean = true,
    val showStats: Boolean = true,
)

interface SettingsRepository {
    val preferences: StateFlow<PointTapPreferences>
    fun saveCalibration(profile: CalibrationProfile)
    fun resetCalibration()
    fun updateTuning(tuning: PointerTuning)
    fun setHoldDurationMs(durationMs: Long)
    fun setDarkTheme(enabled: Boolean)
    fun setShowFaceOverlay(enabled: Boolean)
    fun setShowLandmarks(enabled: Boolean)
    fun setShowStats(enabled: Boolean)
}

/**
 * Local SharedPreferences-backed store for calibration and cursor tuning.
 * All data stays strictly on the device.
 */
class SharedPreferencesSettingsRepository(
    context: Context,
) : SettingsRepository {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _preferences = MutableStateFlow(loadPreferences())
    override val preferences: StateFlow<PointTapPreferences> = _preferences.asStateFlow()

    override fun saveCalibration(profile: CalibrationProfile) {
        prefs.edit()
            .putFloat(KEY_TL_X, profile.topLeft.x)
            .putFloat(KEY_TL_Y, profile.topLeft.y)
            .putFloat(KEY_TR_X, profile.topRight.x)
            .putFloat(KEY_TR_Y, profile.topRight.y)
            .putFloat(KEY_BR_X, profile.bottomRight.x)
            .putFloat(KEY_BR_Y, profile.bottomRight.y)
            .putFloat(KEY_BL_X, profile.bottomLeft.x)
            .putFloat(KEY_BL_Y, profile.bottomLeft.y)
            .putFloat(KEY_TARGET_L, profile.targetLeft)
            .putFloat(KEY_TARGET_T, profile.targetTop)
            .putFloat(KEY_TARGET_R, profile.targetRight)
            .putFloat(KEY_TARGET_B, profile.targetBottom)
            .putLong(KEY_CALIBRATED_AT, profile.calibratedAtMs)
            .apply()
        _preferences.value = _preferences.value.copy(calibration = profile)
    }

    override fun resetCalibration() {
        prefs.edit()
            .remove(KEY_TL_X).remove(KEY_TL_Y)
            .remove(KEY_TR_X).remove(KEY_TR_Y)
            .remove(KEY_BR_X).remove(KEY_BR_Y)
            .remove(KEY_BL_X).remove(KEY_BL_Y)
            .remove(KEY_TARGET_L).remove(KEY_TARGET_T)
            .remove(KEY_TARGET_R).remove(KEY_TARGET_B)
            .remove(KEY_CALIBRATED_AT)
            .apply()
        _preferences.value = _preferences.value.copy(calibration = CalibrationProfile.DEFAULT)
    }

    override fun updateTuning(tuning: PointerTuning) {
        val clamped = tuning.copy(
            smoothing = tuning.smoothing.coerceIn(0f, 1f),
            sensitivity = tuning.sensitivity.coerceIn(0.6f, 1.8f),
            cursorSizeDp = tuning.cursorSizeDp.coerceIn(24f, 48f),
        )
        prefs.edit()
            .putFloat(KEY_SMOOTHING, clamped.smoothing)
            .putFloat(KEY_SENSITIVITY, clamped.sensitivity)
            .putFloat(KEY_CURSOR_SIZE_DP, clamped.cursorSizeDp)
            .apply()
        _preferences.value = _preferences.value.copy(tuning = clamped)
    }

    override fun setHoldDurationMs(durationMs: Long) {
        val clamped = durationMs.coerceIn(400L, 1_500L)
        prefs.edit().putLong(KEY_HOLD_DURATION_MS, clamped).apply()
        _preferences.value = _preferences.value.copy(holdDurationMs = clamped)
    }

    override fun setDarkTheme(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DARK_THEME, enabled).apply()
        _preferences.value = _preferences.value.copy(isDarkTheme = enabled)
    }

    override fun setShowFaceOverlay(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_FACE, enabled).apply()
        _preferences.value = _preferences.value.copy(showFaceOverlay = enabled)
    }

    override fun setShowLandmarks(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_LANDMARKS, enabled).apply()
        _preferences.value = _preferences.value.copy(showLandmarks = enabled)
    }

    override fun setShowStats(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_STATS, enabled).apply()
        _preferences.value = _preferences.value.copy(showStats = enabled)
    }

    private fun loadPreferences(): PointTapPreferences {
        val calibratedAt = prefs.getLong(KEY_CALIBRATED_AT, 0L)
        val calibration = if (calibratedAt > 0L) {
            CalibrationProfile(
                topLeft = NormalizedPoint(
                    prefs.getFloat(KEY_TL_X, CalibrationProfile.DEFAULT.topLeft.x),
                    prefs.getFloat(KEY_TL_Y, CalibrationProfile.DEFAULT.topLeft.y),
                ),
                topRight = NormalizedPoint(
                    prefs.getFloat(KEY_TR_X, CalibrationProfile.DEFAULT.topRight.x),
                    prefs.getFloat(KEY_TR_Y, CalibrationProfile.DEFAULT.topRight.y),
                ),
                bottomRight = NormalizedPoint(
                    prefs.getFloat(KEY_BR_X, CalibrationProfile.DEFAULT.bottomRight.x),
                    prefs.getFloat(KEY_BR_Y, CalibrationProfile.DEFAULT.bottomRight.y),
                ),
                bottomLeft = NormalizedPoint(
                    prefs.getFloat(KEY_BL_X, CalibrationProfile.DEFAULT.bottomLeft.x),
                    prefs.getFloat(KEY_BL_Y, CalibrationProfile.DEFAULT.bottomLeft.y),
                ),
                targetLeft = prefs.getFloat(KEY_TARGET_L, 0f),
                targetTop = prefs.getFloat(KEY_TARGET_T, 0f),
                targetRight = prefs.getFloat(KEY_TARGET_R, 1f),
                targetBottom = prefs.getFloat(KEY_TARGET_B, 1f),
                calibratedAtMs = calibratedAt,
            )
        } else {
            CalibrationProfile.DEFAULT
        }

        val tuning = PointerTuning(
            smoothing = prefs.getFloat(KEY_SMOOTHING, 0.55f).coerceIn(0f, 1f),
            sensitivity = prefs.getFloat(KEY_SENSITIVITY, 1.0f).coerceIn(0.6f, 1.8f),
            cursorSizeDp = prefs.getFloat(KEY_CURSOR_SIZE_DP, 32f).coerceIn(24f, 48f),
        )

        return PointTapPreferences(
            calibration = calibration,
            tuning = tuning,
            holdDurationMs = prefs.getLong(KEY_HOLD_DURATION_MS, 800L).coerceIn(400L, 1_500L),
            isDarkTheme = prefs.getBoolean(KEY_DARK_THEME, true),
            showFaceOverlay = prefs.getBoolean(KEY_SHOW_FACE, true),
            showLandmarks = prefs.getBoolean(KEY_SHOW_LANDMARKS, true),
            showStats = prefs.getBoolean(KEY_SHOW_STATS, true),
        )
    }

    private companion object {
        const val PREFS_NAME = "pointtap_preferences"
        const val KEY_TL_X = "cal_tl_x"
        const val KEY_TL_Y = "cal_tl_y"
        const val KEY_TR_X = "cal_tr_x"
        const val KEY_TR_Y = "cal_tr_y"
        const val KEY_BR_X = "cal_br_x"
        const val KEY_BR_Y = "cal_br_y"
        const val KEY_BL_X = "cal_bl_x"
        const val KEY_BL_Y = "cal_bl_y"
        const val KEY_TARGET_L = "cal_target_l"
        const val KEY_TARGET_T = "cal_target_t"
        const val KEY_TARGET_R = "cal_target_r"
        const val KEY_TARGET_B = "cal_target_b"
        const val KEY_CALIBRATED_AT = "cal_at_ms"
        const val KEY_SMOOTHING = "pointer_smoothing"
        const val KEY_SENSITIVITY = "pointer_sensitivity"
        const val KEY_CURSOR_SIZE_DP = "pointer_cursor_size_dp"
        const val KEY_HOLD_DURATION_MS = "pointer_hold_duration_ms"
        const val KEY_DARK_THEME = "ui_dark_theme"
        const val KEY_SHOW_FACE = "ui_show_face"
        const val KEY_SHOW_LANDMARKS = "ui_show_landmarks"
        const val KEY_SHOW_STATS = "ui_show_stats"
    }
}
