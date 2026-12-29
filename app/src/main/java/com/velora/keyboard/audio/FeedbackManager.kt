package com.velora.keyboard.audio

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.velora.keyboard.prefs.KeyboardPrefs

object FeedbackManager {
    private var audioManager: AudioManager? = null
    private var vibrator: Vibrator? = null

    @Synchronized
    fun init(context: Context) {
        val appContext = context.applicationContext
        if (audioManager == null) {
            audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }
        if (vibrator == null) {
            vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }
    }

    fun performKeyFeedback(context: Context, view: View?, keyCode: Int) {
        init(context)
        if (KeyboardPrefs.isHapticEnabled(context)) triggerHaptic(view, keyCode)
        if (KeyboardPrefs.isSoundEnabled(context)) triggerSound(keyCode)
    }

    private fun triggerHaptic(view: View?, keyCode: Int) {
        val vib = vibrator
        if (vib != null && vib.hasVibrator()) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val effect = if (keyCode == 32 || keyCode == 10 || keyCode == -5) {
                        VibrationEffect.EFFECT_CLICK
                    } else VibrationEffect.EFFECT_TICK
                    vib.vibrate(VibrationEffect.createPredefined(effect))
                    return
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val duration = if (keyCode == 32 || keyCode == 10 || keyCode == -5) 14L else 9L
                    vib.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
                    return
                }
            } catch (_: Exception) {
                // Fall through to view-based haptic feedback.
            }
        }
        view?.performHapticFeedback(
            HapticFeedbackConstants.KEYBOARD_TAP,
            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
        )
    }

    private fun triggerSound(keyCode: Int) {
        val manager = audioManager ?: return
        if (manager.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val effect = when (keyCode) {
            -5 -> AudioManager.FX_KEYPRESS_DELETE
            32 -> AudioManager.FX_KEYPRESS_SPACEBAR
            10, -1, -2, -100, -101, -102, -103, -104, -105, -106 ->
                AudioManager.FX_KEYPRESS_RETURN
            else -> AudioManager.FX_KEYPRESS_STANDARD
        }
        try {
            manager.playSoundEffect(effect, -1f)
        } catch (_: Exception) {
            // Audio effects may be unavailable on some OEM builds.
        }
    }
}