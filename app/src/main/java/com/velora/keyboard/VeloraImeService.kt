package com.velora.keyboard

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.text.InputType
import android.view.WindowInsetsController
import android.view.WindowManager
import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.velora.keyboard.clipboard.ClipboardHistoryManager
import com.velora.keyboard.diagnostic.ErrorDiagnostic
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import com.velora.keyboard.composition.MyanmarComposer
import com.velora.keyboard.audio.FeedbackManager
import com.velora.keyboard.handwriting.HandwritingRecognizerManager
import com.velora.keyboard.model.KeySpec
import com.velora.keyboard.model.KeyboardLayoutSpec
import com.velora.keyboard.model.LayoutJsonLoader
import com.velora.keyboard.otp.OtpRepository
import com.velora.keyboard.prediction.SmartSuggestionEngine
import com.velora.keyboard.prediction.MyanmarPredictionEngine
import com.velora.keyboard.prefs.KeyboardPrefs
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.ui.ClipboardPanelView
import com.velora.keyboard.ui.IosEmojiPanelView
import com.velora.keyboard.ui.IosHandwritingView
import com.velora.keyboard.ui.IosKeyboardView
import com.velora.keyboard.ui.IosVoicePanelView
import com.velora.keyboard.voice.NaraSarEngine
import com.velora.keyboard.voice.NaraSarRuntime
import com.velora.keyboard.voice.VoiceDownloadService
import androidx.core.content.ContextCompat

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

    private val uiLanguageListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "ui_lang") refreshUiLanguageViews()
    }

    private lateinit var myanmarLayout: KeyboardLayoutSpec
    private lateinit var englishLayout: KeyboardLayoutSpec
    private lateinit var symbolsLayout: KeyboardLayoutSpec

    private var isMyanmarActive = true
    private var isSymbolsActive = false
    private var isVoiceRecording = false
    private var isVoiceModelLoaded = false
    private var isVoiceModelLoading = false
    private var voiceDownloadDialog: AlertDialog? = null
    private var voiceDownloadProgress: ProgressBar? = null
    private var voiceDownloadStatus: TextView? = null
    private var voiceDownloadReceiverRegistered = false
    private val voiceDownloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != VoiceDownloadService.ACTION_PROGRESS) return
            val status = intent.getStringExtra(VoiceDownloadService.EXTRA_STATUS).orEmpty()
            val done = intent.getBooleanExtra(VoiceDownloadService.EXTRA_DONE, false)
            voiceDownloadStatus?.text = status
            val percent = Regex("(\\d{1,3})%").find(status)?.groupValues?.get(1)?.toIntOrNull()
            voiceDownloadProgress?.let { bar ->
                bar.isIndeterminate = percent == null
                if (percent != null) bar.progress = percent.coerceIn(0, 100)
            }
            if (done && status.startsWith("✓")) {
                voiceDownloadDialog?.dismiss()
                voiceDownloadDialog = null
                prepareInstalledVoiceModel()
            } else if (done) {
                voiceDownloadStatus?.text = "$status\n${com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_download_incomplete")}"
            }
        }
    }
    private var lastHandwritingCommit = ""
    private var currentLayoutId = "my_mm_ios"
    private var preferredLayoutId = "my_mm_ios"
    private var lastLanguageLayoutId: String = "my_mm_ios"
    private var expectedComposerSelection: Pair<Int, Int>? = null
    private var isCommittingMyanmarText = false
    private var lastSpaceTapTime: Long = 0L
    private var isPasswordInput: Boolean = false
    private var isShifted: Boolean = false
    private var isCapsLock: Boolean = false
    private var lastShiftTapTime: Long = 0L
    private val capsLockWindowMs = 350L
    private val doubleSpaceWindowMs = 350L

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
        getSharedPreferences("velora_keyboard_prefs", MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(uiLanguageListener)
        ErrorDiagnosticLogger.init(this)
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
        NaraSarRuntime.attach(naraSarEngine)
        val filter = IntentFilter(VoiceDownloadService.ACTION_PROGRESS)
        ContextCompat.registerReceiver(
            this,
            voiceDownloadReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        voiceDownloadReceiverRegistered = true
        myanmarLayout = loadLayoutFromAssets("my_mm_ios")
        englishLayout = loadLayoutFromAssets("en_us_ios")
        symbolsLayout = loadLayoutFromAssets("symbols_ios")
    }

    private fun refreshUiLanguageViews() {
        if (::keyboardView.isInitialized) keyboardView.post { keyboardView.invalidate() }
        if (::handwritingView.isInitialized) handwritingView.post { handwritingView.refreshUiLanguage() }
        if (::clipboardPanelView.isInitialized) clipboardPanelView.post { clipboardPanelView.refreshUiLanguage() }
        if (::voicePanelView.isInitialized) voicePanelView.post { voicePanelView.refreshUiLanguage() }
    }

    private fun loadLayoutFromAssets(layoutId: String): KeyboardLayoutSpec {
        val assetName = "layouts/${layoutId}.json"
        return try {
            LayoutJsonLoader.loadFromAssets(this, assetName)
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logLayout("Failed loading layout: $layoutId", error)
            throw error
        }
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
                    MyanmarComposer.commitActiveSyllable(currentInputConnection)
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
                    }
                    -104 -> switchPanel(ActivePanel.CLIPBOARD)
                    -105 -> switchPanel(ActivePanel.VOICE)
                }
            }
            onCandidateSelected = { selectedWord ->
                MyanmarComposer.commitActiveSyllable(currentInputConnection)
                if (selectedWord.startsWith("🔑 ")) {
                    val otpCode = selectedWord.removePrefix("🔑 ").trim()
                    currentInputConnection?.commitText(otpCode, 1)
                    OtpRepository.consumeOtp()
                    keyboardView.showToolbar()
                } else if (selectedWord.startsWith("📋 ")) {
                    val clipToPaste = clipboardManager.consumeQuickPasteAndClearSystem()
                    if (!clipToPaste.isNullOrEmpty()) {
                        currentInputConnection?.commitText(clipToPaste, 1)
                    }
                    updateSuggestions()
                } else if (selectedWord.startsWith("Theme:")) {
                    updateSuggestions()
                } else if (isMyanmarActive && !isSymbolsActive) {
                    MyanmarPredictionEngine.commitSelectedSuggestion(
                        this@VeloraImeService, currentInputConnection, selectedWord, true
                    )
                    updateSuggestions()
                } else if (!isSymbolsActive && currentLayoutId == "en_us_ios") {
                    MyanmarPredictionEngine.commitSelectedSuggestion(
                        this@VeloraImeService, currentInputConnection, selectedWord, false
                    )
                    updateSuggestions()
                    updateEnglishAutoCaps()
                } else {
                    commitCandidateWord(selectedWord)
                }
            }
            onShiftTapped = {
                if (currentLayoutId == "en_us_ios" && !isPasswordInput) {
                    val now = System.currentTimeMillis()
                    if (isCapsLock) {
                        isCapsLock = false
                        isShifted = false
                    } else if (lastShiftTapTime != 0L && now - lastShiftTapTime <= capsLockWindowMs) {
                        isCapsLock = true
                        isShifted = true
                    } else {
                        isShifted = !isShifted
                    }
                    lastShiftTapTime = now
                } else {
                    isCapsLock = false
                    isShifted = !keyboardView.isShifted
                    lastShiftTapTime = 0L
                }
                keyboardView.isCapsLock = isCapsLock
                keyboardView.isShifted = isShifted
            }
            onKeyTriggered = { key, shifted ->
                lastShiftTapTime = 0L
                ErrorDiagnostic.recordEvent(this@VeloraImeService, "KEY label=${key.label} code=${key.code} shifted=$shifted")
                runDiagnostic("KEY label=${key.label} code=${key.code} shifted=$shifted") {
                    handleKey(key, shifted)
                    keyboardView.post {
                        isShifted = keyboardView.isShifted
                        updateEnglishAutoCaps()
                    }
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
            onPartialPreview = { previewText ->
                currentInputConnection?.let { ic ->
                    if (previewText.isEmpty()) {
                        ic.setComposingText("", 1)
                        ic.finishComposingText()
                    } else {
                        ic.setComposingText(previewText, 1)
                    }
                }
            }
            onTextCommitted = { selectedWord ->
                currentInputConnection?.let { ic ->
                    // ML Kit and the dot detector already return Unicode; do not sanitize or reorder it.
                    ic.commitText(selectedWord, 1)
                    ic.finishComposingText()
                    MyanmarComposer.resetState()
                    FeedbackManager.performKeyFeedback(this@VeloraImeService, handwritingView, 0)
                    lastHandwritingCommit = selectedWord
                    lastSpaceTapTime = 0L
                    updateSuggestions()
                }
            }
            onKeyAction = { code ->
                if (code == 32 || code == -106 || code == -5) {
                    currentInputConnection?.finishComposingText()
                    if (code == -5) handwritingView.markCurrentCandidateCommitted()
                }
                handleKeyAction(code, null)
            }
            isMyanmarMode = isMyanmarActive
            visibility = View.GONE

            onEnsureHandwritingModelReady = {
                handwritingManager.checkAndPrepareModel(if (isMyanmarActive) "my" else "en-US") { status, ready ->
                    handwritingView.post { handwritingView.setModelGateState(ready, status) }
                }
            }
            onDownloadHandwritingModel = {
                handwritingManager.downloadModel(if (isMyanmarActive) "my" else "en-US") { status, ready ->
                    handwritingView.post { handwritingView.setModelGateState(ready, status) }
                }
            }
            onInkRecognized = { ink ->
                handwritingManager.recognize(ink) { candidates ->
                    if (candidates.isNotEmpty()) {
                        handwritingView.post { handwritingView.showCandidates(candidates) }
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
                handwritingManager.checkAndPrepareModel(if (isMyanmarActive) "my" else "en-US") { status, ready ->
                    post { setModelGateState(ready, status) }
                }
                updateSuggestions()
            }

            onSwitchToKeyboard = { handleKeyAction(-106, null) }
            onSpaceClicked = { handleKeyAction(32, null) }
            onBackspaceClicked = { handleKeyAction(-5, null) }
            onEnterClicked = { handleKeyAction(10, null) }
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

        voicePanelView = IosVoicePanelView(
            context = this,
            onFinalText = { finalText ->
                val ic = currentInputConnection ?: return@IosVoicePanelView
                if (finalText.isNotBlank()) {
                    ic.commitText(finalText, 1)
                    MyanmarPredictionEngine.learnFromSpaceCommit(this, ic, isMyanmarActive && !isSymbolsActive)
                    FeedbackManager.performKeyFeedback(this, voicePanelView, 0)
                    updateSuggestions()
                }
            },
            onKeyAction = { code ->
                handleKeyAction(code, null)
            }
        ).apply {
            applyTheme(savedTheme)
            visibility = View.GONE
            onMicToggleClicked = { handleVoiceMicToggle() }
            onPauseToggleClicked = {
                if (voicePanelView.isPaused()) {
                    isVoiceRecording = voicePanelView.resumeListening()
                } else {
                    voicePanelView.pauseListening()
                    isVoiceRecording = false
                }
            }
            onCancelClicked = {
                voicePanelView.cancelListening()
                isVoiceRecording = false
            }
            onFinishClicked = {
                if (isVoiceRecording || voicePanelView.isPaused()) {
                    isVoiceRecording = false
                    voicePanelView.stopListening()
                }
            }
            onAutoStopDetected = {
                if (isVoiceRecording) {
                    isVoiceRecording = false
                    voicePanelView.stopListening()
                }
            }
            onSwitchToKeyboard = { switchPanel(ActivePanel.KEYBOARD) }
            onBackspaceClicked = { handleKeyAction(-5, null) }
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
        if (isVoiceRecording) {
            isVoiceRecording = false
            voicePanelView.stopListening()
            return
        }
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_mic_permission"))
            return
        }
        if (!naraSarEngine.hasStoragePermission()) {
            showVoiceStoragePermissionDialog()
            return
        }
        if (isVoiceModelLoaded) {
            try {
                isVoiceRecording = voicePanelView.startListening()
                if (!isVoiceRecording) voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_wait"))
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Voice panel failed to start AudioRecord", error)
                isVoiceRecording = false
                voicePanelView.setListeningState(false, com.velora.keyboard.i18n.AppStrings.text(this, "mic_start_error"))
            }
            return
        }
        if (VoiceDownloadService.isDownloading) {
            showVoiceDownloadDialog(showPrompt = false)
            return
        }
        if (naraSarEngine.isModelCachedOnDevice()) prepareInstalledVoiceModel()
        else showVoiceDownloadDialog(showPrompt = true)
    }

    private fun showVoiceStoragePermissionDialog() {
        if (voiceDownloadDialog?.isShowing == true) return
        val dialog = AlertDialog.Builder(this)
            .setTitle(com.velora.keyboard.i18n.AppStrings.text(this, "voice_storage_title"))
            .setMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_storage_permission"))
            .setNegativeButton(com.velora.keyboard.i18n.AppStrings.text(this, "voice_later"), null)
            .setPositiveButton(com.velora.keyboard.i18n.AppStrings.text(this, "voice_storage_permission_action")) { _, _ ->
                val settingsIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = android.net.Uri.parse("package:$packageName")
                    }
                } else {
                    Intent(this, MainActivity::class.java)
                }
                settingsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(settingsIntent) }.onFailure {
                    val fallback = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = android.net.Uri.parse("package:$packageName")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(fallback)
                }
            }
            .create()
        voiceDownloadDialog = dialog
        dialog.setOnDismissListener { if (voiceDownloadDialog === dialog) voiceDownloadDialog = null }
        dialog.show()
    }

    private fun checkVoiceModelWhenPanelOpens() {
        if (!naraSarEngine.hasStoragePermission()) {
            showVoiceStoragePermissionDialog()
            return
        }
        when {
            VoiceDownloadService.isDownloading -> showVoiceDownloadDialog(showPrompt = false)
            naraSarEngine.isModelCachedOnDevice() -> prepareInstalledVoiceModel()
            else -> showVoiceDownloadDialog(showPrompt = true)
        }
    }

    private fun localizeVoiceStatus(status: String): String {
        val key = when (status) {
            "VOICE_MODEL_PREPARED" -> "voice_model_prepared"
            "VOICE_MODEL_STORAGE_REQUIRED" -> "voice_model_storage_required"
            "VOICE_MODEL_MISSING_DOWNLOAD" -> "voice_model_missing_download"
            "VOICE_MODEL_OPENING" -> "voice_model_opening"
            "VOICE_MODEL_OPEN_FAILED" -> "voice_model_open_failed"
            "VOICE_MODEL_INTEGRITY_FAILED" -> "voice_model_integrity_failed"
            "VOICE_AUDIO_TOO_SHORT" -> "voice_audio_too_short"
            "VOICE_TRANSCRIPTION_FAILED" -> "voice_transcription_failed"
            "VOICE_AUDIO_UNSUPPORTED" -> "voice_audio_unsupported"
            "VOICE_MIC_START_FAILED" -> "mic_start_error"
            "VOICE_MODEL_NOT_READY" -> "voice_model_open_failed"
            else -> "voice_model_open_failed"
        }
        return com.velora.keyboard.i18n.AppStrings.text(this, key)
    }

    private fun prepareInstalledVoiceModel() {
        if (isVoiceModelLoaded || isVoiceModelLoading) return
        isVoiceModelLoading = true
        voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_model_checking"))
        naraSarEngine.ensureModelReady(
            onProgress = { message -> voicePanelView.post { voicePanelView.setStatusMessage(localizeVoiceStatus(message)) } },
            onReady = {
                isVoiceModelLoading = false
                isVoiceModelLoaded = true
                voicePanelView.post { voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_ready_speak")) }
            },
            onError = { error ->
                isVoiceModelLoading = false
                isVoiceModelLoaded = false
                voicePanelView.post {
                    voicePanelView.setStatusMessage(localizeVoiceStatus(error))
                    if (error == "VOICE_MODEL_INTEGRITY_FAILED") showVoiceDownloadDialog(showPrompt = true)
                }
            }
        )
    }

    private fun showVoiceDownloadDialog(showPrompt: Boolean) {
        if (voiceDownloadDialog?.isShowing == true) return
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.rgb(25, 31, 43))
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), 0x33FFFFFF)
            }
        }
        val title = TextView(this).apply {
            text = "VELORA Voice Model"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        val description = TextView(this).apply {
            text = if (showPrompt) listOf(
                com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_model_required"),
                com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_model_download_size"),
                com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_model_keep")
            ).joinToString("\n") else com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_model_downloading")
            textSize = 13f
            setTextColor(0xFFB8C2D1.toInt())
            setPadding(0, dp(10), 0, dp(16))
        }
        val status = TextView(this).apply {
            text = if (showPrompt) com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_download_not_started") else VoiceDownloadService.latestStatus
            textSize = 12f
            setTextColor(Color.WHITE)
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = !showPrompt
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF60A5FA.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33475566)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)).apply {
                topMargin = dp(10)
                bottomMargin = dp(8)
            }
            visibility = if (showPrompt) View.GONE else View.VISIBLE
        }
        panel.addView(title)
        panel.addView(description)
        panel.addView(status)
        panel.addView(progress)
        val dialog = AlertDialog.Builder(this)
            .setView(panel)
            .setNegativeButton(if (showPrompt) com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_later") else com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_dismiss"), null)
            .setPositiveButton(if (showPrompt) com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_download") else com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_continue_background"), null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(0xFF60A5FA.toInt())
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(0xFFB8C2D1.toInt())
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (showPrompt && !VoiceDownloadService.isDownloading) {
                    ContextCompat.startForegroundService(this, Intent(this, VoiceDownloadService::class.java))
                    description.text = com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_download_background")
                    status.text = com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_download_starting")
                    progress.visibility = View.VISIBLE
                    progress.isIndeterminate = true
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).text = com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_continue_background")
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { dialog.dismiss() }
                } else dialog.dismiss()
            }
        }
        voiceDownloadStatus = status
        voiceDownloadProgress = progress
        voiceDownloadDialog = dialog
        dialog.setOnDismissListener {
            if (voiceDownloadDialog === dialog) voiceDownloadDialog = null
            voiceDownloadStatus = null
            voiceDownloadProgress = null
        }
        dialog.show()
    }

    private fun switchPanel(target: ActivePanel) {
        MyanmarComposer.commitActiveSyllable(currentInputConnection)
        // Voice finalization replaces its active partial composition asynchronously.
        // Let its final callback commit/finish; other panels can be finalized immediately.
        if (currentPanel != ActivePanel.VOICE || target == ActivePanel.VOICE) {
            currentInputConnection?.finishComposingText()
        }
        if (::handwritingView.isInitialized && currentPanel == ActivePanel.HANDWRITING &&
            target != ActivePanel.HANDWRITING
        ) {
            handwritingView.markCurrentCandidateCommitted()
        }
        ErrorDiagnostic.recordEvent(this, "PANEL_LAYOUT target=$target")
        runDiagnostic("PANEL_LAYOUT target=$target") {
            if (currentPanel == ActivePanel.VOICE && target != ActivePanel.VOICE) {
                voicePanelView.stopListening()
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
                    refreshTopBarChips(forceSuggestions = true)
                }
                ActivePanel.HANDWRITING -> {
                    handwritingView.isMyanmarMode = isMyanmarActive
                    handwritingView.ensureHandwritingModelReady()
                }
                ActivePanel.EMOJI -> Unit
                ActivePanel.CLIPBOARD -> {
                    clipboardManager.captureCurrentClip()
                    clipboardPanelView.setClips(clipboardManager.getItems())
                }
                ActivePanel.VOICE -> {
                    voicePanelView.setListeningState(false, com.velora.keyboard.i18n.AppStrings.text(this, "voice_idle_prompt"))
                    checkVoiceModelWhenPanelOpens()
                }
            }
            applyCurrentTheme()
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        MyanmarComposer.resetState()
        lastSpaceTapTime = 0L
        lastShiftTapTime = 0L
        isCapsLock = false
        isShifted = false
        lastShiftTapTime = 0L
        if (::keyboardView.isInitialized) {
            keyboardView.isCapsLock = false
            keyboardView.isShifted = false
        }
        val editor = info ?: currentInputEditorInfo
        val inputType = editor?.inputType ?: 0
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        isPasswordInput = isPasswordField(inputClass, variation)
        val targetLayout = when {
            inputClass == InputType.TYPE_CLASS_NUMBER ||
                inputClass == InputType.TYPE_CLASS_PHONE ||
                inputClass == InputType.TYPE_CLASS_DATETIME -> "symbols_ios"
            isPasswordInput ||
                (inputClass == InputType.TYPE_CLASS_TEXT &&
                    (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                     variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                     variation == InputType.TYPE_TEXT_VARIATION_URI)) -> "en_us_ios"
            else -> preferredLayoutId
        }
        if (targetLayout != currentLayoutId) {
            when (targetLayout) {
                "symbols_ios" -> {
                    if (!isSymbolsActive) lastLanguageLayoutId = if (isMyanmarActive) "my_mm_ios" else "en_us_ios"
                    isSymbolsActive = true
                    isMyanmarActive = lastLanguageLayoutId == "my_mm_ios"
                }
                "en_us_ios" -> {
                    isSymbolsActive = false
                    isMyanmarActive = false
                    lastLanguageLayoutId = "en_us_ios"
                }
                "my_mm_ios" -> {
                    isSymbolsActive = false
                    isMyanmarActive = true
                    lastLanguageLayoutId = "my_mm_ios"
                }
            }
            if (::keyboardView.isInitialized) applyActiveLayout("INPUT_TYPE_AUTO_LAYOUT")
        }
        if (::keyboardView.isInitialized) {
            val action = (editor?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
            keyboardView.setImeActionType(action, isMyanmarActive)
            applyCurrentTheme()
            keyboardView.heightScale = KeyboardPrefs.getHeightScale(this) / 100f
            keyboardView.showKeyHints = KeyboardPrefs.isShowHintsEnabled(this)
            clipboardManager.captureCurrentClip()
            switchPanel(ActivePanel.KEYBOARD)
            refreshTopBarChips()
        }
        updateEnglishAutoCaps()
    }

    private fun isPasswordField(inputClass: Int, variation: Int): Boolean {
        return (inputClass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            )) || (inputClass == InputType.TYPE_CLASS_NUMBER &&
                variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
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
        val wasVoicePanel = currentPanel == ActivePanel.VOICE
        MyanmarComposer.commitActiveSyllable(currentInputConnection)
        if (::voicePanelView.isInitialized) voicePanelView.stopListening()
        isVoiceRecording = false
        super.onFinishInputView(finishingInput)
        if (!wasVoicePanel) currentInputConnection?.finishComposingText()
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
                if (candidatesStart == -1 && candidatesEnd == -1) {
                    MyanmarComposer.resetState()
                }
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
        if (currentLayoutId == "en_us_ios") {
            keyboardView.post { updateEnglishAutoCaps() }
        }
    }


    private fun updateEnglishAutoCaps() {
        if (!::keyboardView.isInitialized) return
        if (currentLayoutId != "en_us_ios" || isPasswordInput || isCapsLock) return
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(8, 0)?.toString().orEmpty()
        val trimmed = before.trimEnd()
        val last = trimmed.lastOrNull()
        val shouldCap = before.isEmpty() || before.endsWith("\n") ||
            (last == '.' || last == '!' || last == '?')
        if (isShifted != shouldCap) {
            isShifted = shouldCap
            keyboardView.isShifted = shouldCap
        }
        keyboardView.isCapsLock = false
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
        MyanmarComposer.commitActiveSyllable(currentInputConnection)
        currentLayoutId = when {
            isSymbolsActive -> "symbols_ios"
            isMyanmarActive -> "my_mm_ios"
            else -> "en_us_ios"
        }
        if (currentLayoutId != "symbols_ios" &&
            source != "INPUT_TYPE_AUTO_LAYOUT" && source != "PANEL_KEYBOARD_LAYOUT"
        ) {
            preferredLayoutId = currentLayoutId
            lastLanguageLayoutId = currentLayoutId
        }
        isCapsLock = false
        isShifted = false
        if (::keyboardView.isInitialized) {
            keyboardView.isCapsLock = false
            keyboardView.isShifted = false
        }
        ErrorDiagnostic.recordEvent(this, source)
        runDiagnostic(source) {
            keyboardView.layoutSpec = activeLayout()
            val action = (currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
            keyboardView.setImeActionType(action, isMyanmarActive)
            updateEnglishAutoCaps()
            keyboardView.requestLayout()
            keyboardView.invalidate()
        }
    }

    private fun activeLayout(): KeyboardLayoutSpec {
        if (!isSymbolsActive) return if (isMyanmarActive) myanmarLayout else englishLayout
        val isMyanmarContext = lastLanguageLayoutId == "my_mm_ios"
        val sourceRows = symbolsLayout.rows
        if (sourceRows.size < 4) return symbolsLayout
        val mmDigits = listOf("၁", "၂", "၃", "၄", "၅", "၆", "၇", "၈", "၉", "၀")
        val enDigits = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0")
        val targetDigits = if (isMyanmarContext) mmDigits else enDigits
        val row1 = sourceRows[0].mapIndexed { index, key ->
            targetDigits.getOrNull(index)?.let { digit ->
                key.copy(label = digit, commit = digit, code = digit.codePointAt(0))
            } ?: key
        }
        val row2 = sourceRows[1].mapIndexed { index, key ->
            if (index == 6) {
                if (isMyanmarContext) key.copy(label = "ကျပ်", commit = "ကျပ်", code = -202)
                else key.copy(label = "\$", commit = "\$", code = '\$'.code)
            } else key
        }
        val row3 = if (isMyanmarContext) {
            val shifts = listOf("၎", "၏", "ဤ", "ဥ", "ဦ", "ဧ", "ဪ")
            sourceRows[2].mapIndexed { index, key ->
                if (index in 1..7) key.copy(shift = shifts[index - 1]) else key
            }
        } else {
            val punctuation = listOf(".", ",", "?", "!", "'")
            listOf(sourceRows[2].first()) + punctuation.map { symbol ->
                KeySpec(symbol, symbol, symbol, emptyList(), symbol.codePointAt(0), 1.4f, false)
            } + sourceRows[2].last()
        }
        val row4 = sourceRows[3].map { key ->
            when (key.code) {
                -2 -> key.copy(label = if (isMyanmarContext) "ကခဂ" else "ABC")
                32 -> key.copy(label = if (isMyanmarContext) "မြန်မာ" else "space")
                else -> key
            }
        }
        return symbolsLayout.copy(rows = listOf(row1, row2, row3, row4))
    }

    private fun handleKey(key: KeySpec, shifted: Boolean) {
        FeedbackManager.performKeyFeedback(this, if (::keyboardView.isInitialized) keyboardView else null, key.code)
        if (key.code != 32) lastSpaceTapTime = 0L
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
                MyanmarComposer.commitActiveSyllable(connection)
                if (isSymbolsActive) {
                    isSymbolsActive = false
                    isMyanmarActive = lastLanguageLayoutId == "my_mm_ios"
                    applyActiveLayout("SYMBOL_LAYOUT_RETURN")
                } else {
                    lastLanguageLayoutId = if (isMyanmarActive) "my_mm_ios" else "en_us_ios"
                    isSymbolsActive = true
                    applyActiveLayout("SYMBOL_LAYOUT_TOGGLE")
                }
            }
            -101 -> {
                MyanmarComposer.commitActiveSyllable(connection)
                val nextLayout = if (lastLanguageLayoutId == "my_mm_ios") "en_us_ios" else "my_mm_ios"
                lastLanguageLayoutId = nextLayout
                isSymbolsActive = false
                isMyanmarActive = nextLayout == "my_mm_ios"
                applyActiveLayout("LANGUAGE_LAYOUT_TOGGLE")
                handwritingView.isMyanmarMode = isMyanmarActive
                updateSuggestions()
            }
            -202 -> {
                MyanmarComposer.commitActiveSyllable(connection)
                connection?.commitText("ကျပ်", 1)
                onKeyTypedUpdateBar()
            }
            -5 -> {
                handleBackspace()
                lastHandwritingCommit = ""
                updateEnglishAutoCaps()
            }
            10 -> {
                MyanmarComposer.commitActiveSyllable(connection)
                learnCurrentWordBeforeCursor()
                connection?.sendKeyEvent(
                    KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
                )
                lastHandwritingCommit = ""
                updateEnglishAutoCaps()
            }
            32 -> handleSpacebarDoubleTap()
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
        MyanmarPredictionEngine.learnFromSpaceCommit(
            this, connection, currentLayoutId == "my_mm_ios"
        )
    }

    private fun handleSpacebarDoubleTap() {
        val ic = currentInputConnection ?: return
        MyanmarComposer.commitActiveSyllable(ic)
        val now = System.currentTimeMillis()
        val before = ic.getTextBeforeCursor(3, 0)?.toString().orEmpty()
        val previousIsWord = before.length >= 2 &&
            before.endsWith(" ") &&
            !before[before.length - 2].isWhitespace() &&
            before[before.length - 2] != '။' &&
            before[before.length - 2] != '.'
        if (now - lastSpaceTapTime <= doubleSpaceWindowMs && previousIsWord) {
            val period = if (currentLayoutId == "my_mm_ios") "။ " else ". "
            ic.beginBatchEdit()
            try {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(period, 1)
            } finally {
                ic.endBatchEdit()
            }
            lastSpaceTapTime = 0L
        } else {
            learnCurrentWordBeforeCursor()
            ic.commitText(" ", 1)
            lastSpaceTapTime = now
        }
        lastHandwritingCommit = ""
        onKeyTypedUpdateBar()
        updateEnglishAutoCaps()
    }

    private fun handleKeyAction(code: Int, label: String?) {
        if (code != -106) {
            val ic = currentInputConnection ?: run {
                ErrorDiagnosticLogger.logTouch("InputConnection is null on key code=$code")
                return
            }
        }
        FeedbackManager.performKeyFeedback(this, if (::handwritingView.isInitialized) handwritingView else null, code)
        if (code != 32) lastSpaceTapTime = 0L
        when (code) {
            -106 -> switchPanel(ActivePanel.KEYBOARD)
            -2 -> {
                val ic = currentInputConnection
                MyanmarComposer.commitActiveSyllable(ic)
                if (isSymbolsActive) {
                    isSymbolsActive = false
                    isMyanmarActive = lastLanguageLayoutId == "my_mm_ios"
                    applyActiveLayout("SYMBOL_LAYOUT_RETURN")
                } else {
                    lastLanguageLayoutId = if (isMyanmarActive) "my_mm_ios" else "en_us_ios"
                    isSymbolsActive = true
                    applyActiveLayout("SYMBOL_LAYOUT_TOGGLE")
                }
            }
            -101 -> {
                val ic = currentInputConnection
                MyanmarComposer.commitActiveSyllable(ic)
                val nextLayout = if (lastLanguageLayoutId == "my_mm_ios") "en_us_ios" else "my_mm_ios"
                lastLanguageLayoutId = nextLayout
                isSymbolsActive = false
                isMyanmarActive = nextLayout == "my_mm_ios"
                applyActiveLayout("LANGUAGE_LAYOUT_TOGGLE")
                updateSuggestions()
            }
            -202 -> {
                val ic = currentInputConnection
                MyanmarComposer.commitActiveSyllable(ic)
                ic?.commitText("ကျပ်", 1)
                onKeyTypedUpdateBar()
            }
            -5 -> {
                if (currentPanel == ActivePanel.VOICE || currentPanel == ActivePanel.HANDWRITING) {
                    currentInputConnection?.finishComposingText()
                }
                handleBackspace()
                lastHandwritingCommit = ""
                refreshTopBarChips(forceSuggestions = true)
            }
            32 -> handleSpacebarDoubleTap()
            10 -> {
                MyanmarComposer.commitActiveSyllable(currentInputConnection)
                learnCurrentWordBeforeCursor()
                currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                lastHandwritingCommit = ""
                updateSuggestions()
            }
            else -> if (!label.isNullOrEmpty()) handleCommitCharacter(label)
        }
    }

    private fun updateSuggestions(forceSuggestions: Boolean = false) {
        refreshTopBarChips(forceSuggestions)
    }

    private fun onKeyTypedUpdateBar() {
        clipboardManager.dismissQuickPaste()
        refreshTopBarChips(forceSuggestions = true)
    }

    private fun refreshTopBarChips(forceSuggestions: Boolean = false) {
        try {
        if (currentPanel != ActivePanel.KEYBOARD || !::keyboardView.isInitialized) return
        if (isPasswordInput) {
            keyboardView.showSuggestions(emptyList(), hasActiveTyping = false, forceSuggestions = true)
            return
        }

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
        val dynamicSuggestions = if (!isSymbolsActive) {
            MyanmarPredictionEngine.getSuggestions(
                this, currentInputConnection, isMyanmarActive
            )
        } else {
            suggestionEngine.getSuggestions(currentPrefix, false)
        }
        barItems.addAll(dynamicSuggestions.take(remainingSlots))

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
    
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logCandidate("TopBar suggestion update failed", error)
        }
    }

    private fun commitCandidateWord(word: String) {
        val connection = currentInputConnection ?: run {
            ErrorDiagnosticLogger.logTouch("InputConnection is null while committing candidate")
            return
        }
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
        getSharedPreferences("velora_keyboard_prefs", MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(uiLanguageListener)
        if (OtpRepository.onOtpChanged === otpCallback) {
            OtpRepository.onOtpChanged = null
        }
        if (::handwritingManager.isInitialized) handwritingManager.close()
        if (::clipboardManager.isInitialized) clipboardManager.release()
        voiceDownloadDialog?.dismiss()
        if (voiceDownloadReceiverRegistered) {
            unregisterReceiver(voiceDownloadReceiver)
            voiceDownloadReceiverRegistered = false
        }
        if (::naraSarEngine.isInitialized) {
            NaraSarRuntime.detach(naraSarEngine)
            naraSarEngine.release()
        }
        super.onDestroy()
    }

    private companion object {
        const val OTP_CANDIDATE_PREFIX = "🔑 "
    }
}
