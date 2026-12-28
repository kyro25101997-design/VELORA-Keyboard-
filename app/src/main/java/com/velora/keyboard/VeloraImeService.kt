package com.velora.keyboard

import android.Manifest
import android.content.pm.PackageManager
import android.content.pm.ApplicationInfo
import android.inputmethodservice.InputMethodService
import android.inputmethodservice.InputMethodService.Insets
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
import com.velora.keyboard.ui.CandidateBarView
import com.velora.keyboard.ui.ClipboardPanelView
import com.velora.keyboard.ui.IosEmojiPanelView
import com.velora.keyboard.ui.IosHandwritingView
import com.velora.keyboard.ui.IosKeyboardView
import com.velora.keyboard.ui.IosVoicePanelView
import com.velora.keyboard.voice.NaraSarEngine
import com.velora.keyboard.voice.VoiceDownloadService

class VeloraImeService : InputMethodService() {

    private lateinit var candidateBar: CandidateBarView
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
    private var displayedClipboardClip: String? = null

    private enum class ActivePanel { KEYBOARD, HANDWRITING, EMOJI, CLIPBOARD, VOICE }
    private var currentPanel = ActivePanel.KEYBOARD

    private val otpCallback: (String) -> Unit = {
        if (::candidateBar.isInitialized) {
            candidateBar.post { updateSuggestions() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        OtpRepository.onOtpReceived = otpCallback
        suggestionEngine = SmartSuggestionEngine(this)
        handwritingManager = HandwritingRecognizerManager()
        clipboardManager = ClipboardHistoryManager(this)
        clipboardManager.onNewClipAvailable = {
            if (::candidateBar.isInitialized) {
                candidateBar.post { updateSuggestions() }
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

        candidateBar = CandidateBarView(this).apply {
            applyTheme(savedTheme)
            showToolbar()
            onToolbarAction = { code ->
                when (code) {
                    -100 -> {
                        val (label, resolvedTheme) = KeyboardPrefs.cycleNextThemeMode(this@VeloraImeService)
                        keyboardView.theme = resolvedTheme
                        candidateBar.showSuggestions(listOf(label), true)
                        candidateBar.postDelayed({ updateSuggestions() }, 1000L)
                    }
                    -102 -> {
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
                    showToolbar()
                } else if (selectedWord.startsWith("📋 ")) {
                    // Paste the exact clip whose preview was rendered.
                    val clipToPaste = displayedClipboardClip
                    if (!clipToPaste.isNullOrEmpty()) {
                        currentInputConnection?.commitText(clipToPaste, 1)
                    }
                    displayedClipboardClip = null
                    updateSuggestions()
                } else if (selectedWord.startsWith("Theme:")) {
                    updateSuggestions()
                } else if (currentPanel == ActivePanel.HANDWRITING) {
                    currentInputConnection?.let { connection ->
                        if (lastHandwritingCommit.isNotEmpty()) {
                            connection.deleteSurroundingText(lastHandwritingCommit.length, 0)
                        }
                        connection.commitText(selectedWord, 1)
                    }
                    lastHandwritingCommit = selectedWord
                } else {
                    commitCandidateWord(selectedWord)
                }
            }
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
                    currentInputConnection?.let { MyanmarComposer.smartDelete(it) }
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
                    candidateBar.applyTheme(newTheme)
                    if (::handwritingView.isInitialized) handwritingView.theme = newTheme
                    if (::emojiPanelView.isInitialized) emojiPanelView.applyTheme(newTheme)
                    if (::clipboardPanelView.isInitialized) clipboardPanelView.applyTheme(newTheme)
                    if (::voicePanelView.isInitialized) voicePanelView.applyTheme(newTheme)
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
                        candidateBar.showSuggestions(candidates, true)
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
                performEnterAction()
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

        container.addView(
            candidateBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (46f * resources.displayMetrics.density).toInt()
            )
        )
        container.addView(keyboardView)
        container.addView(handwritingView)
        container.addView(emojiPanelView)
        container.addView(clipboardPanelView)
        container.addView(voicePanelView)
        return container
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        if (!isFullscreenMode) {
            outInsets.contentTopInsets = 0
            outInsets.visibleTopInsets = 0
            outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_FRAME
        }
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

        currentPanel = target
        keyboardView.visibility = if (target == ActivePanel.KEYBOARD) View.VISIBLE else View.GONE
        handwritingView.visibility = if (target == ActivePanel.HANDWRITING) View.VISIBLE else View.GONE
        emojiPanelView.visibility = if (target == ActivePanel.EMOJI) View.VISIBLE else View.GONE
        clipboardPanelView.visibility = if (target == ActivePanel.CLIPBOARD) View.VISIBLE else View.GONE
        voicePanelView.visibility = if (target == ActivePanel.VOICE) View.VISIBLE else View.GONE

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
            ActivePanel.VOICE -> {
                voicePanelView.setListeningState(
                    isVoiceRecording,
                    if (isVoiceRecording) "နားထောင်နေပါသည်... ပြီးလျှင် ⏹️ ကို နှိပ်ပါ"
                    else "မိုက်ခရိုဖုန်းကို နှိပ်ပြီး စကားပြောပါ"
                )
            }
        }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::keyboardView.isInitialized && ::candidateBar.isInitialized) {
            val savedTheme = KeyboardPrefs.resolveActiveTheme(this)
            keyboardView.theme = savedTheme
            handwritingView.theme = savedTheme
            emojiPanelView.applyTheme(savedTheme)
            clipboardPanelView.applyTheme(savedTheme)
            voicePanelView.applyTheme(savedTheme)
            candidateBar.applyTheme(savedTheme)
            keyboardView.heightScale = KeyboardPrefs.getHeightScale(this) / 100f
            keyboardView.showKeyHints = KeyboardPrefs.isShowHintsEnabled(this)
            clipboardManager.captureCurrentClip()
            switchPanel(ActivePanel.KEYBOARD)
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (::keyboardView.isInitialized) {
            // Settings may have changed while the IME window was hidden.
            keyboardView.showKeyHints = KeyboardPrefs.isShowHintsEnabled(this)
            val activeTheme = KeyboardPrefs.resolveActiveTheme(this)
            keyboardView.theme = activeTheme
            if (::candidateBar.isInitialized) {
                candidateBar.applyTheme(activeTheme)
                candidateBar.visibility = View.VISIBLE
                candidateBar.alpha = 1f
            }
            ErrorDiagnostic.recordEvent(
                this,
                "IME_WINDOW_SHOWN hints=${keyboardView.showKeyHints} theme=${activeTheme.id}"
            )
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::keyboardView.isInitialized) {
            val activeTheme = KeyboardPrefs.resolveActiveTheme(this)
            keyboardView.theme = activeTheme
            if (::handwritingView.isInitialized) handwritingView.theme = activeTheme
            if (::emojiPanelView.isInitialized) emojiPanelView.applyTheme(activeTheme)
            if (::clipboardPanelView.isInitialized) clipboardPanelView.applyTheme(activeTheme)
            if (::voicePanelView.isInitialized) voicePanelView.applyTheme(activeTheme)
            if (::candidateBar.isInitialized) candidateBar.applyTheme(activeTheme)
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (isVoiceRecording && ::naraSarEngine.isInitialized) {
            naraSarEngine.cancelRecording()
            isVoiceRecording = false
        }
        super.onFinishInputView(finishingInput)
    }

    private inline fun runDiagnostic(source: String, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            ErrorDiagnostic.record(this, source, error)
        }
    }

    private fun applyActiveLayout(source: String) {
        ErrorDiagnostic.recordEvent(this, source)
        runDiagnostic(source) {
            keyboardView.layoutSpec = activeLayout()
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
                connection?.let { MyanmarComposer.smartDelete(it) }
                lastHandwritingCommit = ""
            }
            10 -> {
                learnCurrentWordBeforeCursor()
                performEnterAction()
                lastHandwritingCommit = ""
            }
            32 -> {
                learnCurrentWordBeforeCursor()
                connection?.commitText(" ", 1)
                lastHandwritingCommit = ""
            }
            else -> {
                val textToCommit = when {
                    shifted && !key.shift.isNullOrEmpty() -> key.shift
                    shifted && key.commit != null -> key.commit.uppercase()
                    else -> key.commit
                }
                if (textToCommit != null && connection != null) {
                    if (isMyanmarActive && !isSymbolsActive) {
                        MyanmarComposer.commitMyanmarText(connection, textToCommit)
                    } else {
                        connection.commitText(textToCommit, 1)
                    }
                }
            }
        }
    }

    private fun performEnterAction() {
        val handled = try {
            sendDefaultEditorAction(true)
        } catch (_: Exception) {
            false
        }
        if (!handled) {
            currentInputConnection?.let { connection ->
                connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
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
        val ic = currentInputConnection
        if (ic == null) {
            candidateBar.showSuggestions(emptyList(), hasActiveTyping = false)
            return
        }

        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val currentPrefix = suggestionEngine.extractCurrentWord(before)
        val activeOtp = OtpRepository.getActiveOtp()
        val activeClip = clipboardManager.activeBarClip
        displayedClipboardClip = activeClip

        val suggestions = mutableListOf<String>()
        if (activeOtp != null) {
            suggestions.add("🔑 $activeOtp")
        }
        if (activeClip != null && activeClip != activeOtp) {
            val preview = if (activeClip.length > 14) activeClip.take(14) + "…" else activeClip
            suggestions.add("📋 $preview")
        }
        val engineSuggestions = suggestionEngine.getSuggestions(currentPrefix, isMyanmarActive)
        suggestions.addAll(engineSuggestions)
        val suggestionUiTestActive =
            (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
                currentPrefix.isNotEmpty() &&
                engineSuggestions.isEmpty() &&
                activeOtp == null &&
                activeClip == null
        if (suggestionUiTestActive) {
            // Temporary debug-only probe: if these render, CandidateBar UI works
            // and the empty result is coming from the prediction/dictionary path.
            suggestions.clear()
            suggestions.addAll(listOf("စမ်းသပ်", "မင်္ဂလာပါ", "ကောင်းပါတယ်"))
        }
        ErrorDiagnostic.recordEvent(
            this,
            "SUGGESTION_TRACE prefixLength=${currentPrefix.length} prefix=${currentPrefix} myanmar=${isMyanmarActive} engineCount=${engineSuggestions.size} dict=${suggestionEngine.dictionaryStats()} uiTest=${suggestionUiTestActive} first=${engineSuggestions.firstOrNull().orEmpty()}"
        )

        // OTP/clipboard availability alone is not typing. Idle must always show
        // the toolbar; their candidates are shown only while a word is being typed.
        val hasActiveTyping = currentPrefix.isNotEmpty()
        val selectedMode = if (hasActiveTyping && !forceSuggestions) "SUGGESTIONS" else "TOOLBAR"
        ErrorDiagnostic.recordEvent(this, "CANDIDATE_EXPECTED mode=$selectedMode typing=$hasActiveTyping otpAvailable=${activeOtp != null} clipboardAvailable=${activeClip != null} force=$forceSuggestions")
        candidateBar.showSuggestions(
            suggestions.take(3),
            hasActiveTyping = hasActiveTyping,
            forceSuggestions = forceSuggestions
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
        if (OtpRepository.onOtpReceived === otpCallback) {
            OtpRepository.onOtpReceived = null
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
