package com.pointtap.app.service

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Provides subtle optional sound and vibration feedback for confirmed air actions.
 * Respects the device's silent/ringer mode and requires no runtime permissions.
 */
class ActionFeedbackHelper(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    fun trigger(soundEnabled: Boolean, vibrationEnabled: Boolean, strong: Boolean = false) {
        if (soundEnabled) {
            try {
                audioManager?.playSoundEffect(
                    AudioManager.FX_KEY_CLICK,
                    if (strong) 0.7f else 0.45f,
                )
            } catch (_: Throwable) {
            }
        }
        if (vibrationEnabled) {
            try {
                val durationMs = if (strong) 38L else 20L
                val effect = VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                vibrator?.vibrate(effect)
            } catch (_: Throwable) {
            }
        }
    }
}
