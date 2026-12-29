package com.velora.keyboard

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.view.WindowInsetsController
import android.view.WindowManager
import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import com.velora.keyboard.clipboard.ClipboardHistoryManager
import com.velora.keyboard.diagnostic.ErrorDiagnostic
import com.velora.keyboard.composition.MyanmarComposer
import com.velora.keyboard.handwriting.HandwritingRecognizerManager
import com.velora.keyboard.model.KeySpec
import com.velora.keyboard.model.KeyboardLayoutSpec
import com.velora.keyboard.model.LayoutJsonLoader
import com.velora.keyboard.otp.OtpRepository
import com.velora.keyboard.prediction.SmartSuggestionEngine
import com.velora.keyboard.prefs.KeyboardPrefs
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.ui.ClipboardPanelView
import com.velora.keyboard.ui.IosEmojiPanelView
import com.velora.keyboard.ui.IosHandwritingView
import com.velora.keyboard.ui.IosKeyboardView
import com.velora.keyboard.ui.IosVoicePanelView
import com.velora.keyboard.voice.NaraSarEngine
import com.velora.keyboard.voice.VoiceDownloadService

class VeloraImeService : InputMethodService() {

    private lateinit var keyboardView: IosKeyboardView
    private lateinit var handwritingView: IosHandwritingView
    private lateinit var emojiPanelView: IosEmojiPanelView
    private lateinit var clipboardPanelView: ClipboardPanelView
    private lateinit var voicePanelView: IosVoicePanelView

    private lateinit var suggestionEngine: SmartSuggestionEngine
    private lateinit var handwritingManager: HandwritingRecognizerManager
    private lateinit var clipboardManager: ClipboardHistoryManager
    private lateinit var naraSarEngine: NaraSarEngine

    private lateinit var myanmarLayout: KeyboardLayoutSpec
    private lateinit var englishLayout: KeyboardLayoutSpec
    private lateinit var symbolsLayout: KeyboardLayoutSpec

    private var isMyanmarActive = true
    private var isSymbolsActive = false
    private var isVoiceRecording = false
    private var isVoiceModelLoaded = false
    private var isVoiceModelLoading = false
    private var lastHandwritingCommit = ""
    private var currentLayoutId = "my_mm_ios"
    private var expectedComposerSelection: Pair<Int, Int>? = null
    private var isCommittingMyanmarText = false

    private enum class ActivePanel { KEYBOARD, HANDWRITING, EMOJI, CLIPBOARD, VOICE }
    private var currentPanel = ActivePanel.KEYBOARD
    private var lastKeyboardHeight = 0

    private val otpCallback: (String?) -> Unit = {
        if (::keyboardView.isInitialized) {
            keyboardView.post { refreshTopBarChips() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        OtpRepository.onOtpChanged = otpCallback
        suggestionEngine = SmartSuggestionEngine(this)
        handwritingManager = HandwritingRecognizerManager()
        clipboardManager = ClipboardHistoryManager(this)
        clipboardManager.onNewClipAvailable = {
            if (::keyboardView.isInitialized) {
                keyboardView.post { refreshTopBarChips() }
            }
        }
        naraSarEngine = NaraSarEngine(this)
        myanmarLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/my_mm_ios.json")
        englishLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/en_us_ios.json")
        symbolsLayout = LayoutJsonLoader.loadFromAssets(this, "layouts/symbols_ios.json")
    }

    override fun onCreateInputView(): View {
        val savedTheme = KeyboardPrefs.resolveActiveTheme(this)
        val savedScale = KeyboardPrefs.getHeightScale(this) / 100f

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        keyboardView = IosKeyboardView(this).apply {
            theme = savedTheme
            heightScale = savedScale
            showKeyHints = KeyboardPrefs.isShowHintsEnabled(this@VeloraImeService)
            layoutSpec = activeLayout()
            ErrorDiagnostic.recordEvent(
                this@VeloraImeService,
                "INITIAL_LAYOUT myanmar=$isMyanmarActive symbols=$isSymbolsActive"
            )
            onBackspaceRepeat = {
                runDiagnostic("KEY_BACKSPACE_REPEAT") {
                    handleBackspace()
                    updateSuggestions()
                }
            }
            onCursorMove = { steps ->
                runDiagnostic("CURSOR_MOVE steps=$steps") {
                    val direction = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    repeat(kotlin.math.abs(steps).coerceAtMost(40)) {
                        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, direction))
                        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, direction))
                    }
                }
            }
            onThemeChanged = { newTheme ->
                runDiagnostic("THEME_CHANGED") {
                    if (::handwritingView.isInitialized) handwritingView.applyTheme(newTheme)
                    if (::emojiPanelView.isInitialized) emojiPanelView.applyTheme(newTheme)
                    if (::clipboardPanelView.isInitialized) clipboardPanelView.applyTheme(newTheme)
                    if (::voicePanelView.isInitialized) voicePanelView.applyTheme(newTheme)
                    syncSystemNavigationBarWithTheme(newTheme)
                }
            }
            onToolbarAction = { code ->
                when (code) {
                    -100 -> {
                        val (_, resolvedTheme) = KeyboardPrefs.cycleNextThemeMode(this@VeloraImeService)
                        keyboardView.theme = resolvedTheme
                        keyboardView.showToolbar()
                    }
                    -102 -> {
                        lastHandwritingCommit = ""
                        handwritingView.isMyanmarMode = isMyanmarActive
                        handwritingView.clearCanvas()
                        switchPanel(ActivePanel.HANDWRITING)
                        handwritingManager.setLanguage(isMyanmarActive) { status ->
                            handwritingView.statusHint = status
                        }
                    }
                    -104 -> switchPanel(ActivePanel.CLIPBOARD)
                    -105 -> switchPanel(ActivePanel.VOICE)
                }
            }
            onCandidateSelected = { selectedWord ->
                if (selectedWord.startsWith("🔑 ")) {
                    val otpCode = selectedWord.removePrefix("🔑 ").trim()
                    currentInputConnection?.commitText(otpCode, 1)
                    OtpRepository.consumeOtp()
                    keyboardView.showToolbar()
                } else if (selectedWord.startsWith("📋 ")) {
                    val clipToPaste = clipboardManager.consumeQuickPasteAndClearSystem()
                    if (clipToPaste != null) {
                        currentInputConnection?.commitText(clipToPaste, 1)
                    }
                    updateSuggestions()
                } else if (selectedWord.startsWith("Theme:")) {
                    updateSuggestions()
                } else if (currentPanel == ActivePanel.HANDWRITING) {
                    currentInputConnection?.let { MyanmarComposer.smartDelete(it) }
                    currentInputConnection?.commitText(selectedWord, 1)
                } else {
                    commitCandidateWord(selectedWord)
                }
            }
            onKeyTriggered = { key, shifted ->
                ErrorDiagnostic.recordEvent(this@VeloraImeService, "KEY label=${key.label} code=${key.code} shifted=$shifted")
                runDiagnostic("KEY label=${key.label} code=${key.code} shifted=$shifted") {
                    handleKey(key, shifted)
                    val isPanelAction = key.code in setOf(-100, -102, -103, -104, -105)
                    updateSuggestions(forceSuggestions = !isPanelAction)
                }
            }
            onPopupCommitted = { text ->
                runDiagnostic("POPUP_COMMIT") {
                    currentInputConnection?.let { connection ->
                        if (isMyanmarActive && !isSymbolsActive) {
                            MyanmarComposer.commitMyanmarText(connection, text)
                        } else {
                            connection.commitText(text, 1)
                        }
                        updateSuggestions()
                    }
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
                        currentInputConnection?.let { connection ->
                            if (isMyanmarActive) MyanmarComposer.commitMyanmarText(connection, best)
                            else connection.commitText(best, 1)
                            lastHandwritingCommit = best
                        }
                        keyboardView.showSuggestions(candidates, hasActiveTyping = true, forceSuggestions = true)
                    }
                }
            }

            onToggleLanguage = {
                isMyanmarActive = !isMyanmarActive
                isSymbolsActive = false
                isMyanmarMode = isMyanmarActive
                clearCanvas()
                lastHandwritingCommit = ""
                applyActiveLayout("LAYOUT_SWITCH")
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
                currentInputConnection?.let { MyanmarComposer.smartDelete(it) }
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
                currentInputConnection?.let { MyanmarComposer.smartDelete(it) }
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

        voicePanelView = IosVoicePanelView(this).apply {
            applyTheme(savedTheme)
            visibility = View.GONE
            onMicToggleClicked = { handleVoiceMicToggle() }
            onSwitchToKeyboard = {
                if (isVoiceRecording) {
                    naraSarEngine.cancelRecording()
                    isVoiceRecording = false
                }
                switchPanel(ActivePanel.KEYBOARD)
            }
            onBackspaceClicked = {
                currentInputConnection?.let { MyanmarComposer.smartDelete(it) }
                updateSuggestions()
            }
        }

        val panelParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        container.addView(keyboardView, panelParams)
        container.addView(handwritingView, panelParams)
        container.addView(emojiPanelView, panelParams)
        container.addView(clipboardPanelView, panelParams)
        container.addView(voicePanelView, panelParams)
        return container
    }

    private fun handleVoiceMicToggle() {
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            voicePanelView.setStatusMessage("VELORA App ထဲတွင် Mic Permission အရင်ဖွင့်ပေးပါ")
            return
        }
        if (!naraSarEngine.hasStoragePermission()) {
            voicePanelView.setStatusMessage("VELORA App ထဲဝင်ပြီး Storage Permission ဖွင့်ပေးပါ")
            return
        }

        if (!isVoiceModelLoaded) {
            if (VoiceDownloadService.isDownloading) {
                voicePanelView.setStatusMessage(VoiceDownloadService.latestStatus)
                return
            }
            if (isVoiceModelLoading) {
                voicePanelView.setStatusMessage("Nara SAR Model ပြင်ဆင်နေပါသည်...")
                return
            }
            isVoiceModelLoading = true
            voicePanelView.setStatusMessage("Nara SAR Model ကို စစ်ဆေးနေပါသည်...")
            naraSarEngine.ensureModelReady(
                onProgress = { message ->
                    voicePanelView.post { voicePanelView.setStatusMessage(message) }
                },
                onReady = {
                    isVoiceModelLoading = false
                    isVoiceModelLoaded = true
                    voicePanelView.post {
                        voicePanelView.setStatusMessage(
                            "အသင့်ဖြစ်ပါပြီ — စကားပြောရန် 🎙️ ကို ထပ်နှိပ်ပါ"
                        )
                    }
                },
                onError = { error ->
                    isVoiceModelLoading = false
                    voicePanelView.post { voicePanelView.setStatusMessage(error) }
                }
            )
            return
        }

        if (!isVoiceRecording) {
            try {
                naraSarEngine.startRecording { amplitude ->
                    voicePanelView.post { voicePanelView.updateAmplitude(amplitude) }
                }
                isVoiceRecording = true
                voicePanelView.setListeningState(
                    true,
                    "နားထောင်နေပါသည်... ပြီးလျှင် ⏹️ ကို နှိပ်ပါ"
                )
            } catch (error: Exception) {
                isVoiceRecording = false
                voicePanelView.setListeningState(false, error.message ?: "Microphone ဖွင့်မရပါ")
            }
        } else {
            isVoiceRecording = false
            voicePanelView.setListeningState(false, "အသံကို စာသားပြောင်းလဲနေသည်...")
            naraSarEngine.stopAndTranscribe(
                onResult = { transcript ->
                    voicePanelView.post {
                        if (transcript.isNotBlank()) {
                            currentInputConnection?.commitText("$transcript ", 1)
                            voicePanelView.setStatusMessage(
                                "ပြီးစီးပါပြီ — ထပ်ပြောလိုပါက 🎙️ နှိပ်ပါ"
                            )
                            updateSuggestions()
                        } else {
                            voicePanelView.setStatusMessage("အသံမကြားရပါ — ထပ်မံပြောကြည့်ပါ")
                        }
                    }
                },
                onError = { error ->
                    voicePanelView.post {
                        voicePanelView.setStatusMessage(error)
                    }
                }
            )
        }
    }

    private fun switchPanel(target: ActivePanel) {
        ErrorDiagnostic.recordEvent(this, "PANEL_LAYOUT target=$target")
        runDiagnostic("PANEL_LAYOUT target=$target") {
            if (target != ActivePanel.VOICE && isVoiceRecording) {
                naraSarEngine.cancelRecording()
                isVoiceRecording = false
            }

            val measuredKeyboardHeight = if (::keyboardView.isInitialized) {
                keyboardView.height.takeIf { it > 0 }
                    ?: keyboardView.measuredHeight.takeIf { it > 0 }
                    ?: lastKeyboardHeight
            } else 0
            if (measuredKeyboardHeight > 0) lastKeyboardHeight = measuredKeyboardHeight

            currentPanel = target
            keyboardView.visibility = if (target == ActivePanel.KEYBOARD) View.VISIBLE else View.GONE
            handwritingView.visibility = if (target == ActivePanel.HANDWRITING) View.VISIBLE else View.GONE
            emojiPanelView.visibility = if (target == ActivePanel.EMOJI) View.VISIBLE else View.GONE
            clipboardPanelView.visibility = if (target == ActivePanel.CLIPBOARD) View.VISIBLE else View.GONE
            voicePanelView.visibility = if (target == ActivePanel.VOICE) View.VISIBLE else View.GONE

            val activePanelView: View? = when (target) {
                ActivePanel.HANDWRITING -> handwritingView
                ActivePanel.EMOJI -> emojiPanelView
                ActivePanel.CLIPBOARD -> clipboardPanelView
                ActivePanel.VOICE -> voicePanelView
                ActivePanel.KEYBOARD -> null
            }
            if (target != ActivePanel.KEYBOARD && lastKeyboardHeight > 0) {
                activePanelView?.layoutParams = activePanelView?.layoutParams?.apply {
                    height = lastKeyboardHeight
                }
            }

            when (target) {
                ActivePanel.KEYBOARD -> {
                    applyActiveLayout("PANEL_KEYBOARD_LAYOUT")
                    updateSuggestions()
                }
                ActivePanel.HANDWRITING -> {
                    handwritingView.isMyanmarMode = isMyanmarActive
                    handwritingManager.setLanguage(isMyanmarActive) { status ->
                        handwritingView.post { handwritingView.statusHint = status }
                    }
                }
                ActivePanel.EMOJI -> Unit
                ActivePanel.CLIPBOARD -> {
                    clipboardManager.captureCurrentClip()
                    clipboardPanelView.setClips(clipboardManager.getItems())
                }
                ActivePanel.VOICE -> voicePanelView.setListeningState(
                    isVoiceRecording,
                    if (isVoiceRecording) "နားထောင်နေပါသည်... ပြီးလျှင် ⏹️ ကို နှိပ်ပါ"
                    else "မိုက်ခရိုဖုန်းကို နှိပ်ပြီး စကားပြောပါ"
                )
            }
            applyCurrentTheme()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::keyboardView.isInitialized) {
            val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
            keyboardView.setImeActionType(action, isMyanmarActive && !isSymbolsActive)
            applyCurrentTheme()
            keyboardView.heightScale = KeyboardPrefs.getHeightScale(this) / 100f
            keyboardView.showKeyHints = KeyboardPrefs.isShowHintsEnabled(this)
            clipboardManager.captureCurrentClip()
            switchPanel(ActivePanel.KEYBOARD)
            refreshTopBarChips()
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (::keyboardView.isInitialized) {
            // Settings may have changed while the IME window was hidden.
            keyboardView.showKeyHints = KeyboardPrefs.isShowHintsEnabled(this)
            applyCurrentTheme()
            ErrorDiagnostic.recordEvent(
                this,
                "IME_WINDOW_SHOWN hints=${keyboardView.showKeyHints}"
            )
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::keyboardView.isInitialized) applyCurrentTheme()
    }

    private fun applyCurrentTheme() {
        if (!::keyboardView.isInitialized) return
        val isSystemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val resolved = KeyboardTheme.resolve(KeyboardPrefs.getThemeMode(this), isSystemDark)

        keyboardView.applyTheme(resolved)
        listOfNotNull<ThemeablePanel>(
            if (::emojiPanelView.isInitialized) emojiPanelView else null,
            if (::handwritingView.isInitialized) handwritingView else null,
            if (::clipboardPanelView.isInitialized) clipboardPanelView else null,
            if (::voicePanelView.isInitialized) voicePanelView else null
        ).forEach { it.applyTheme(resolved) }

        syncSystemNavigationBarWithTheme(resolved)
    }

    private fun syncSystemNavigationBarWithTheme(theme: KeyboardTheme) {
        val imeWindow = window?.window ?: return
        imeWindow.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            imeWindow.isNavigationBarContrastEnforced = false
        }
        @Suppress("DEPRECATION")
        imeWindow.navigationBarColor = theme.bgGradientEndColor

        val decorView = imeWindow.decorView
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = decorView.windowInsetsController
            if (theme.isDark) {
                controller?.setSystemBarsAppearance(
                    0,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            } else {
                controller?.setSystemBarsAppearance(
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            @Suppress("DEPRECATION")
            var flags = decorView.systemUiVisibility
            @Suppress("DEPRECATION")
            flags = if (theme.isDark) {
                flags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            } else {
                flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
            @Suppress("DEPRECATION")
            decorView.systemUiVisibility = flags
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (isVoiceRecording && ::naraSarEngine.isInitialized) {
            naraSarEngine.cancelRecording()
            isVoiceRecording = false
        }
        super.onFinishInputView(finishingInput)
        MyanmarComposer.resetState()
        expectedComposerSelection = null
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            if (isCommittingMyanmarText) {
                expectedComposerSelection = newSelStart to newSelEnd
                return
            }
            val expected = expectedComposerSelection
            if (expected != null && expected.first == newSelStart && expected.second == newSelEnd) {
                expectedComposerSelection = null
            } else {
                expectedComposerSelection = null
                MyanmarComposer.resetState()
            }
        }
    }

    private fun handleCommitCharacter(text: String) {
        val ic = currentInputConnection ?: return
        isCommittingMyanmarText = currentLayoutId == "my_mm_ios"
        try {
            if (isCommittingMyanmarText) {
                MyanmarComposer.commitMyanmarText(ic, text)
            } else {
                ic.commitText(text, 1)
            }
        } finally {
            isCommittingMyanmarText = false
        }
        val extracted = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
        if (extracted != null && extracted.selectionStart >= 0) {
            expectedComposerSelection = extracted.selectionStart to extracted.selectionEnd
        }
        onKeyTypedUpdateBar()
    }

    private fun handleBackspace() {
        MyanmarComposer.smartDelete(currentInputConnection)
    }

    private inline fun runDiagnostic(source: String, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            ErrorDiagnostic.record(this, source, error)
        }
    }

    private fun applyActiveLayout(source: String) {
        MyanmarComposer.resetState()
        currentLayoutId = when {
            isSymbolsActive -> "symbols_ios"
            isMyanmarActive -> "my_mm_ios"
            else -> "en_us_ios"
        }
        ErrorDiagnostic.recordEvent(this, source)
        runDiagnostic(source) {
            keyboardView.layoutSpec = activeLayout()
            val action = (currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
            keyboardView.setImeActionType(action, isMyanmarActive && !isSymbolsActive)
            keyboardView.requestLayout()
            keyboardView.invalidate()
        }
    }

    private fun activeLayout(): KeyboardLayoutSpec {
        if (isSymbolsActive) return symbolsLayout
        return if (isMyanmarActive) myanmarLayout else englishLayout
    }

    private fun handleKey(key: KeySpec, shifted: Boolean) {
        val connection = currentInputConnection
        when (key.code) {
            -105 -> switchPanel(ActivePanel.VOICE)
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
                applyActiveLayout("SYMBOL_LAYOUT_TOGGLE")
            }
            -101 -> {
                isSymbolsActive = false
                isMyanmarActive = !isMyanmarActive
                applyActiveLayout("LANGUAGE_LAYOUT_TOGGLE")
                handwritingView.isMyanmarMode = isMyanmarActive
                updateSuggestions()
            }
            -5 -> {
                handleBackspace()
                lastHandwritingCommit = ""
            }
            10 -> {
                learnCurrentWordBeforeCursor()
                connection?.sendKeyEvent(
                    KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
                )
                lastHandwritingCommit = ""
            }
            32 -> {
                learnCurrentWordBeforeCursor()
                connection?.commitText(" ", 1)
                lastHandwritingCommit = ""
                onKeyTypedUpdateBar()
            }
            else -> {
                val textToCommit = when {
                    shifted && !key.shift.isNullOrEmpty() -> key.shift
                    shifted && key.commit != null -> key.commit.uppercase()
                    else -> key.commit
                }
                if (textToCommit != null && connection != null) {
                    handleCommitCharacter(textToCommit)
                }
            }
        }
    }

    private fun learnCurrentWordBeforeCursor() {
        val connection = currentInputConnection ?: return
        val before = connection.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val finishedWord = suggestionEngine.extractCurrentWord(before)
        if (finishedWord.isNotEmpty()) suggestionEngine.learnWord(finishedWord)
    }

    private fun updateSuggestions(forceSuggestions: Boolean = false) {
        refreshTopBarChips(forceSuggestions)
    }

    private fun onKeyTypedUpdateBar() {
        clipboardManager.dismissQuickPaste()
        refreshTopBarChips(forceSuggestions = true)
    }

    private fun refreshTopBarChips(forceSuggestions: Boolean = false) {
        if (currentPanel != ActivePanel.KEYBOARD || !::keyboardView.isInitialized) return

        val validOtp = OtpRepository.getValidOtp()
        val validClip = clipboardManager.getValidQuickPaste()
        val before = currentInputConnection?.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val currentPrefix = suggestionEngine.extractCurrentWord(before)
        val barItems = mutableListOf<String>()

        when {
            validOtp != null -> barItems.add("🔑 $validOtp")
            validClip != null -> {
                val preview = if (validClip.length > 14) validClip.take(14) + "…" else validClip
                barItems.add("📋 $preview")
            }
        }

        val remainingSlots = (3 - barItems.size).coerceAtLeast(0)
        barItems.addAll(
            suggestionEngine.getSuggestions(currentPrefix, isMyanmarActive).take(remainingSlots)
        )

        val hasActiveTyping = forceSuggestions || currentPrefix.isNotEmpty() ||
            validOtp != null || validClip != null
        ErrorDiagnostic.recordEvent(
            this,
            "TOP_BAR items=${barItems.size} otpAvailable=${validOtp != null} clipboardAvailable=${validClip != null} typing=$hasActiveTyping"
        )
        keyboardView.showSuggestions(
            barItems.take(3),
            hasActiveTyping = hasActiveTyping,
            forceSuggestions = hasActiveTyping
        )
    }

    private fun commitCandidateWord(word: String) {
        val connection = currentInputConnection ?: return
        val before = connection.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val currentPrefix = suggestionEngine.extractCurrentWord(before)
        if (currentPrefix.isNotEmpty()) {
            connection.deleteSurroundingText(currentPrefix.length, 0)
        }
        suggestionEngine.learnWord(word)
        connection.commitText("$word ", 1)
        updateSuggestions()
    }

    override fun onDestroy() {
        if (OtpRepository.onOtpChanged === otpCallback) {
            OtpRepository.onOtpChanged = null
        }
        if (::handwritingManager.isInitialized) handwritingManager.close()
        if (::clipboardManager.isInitialized) clipboardManager.release()
        if (::naraSarEngine.isInitialized) naraSarEngine.release()
        super.onDestroy()
    }

    private companion object {
        const val OTP_CANDIDATE_PREFIX = "🔑 "
    }
}
