package com.velora.keyboard

import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.inputmethod.InputConnection
import com.velora.keyboard.ui.IosKeyboardView

class VeloraImeService : InputMethodService() {
    private var keyboardView: IosKeyboardView? = null

    override fun onCreateInputView(): View {
        val view = IosKeyboardView(this)
        keyboardView = view
        view.onText = { commit(it) }
        view.onDelete = {
            currentInputConnection?.deleteSurroundingText(1, 0)
        }
        view.onEnter = {
            currentInputConnection?.sendKeyEvent(
                android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER)
            )
            currentInputConnection?.sendKeyEvent(
                android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER)
            )
        }
        view.onLanguage = { switchToNextInputMethod(false) }
        return view
    }

    private fun commit(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        keyboardView = null
    }
}
