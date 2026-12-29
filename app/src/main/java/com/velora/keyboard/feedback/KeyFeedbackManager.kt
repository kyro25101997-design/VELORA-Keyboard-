package com.velora.keyboard.feedback

import android.view.View
import com.velora.keyboard.audio.FeedbackManager

/**
 * Compatibility facade for existing UI call sites.
 * Haptic and sound behavior is implemented once by FeedbackManager.
 */
object KeyFeedbackManager {
    fun performFeedback(view: View, keyCode: Int) {
        FeedbackManager.performKeyFeedback(view.context, view, keyCode)
    }
}
