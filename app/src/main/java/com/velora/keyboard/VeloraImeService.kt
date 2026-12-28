package com.velora.keyboard

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import com.velora.keyboard.clipboard.ClipboardHistoryManager
import com.velora.keyboard.composition.MyanmarComposer
import com.velora.keyboard.handwriting.HandwritingRecognizerManager
import com.velora.keyboard.model.KeySpec
import com.velora.keyboard.model.KeyboardLayoutSpec
import com.velora.keyboard.model.LayoutJsonLoader
import com.velora.keyboard.prediction.SmartSuggestionEngine
import com.velora.keyboard.prefs.KeyboardPrefs
import com.velora.keyboard.ui.CandidateBarView
import com.velora.keyboard.ui.ClipboardPanelView
import com.velora.keyboard.ui.IosEmojiPanelView
import com.velora.keyboard.ui.IosHandwritingView
import com.velora.keyboard.ui.IosKeyboardView

class VeloraImeService : InputMethodService() {

    private lateinit var candidateBar: CandidateBarView
    private lateinit var keyboardView: IosKeyboardView
    private lateinit var handwritingView: IosHandwritingView
    private lateinit var emojiPanelView: IosEmojiPanelView
    private lateinit var clipboardPanelView: ClipboardPanelView

    private lateinit var suggestionEngine: SmartSuggestionEngine
    private lateinit var handwritingManager: HandwritingRecognizerManager
    private lateinit var clipboardManager: ClipboardHistoryManager

    private lateinit var myanmarLayout: KeyboardLayoutSpec
    private lateinit var englishLayout: KeyboardLayoutSpec
    private lateinit var symbolsLayout: KeyboardLayoutSpec

    private var isMyanmarActive = true
    private var isSymbolsActive = false
    private var lastHandwritingCommit = ""

    private enum class ActivePanel { KEYBOARD, HANDWRITING, EMOJI, CLIPBOARD }
    private var currentPanel = ActivePanel.KEYBOARD

    override fun onCreate() {
        super.onCreate()
        suggestionEngine = SmartSuggestionEngine(this)
        handwritingManager = HandwritingRecognizerManager()
        clipboardManager = ClipboardHistoryManager(this)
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
                if (currentPanel == ActivePanel.HANDWRITING && lastHandwritingCommit.isNotEmpty()) {
                    currentInputConnection?.let { ic ->
                        ic.deleteSurroundingText(lastHandwritingCommit.length, 0)
                        ic.commitText(selectedWord, 1)
                        lastHandwritingCommit = selectedWord
                    }
                    updateSuggestions()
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
                if (::handwritingView.isInitialized) handwritingView.theme = newTheme
                if (::emojiPanelView.isInitialized) emojiPanelView.applyTheme(newTheme)
                if (::clipboardPanelView.isInitialized) clipboardPanelView.applyTheme(newTheme)
            }
            onKeyTriggered = { key, shifted ->
                handleKey(key, shifted)
                updateSuggestions()
            }
            onPopupCommitted = { text ->
                currentInputConnection?.let { ic ->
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
                            if (isMyanmarActive) MyanmarComposer.commitMyanmarText(ic, best)
                            else ic.commitText(best, 1)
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

            onSwitchToKeyboard = { switchPanel(ActivePanel.KEYBOARD) }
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

        emojiPanelView = IosEmojiPanelView(this).apply {
            applyTheme(savedTheme)
            visibility = View.GONE
            onEmojiSelected = { emoji ->
                currentInputConnection?.commitText(emoji, 1)
                updateSuggestions()
            }
            onSwitchToKeyboard = { switchPanel(ActivePanel.KEYBOARD) }
            onBackspaceClicked = {
                currentInputConnection?.deleteSurroundingText(1, 0)
                updateSuggestions()
            }
        }

        clipboardPanelView = ClipboardPanelView(this).apply {
            applyTheme(savedTheme)
            visibility = View.GONE
            onClipSelected = { clipText ->
                currentInputConnection?.commitText(clipText, 1)
                switchPanel(ActivePanel.KEYBOARD)
            }
            onClearAllClicked = {
                clipboardManager.clearAll()
                setClips(emptyList())
            }
            onSwitchToKeyboard = { switchPanel(ActivePanel.KEYBOARD) }
        }

        container.addView(candidateBar)
        container.addView(keyboardView)
        container.addView(handwritingView)
        container.addView(emojiPanelView)
        container.addView(clipboardPanelView)
        return container
    }

    private fun switchPanel(target: ActivePanel) {
        currentPanel = target
        keyboardView.visibility = if (target == ActivePanel.KEYBOARD) View.VISIBLE else View.GONE
        handwritingView.visibility = if (target == ActivePanel.HANDWRITING) View.VISIBLE else View.GONE
        emojiPanelView.visibility = if (target == ActivePanel.EMOJI) View.VISIBLE else View.GONE
        clipboardPanelView.visibility = if (target == ActivePanel.CLIPBOARD) View.VISIBLE else View.GONE

        when (target) {
            ActivePanel.KEYBOARD -> {
                keyboardView.layoutSpec = activeLayout()
                updateSuggestions()
            }
            ActivePanel.HANDWRITING -> {
                handwritingView.isMyanmarMode = isMyanmarActive
                handwritingManager.setLanguage(isMyanmarActive) { status ->
                    handwritingView.statusHint = status
                }
            }
            ActivePanel.EMOJI -> Unit
            ActivePanel.CLIPBOARD -> {
                clipboardManager.captureCurrentClip()
                clipboardPanelView.setClips(clipboardManager.getItems())
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::keyboardView.isInitialized && ::candidateBar.isInitialized) {
            val savedTheme = KeyboardPrefs.getTheme(this)
            keyboardView.theme = savedTheme
            handwritingView.theme = savedTheme
            emojiPanelView.applyTheme(savedTheme)
            clipboardPanelView.applyTheme(savedTheme)
            candidateBar.applyTheme(savedTheme)
            keyboardView.heightScale = KeyboardPrefs.getHeightScale(this) / 100f
            switchPanel(ActivePanel.KEYBOARD)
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
                lastHandwritingCommit = ""
                handwritingView.isMyanmarMode = isMyanmarActive
                handwritingView.clearCanvas()
                switchPanel(ActivePanel.HANDWRITING)
            }
            -103 -> switchPanel(ActivePanel.EMOJI)
            -104 -> switchPanel(ActivePanel.CLIPBOARD)
            -2 -> {
                isSymbolsActive = !isSymbolsActive
                keyboardView.layoutSpec = activeLayout()
            }
            -101 -> {
                isSymbolsActive = false
                isMyanmarActive = !isMyanmarActive
                keyboardView.layoutSpec = activeLayout()
                handwritingView.isMyanmarMode = isMyanmarActive
                updateSuggestions()
            }
            -5 -> {
                ic.deleteSurroundingText(1, 0)
                lastHandwritingCommit = ""
            }
            10 -> {
                learnCurrentWordBeforeCursor()
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                lastHandwritingCommit = ""
            }
            32 -> {
                learnCurrentWordBeforeCursor()
                ic.commitText(" ", 1)
                lastHandwritingCommit = ""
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
        if (finishedWord.isNotEmpty()) suggestionEngine.learnWord(finishedWord)
    }

    private fun updateSuggestions() {
        if (!::candidateBar.isInitialized || !::suggestionEngine.isInitialized) return
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val currentPrefix = suggestionEngine.extractCurrentWord(before)
        candidateBar.setSuggestions(suggestionEngine.getSuggestions(currentPrefix, isMyanmarActive))
    }

    private fun commitCandidateWord(word: String) {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val currentPrefix = suggestionEngine.extractCurrentWord(before)
        if (currentPrefix.isNotEmpty()) ic.deleteSurroundingText(currentPrefix.length, 0)
        suggestionEngine.learnWord(word)
        ic.commitText("$word ", 1)
        candidateBar.setSuggestions(suggestionEngine.getSuggestions("", isMyanmarActive))
    }

    override fun onDestroy() {
        if (::handwritingManager.isInitialized) handwritingManager.close()
        if (::clipboardManager.isInitialized) clipboardManager.release()
        super.onDestroy()
    }
}
