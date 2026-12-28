package com.velora.keyboard

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import com.velora.keyboard.composition.MyanmarComposer
import com.velora.keyboard.handwriting.HandwritingRecognizerManager
import com.velora.keyboard.model.KeySpec
import com.velora.keyboard.model.KeyboardLayoutSpec
import com.velora.keyboard.model.LayoutJsonLoader
import com.velora.keyboard.prediction.SmartSuggestionEngine
import com.velora.keyboard.prefs.KeyboardPrefs
import com.velora.keyboard.ui.CandidateBarView
import com.velora.keyboard.ui.IosHandwritingView
import com.velora.keyboard.ui.IosKeyboardView

class VeloraImeService : InputMethodService() {

    private lateinit var candidateBar: CandidateBarView
    private lateinit var keyboardView: IosKeyboardView
    private lateinit var handwritingView: IosHandwritingView
    private lateinit var suggestionEngine: SmartSuggestionEngine
    private lateinit var handwritingManager: HandwritingRecognizerManager

    private lateinit var myanmarLayout: KeyboardLayoutSpec
    private lateinit var englishLayout: KeyboardLayoutSpec
    private lateinit var symbolsLayout: KeyboardLayoutSpec

    private var isMyanmarActive = true
    private var isSymbolsActive = false
    private var isHandwritingMode = false
    private var lastHandwritingCommit = ""

    override fun onCreate() {
        super.onCreate()
        suggestionEngine = SmartSuggestionEngine(this)
        handwritingManager = HandwritingRecognizerManager()
        myanmarLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/my_mm_ios.json")
        englishLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/en_us_ios.json")
        symbolsLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/symbols_ios.json")
    }

    override fun onCreateInputView(): View {
        val savedTheme = KeyboardPrefs.getTheme(this)
        val savedScale = KeyboardPrefs.getHeightScale(this) / 100f

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        candidateBar = CandidateBarView(this).apply {
            applyTheme(savedTheme)
            setSuggestions(suggestionEngine.getSuggestions("", isMyanmarActive))
            onCandidateSelected = { selectedWord ->
                if (isHandwritingMode && lastHandwritingCommit.isNotEmpty()) {
                    currentInputConnection?.let { ic ->
                        ic.deleteSurroundingText(lastHandwritingCommit.length, 0)
                        ic.commitText(selectedWord, 1)
                        lastHandwritingCommit = selectedWord
                    }
                } else {
                    commitCandidateWord(selectedWord)
                }
            }
        }

        keyboardView = IosKeyboardView(this).apply {
            theme = savedTheme
            heightScale = savedScale
            layoutSpec = activeLayout()
            onThemeChanged = { newTheme ->
                candidateBar.applyTheme(newTheme)
                if (::handwritingView.isInitialized) {
                    handwritingView.theme = newTheme
                }
            }
            onKeyTriggered = { key, shifted ->
                handleKey(key, shifted)
                updateSuggestions()
            }
            onPopupCommitted = { text ->
                val ic = currentInputConnection
                if (ic != null) {
                    if (isMyanmarActive && !isSymbolsActive) {
                        MyanmarComposer.commitMyanmarText(ic, text)
                    } else {
                        ic.commitText(text, 1)
                    }
                    updateSuggestions()
                }
            }
        }

        handwritingView = IosHandwritingView(this).apply {
            theme = savedTheme
            isMyanmarMode = isMyanmarActive
            visibility = View.GONE

            onInkRecognized = { ink ->
                handwritingManager.recognize(ink) { candidates ->
                    if (candidates.isNotEmpty()) {
                        val best = candidates.first()
                        currentInputConnection?.let { ic ->
                            if (isMyanmarActive) {
                                MyanmarComposer.commitMyanmarText(ic, best)
                            } else {
                                ic.commitText(best, 1)
                            }
                            lastHandwritingCommit = best
                        }
                        candidateBar.setSuggestions(candidates)
                    }
                }
            }

            onToggleLanguage = {
                isMyanmarActive = !isMyanmarActive
                isSymbolsActive = false
                isMyanmarMode = isMyanmarActive
                clearCanvas()
                lastHandwritingCommit = ""
                keyboardView.layoutSpec = activeLayout()
                handwritingManager.setLanguage(isMyanmarActive) { status ->
                    statusHint = status
                }
                updateSuggestions()
            }

            onSwitchToKeyboard = {
                isHandwritingMode = false
                visibility = View.GONE
                keyboardView.layoutSpec = activeLayout()
                keyboardView.visibility = View.VISIBLE
                lastHandwritingCommit = ""
                updateSuggestions()
            }

            onSpaceClicked = {
                learnCurrentWordBeforeCursor()
                currentInputConnection?.commitText(" ", 1)
                lastHandwritingCommit = ""
                updateSuggestions()
            }

            onBackspaceClicked = {
                currentInputConnection?.deleteSurroundingText(1, 0)
                lastHandwritingCommit = ""
                updateSuggestions()
            }

            onEnterClicked = {
                learnCurrentWordBeforeCursor()
                currentInputConnection?.sendKeyEvent(
                    KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
                )
                lastHandwritingCommit = ""
                updateSuggestions()
            }
        }

        container.addView(candidateBar)
        container.addView(keyboardView)
        container.addView(handwritingView)
        return container
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::keyboardView.isInitialized && ::candidateBar.isInitialized) {
            val savedTheme = KeyboardPrefs.getTheme(this)
            keyboardView.theme = savedTheme
            candidateBar.applyTheme(savedTheme)
            keyboardView.heightScale = KeyboardPrefs.getHeightScale(this) / 100f
            if (::handwritingView.isInitialized) {
                handwritingView.theme = savedTheme
                handwritingView.isMyanmarMode = isMyanmarActive
                handwritingView.visibility = if (isHandwritingMode) View.VISIBLE else View.GONE
                keyboardView.visibility = if (isHandwritingMode) View.GONE else View.VISIBLE
            }
            updateSuggestions()
        }
    }

    private fun activeLayout(): KeyboardLayoutSpec {
        if (isSymbolsActive) return symbolsLayout
        return if (isMyanmarActive) myanmarLayout else englishLayout
    }

    private fun handleKey(key: KeySpec, shifted: Boolean) {
        val ic = currentInputConnection ?: return
        when (key.code) {
            -102 -> {
                isHandwritingMode = true
                lastHandwritingCommit = ""
                keyboardView.visibility = View.GONE
                handwritingView.isMyanmarMode = isMyanmarActive
                handwritingView.visibility = View.VISIBLE
                handwritingView.clearCanvas()
                handwritingManager.setLanguage(isMyanmarActive) { status ->
                    handwritingView.statusHint = status
                }
            }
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
            10 -> {
                learnCurrentWordBeforeCursor()
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            }
            32 -> {
                learnCurrentWordBeforeCursor()
                ic.commitText(" ", 1)
            }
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

    private fun learnCurrentWordBeforeCursor() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val finishedWord = suggestionEngine.extractCurrentWord(before)
        if (finishedWord.isNotEmpty()) {
            suggestionEngine.learnWord(finishedWord)
        }
    }

    private fun updateSuggestions() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val currentPrefix = suggestionEngine.extractCurrentWord(before)
        candidateBar.setSuggestions(suggestionEngine.getSuggestions(currentPrefix, isMyanmarActive))
    }

    private fun commitCandidateWord(word: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val currentPrefix = suggestionEngine.extractCurrentWord(before)
        if (currentPrefix.isNotEmpty()) {
            ic.deleteSurroundingText(currentPrefix.length, 0)
        }
        suggestionEngine.learnWord(word)
        ic.commitText("$word ", 1)
        candidateBar.setSuggestions(suggestionEngine.getSuggestions("", isMyanmarActive))
    }

    override fun onDestroy() {
        if (::handwritingManager.isInitialized) {
            handwritingManager.close()
        }
        super.onDestroy()
    }
}
