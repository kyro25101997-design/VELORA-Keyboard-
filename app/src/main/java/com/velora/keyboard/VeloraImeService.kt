package com.velora.keyboard

import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import com.velora.keyboard.composition.MyanmarComposer
import com.velora.keyboard.model.KeySpec
import com.velora.keyboard.model.KeyboardLayoutSpec
import com.velora.keyboard.model.LayoutJsonLoader
import com.velora.keyboard.ui.IosKeyboardView

class VeloraImeService : InputMethodService() {

    private lateinit var keyboardView: IosKeyboardView
    private lateinit var myanmarLayout: KeyboardLayoutSpec
    private lateinit var englishLayout: KeyboardLayoutSpec
    private lateinit var symbolsLayout: KeyboardLayoutSpec

    private var isMyanmarActive = true
    private var isSymbolsActive = false

    override fun onCreate() {
        super.onCreate()
        myanmarLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/my_mm_ios.json")
        englishLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/en_us_ios.json")
        symbolsLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/symbols_ios.json")
    }

    override fun onCreateInputView(): View {
        keyboardView = IosKeyboardView(this).apply {
            layoutSpec = activeLayout()
            onKeyTriggered = { key, shifted -> handleKey(key, shifted) }
            onPopupCommitted = { text ->
                val ic = currentInputConnection
                if (ic != null) {
                    if (isMyanmarActive) {
                        MyanmarComposer.commitMyanmarText(ic, text)
                    } else {
                        ic.commitText(text, 1)
                    }
                }
            }
        }
        enableBlurIfSupported()
        return keyboardView
    }

    private fun activeLayout(): KeyboardLayoutSpec {
        if (isSymbolsActive) return symbolsLayout
        return if (isMyanmarActive) myanmarLayout else englishLayout
    }

    private fun handleKey(key: KeySpec, shifted: Boolean) {
        val ic = currentInputConnection ?: return
        when (key.code) {
            -2 -> {
                isSymbolsActive = !isSymbolsActive
                keyboardView.layoutSpec = activeLayout()
            }
            -101 -> {
                isSymbolsActive = false
                isMyanmarActive = !isMyanmarActive
                keyboardView.layoutSpec = activeLayout()
            }
            -5 -> ic.deleteSurroundingText(1, 0)
            10 -> ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            else -> {
                val textToCommit = when {
                    shifted && !key.shift.isNullOrEmpty() -> key.shift
                    shifted && key.commit != null -> key.commit.uppercase()
                    else -> key.commit
                }
                if (textToCommit != null) {
                    if (isMyanmarActive && !isSymbolsActive) {
                        MyanmarComposer.commitMyanmarText(ic, textToCommit)
                    } else {
                        ic.commitText(textToCommit, 1)
                    }
                }
            }
        }
    }

    private fun enableBlurIfSupported() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window?.window?.let { win ->
                win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                win.attributes.blurBehindRadius = 40
            }
        }
    }
}
