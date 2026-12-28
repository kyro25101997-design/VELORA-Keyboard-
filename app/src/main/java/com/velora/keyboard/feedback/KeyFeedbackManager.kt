package com.velora.keyboard.feedback

import android.content.Context
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.velora.keyboard.prefs.KeyboardPrefs

object KeyFeedbackManager {

    /**
     * ခလုတ်နှိပ်လိုက်ချိန်တွင် iOS ပုံစံ အသံနှင့် တုန်ခါမှု ပြုလုပ်ပေးသည်။
     * @param keyCode ခလုတ်ကုဒ် (-5 = Delete, 32 = Space, 10 = Return, အခြား = စာလုံးခလုတ်)
     */
    fun performFeedback(view: View, keyCode: Int) {
        val context = view.context

        if (KeyboardPrefs.isHapticEnabled(context)) {
            view.performHapticFeedback(
                HapticFeedbackConstants.KEYBOARD_TAP,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        }

        if (KeyboardPrefs.isSoundEnabled(context)) {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val soundEffect = when (keyCode) {
                -5 -> AudioManager.FX_KEYPRESS_DELETE
                32 -> AudioManager.FX_KEYPRESS_SPACEBAR
                10 -> AudioManager.FX_KEYPRESS_RETURN
                else -> AudioManager.FX_KEYPRESS_STANDARD
            }
            audioManager?.playSoundEffect(soundEffect, 0.8f)
        }
    }
}
