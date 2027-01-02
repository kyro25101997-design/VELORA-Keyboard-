package com.velora.keyboard

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.app.ActivityManager
import android.content.res.Configuration
import android.os.Build
import android.text.InputType
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.Window
import android.view.FrameMetrics
import android.os.Handler
import android.os.HandlerThread
import java.util.Locale
import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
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
import com.velora.keyboard.ui.ShiftState
import com.velora.keyboard.ui.IosVoicePanelView
import com.velora.keyboard.ui.PaliPanelView
import com.velora.keyboard.voice.NaraSarEngine
import com.velora.keyboard.voice.NaraSarRuntime
import com.velora.keyboard.voice.VoiceDownloadService
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val ACTION_REQUEST_VOICE_MIC_PERMISSION = "com.velora.keyboard.ACTION_REQUEST_VOICE_MIC_PERMISSION"

/**
 * Clears a handwriting composing preview without finalizing the composing span.
 * Keeping this operation batched avoids exposing an intermediate editor state.
 */
internal fun clearHandwritingPreviewAtomically(ic: InputConnection) {
    ic.beginBatchEdit()
    try {
        ic.setComposingText("", 1)
    } finally {
        ic.endBatchEdit()
    }
}

/**
 * Finalizes handwriting text without recommitting an already-visible preview.
 * Some HyperOS/Android editors duplicate text if the same composing value is
 * submitted again immediately before finishComposingText().
 */
internal fun commitHandwritingCandidateAtomically(
    ic: InputConnection,
    selectedWord: String,
    hasActiveComposingPreview: Boolean,
    lastComposingPreviewText: String
): Boolean {
    ic.beginBatchEdit()
    try {
        if (hasActiveComposingPreview) {
            if (selectedWord != lastComposingPreviewText) {
                // Replace the preview only when the selected candidate differs.
                // If the editor rejects the composing update, commitText still
                // replaces the active composing span atomically.
                if (!ic.setComposingText(selectedWord, 1)) {
                    ic.commitText(selectedWord, 1)
                    return false
                }
            }
            // If the candidate matches the visible preview, finishing alone
            // finalizes it in place and avoids HyperOS editor duplication.
            ic.finishComposingText()
            return true
        }
        ic.commitText(selectedWord, 1)
        return false
    } finally {
        ic.endBatchEdit()
    }
}

class VeloraImeService : InputMethodService() {

    private lateinit var keyboardView: IosKeyboardView
    private lateinit var panelContainer: LinearLayout
    private lateinit var panelLayoutParams: LinearLayout.LayoutParams

    private val handwritingViewDelegate = lazy(LazyThreadSafetyMode.NONE) {
        IosHandwritingView(this).apply {
                    theme = keyboardView.theme
                    onPartialPreview = { previewText ->
                        val ic = currentInputConnection
                        if (previewText.isEmpty()) {
                            hasActiveComposingPreview = false
                            lastComposingPreviewText = ""
                            if (ic != null) clearHandwritingPreviewAtomically(ic)
                        } else {
                            hasActiveComposingPreview = ic?.setComposingText(previewText, 1) == true
                            lastComposingPreviewText =
                                if (hasActiveComposingPreview) previewText else ""
                        }
                    }
                    onTextCommitted = { selectedWord ->
                        currentInputConnection?.let { ic ->
                            // Consume the preview state before committing so this candidate is finalized once.
                            val hadActiveComposingPreview = hasActiveComposingPreview
                            val previousPreviewText = lastComposingPreviewText
                            hasActiveComposingPreview = false
                            lastComposingPreviewText = ""
                            commitHandwritingCandidateAtomically(
                                ic,
                                selectedWord,
                                hadActiveComposingPreview,
                                previousPreviewText
                            )
                            MyanmarComposer.resetState()
                            FeedbackManager.performKeyFeedback(this@VeloraImeService, handwritingView, 0)
                            lastHandwritingCommit = selectedWord
                            lastSpaceTapTime = 0L
                            updateSuggestions()
                        }
                    }
                    onKeyAction = { code ->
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
                    onInkRecognized = { ink, generation ->
                        handwritingManager.recognize(ink) { candidates ->
                            if (candidates.isNotEmpty()) {
                                handwritingView.post {
                                    if (currentPanel == ActivePanel.HANDWRITING &&
                                        handwritingView.isRecognitionGenerationCurrent(generation)
                                    ) {
                                        handwritingView.showCandidates(candidates, generation)
                                    }
                                }
                            }
                        }
                    }
        
                    onToggleLanguage = {
                        // Prevent a previously scheduled idle unload from racing the
                        // new language's recognizer preparation.
                        handwritingIdleUnloadJob?.cancel()
                        handwritingIdleUnloadJob = null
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
                }.also { panelContainer?.addView(it, panelLayoutParamsForCurrentHeight()) }
    }
    private val handwritingView: IosHandwritingView by handwritingViewDelegate

    private val emojiPanelViewDelegate = lazy(LazyThreadSafetyMode.NONE) {
        IosEmojiPanelView(this).apply {
                    applyTheme(keyboardView.theme)
                    visibility = View.GONE
                    onEmojiSelected = { emoji ->
                        currentInputConnection?.commitText(emoji, 1)
                        updateSuggestions()
                    }
                    onSwitchToKeyboard = { switchPanel(ActivePanel.KEYBOARD) }
                    onSearchModeChanged = { active ->
                        if (active) {
                            val stripHeight = (88f * resources.displayMetrics.density).toInt()
                            val totalHeight = lastKeyboardHeight.takeIf { it > 0 } ?: keyboardView.height
                            val keyboardHeight = (totalHeight - stripHeight)
                                .coerceAtLeast((140f * resources.displayMetrics.density).toInt())
                            keyboardView.layoutParams = (keyboardView.layoutParams as LinearLayout.LayoutParams).apply {
                                height = keyboardHeight
                            }
                            emojiPanelView.layoutParams = (emojiPanelView.layoutParams as LinearLayout.LayoutParams).apply {
                                height = stripHeight
                            }
                            emojiPanelView.visibility = View.VISIBLE
                            keyboardView.visibility = View.VISIBLE
                            keyboardView.requestLayout()
                            emojiPanelView.requestLayout()
                        } else {
                            emojiSearchTransition = true
                            switchPanel(ActivePanel.KEYBOARD)
                            emojiSearchTransition = false
                        }
                    }
                    onBackspaceClicked = {
                        currentInputConnection?.let { MyanmarComposer.smartDelete(it) }
                        updateSuggestions()
                    }
                }.also { panelContainer?.addView(it, 0, panelLayoutParamsForCurrentHeight()) }
    }
    private val emojiPanelView: IosEmojiPanelView by emojiPanelViewDelegate

    private val clipboardPanelViewDelegate = lazy(LazyThreadSafetyMode.NONE) {
        ClipboardPanelView(this).apply {
                    applyTheme(keyboardView.theme)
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
                }.also { panelContainer?.addView(it, panelLayoutParamsForCurrentHeight()) }
    }
    private val clipboardPanelView: ClipboardPanelView by clipboardPanelViewDelegate

    private val voicePanelViewDelegate = lazy(LazyThreadSafetyMode.NONE) {
        IosVoicePanelView(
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
                    applyTheme(keyboardView.theme)
                    visibility = View.GONE
                    onMicToggleClicked = { handleVoiceMicToggle() }
                    onDownloadModelClicked = {
                        if (!VoiceDownloadService.isDownloading) {
                            ContextCompat.startForegroundService(
                                this@VeloraImeService,
                                Intent(this@VeloraImeService, VoiceDownloadService::class.java)
                            )
                            voicePanelView.showDownloadGate(true, com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_download_starting"), null)
                        }
                    }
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
                }.also { panelContainer?.addView(it, panelLayoutParamsForCurrentHeight()) }
    }
    private val voicePanelView: IosVoicePanelView by voicePanelViewDelegate

    private val paliPanelViewDelegate = lazy(LazyThreadSafetyMode.NONE) {
        PaliPanelView(
                    context = this,
                    onConjunctSelected = { conjunct ->
                        val ic = currentInputConnection
                        if (ic != null) {
                            ic.beginBatchEdit()
                            try {
                                ic.commitText(conjunct, 1)
                            } finally {
                                ic.endBatchEdit()
                            }
                            updateSuggestions()
                        }
                    },
                    onBackspace = {
                        handleBackspace()
                        updateSuggestions()
                    },
                    onBackToKeyboard = { switchPanel(ActivePanel.KEYBOARD) }
                ).apply {
                    applyTheme(keyboardView.theme)
                    visibility = View.GONE
                }.also { panelContainer?.addView(it, panelLayoutParamsForCurrentHeight()) }
    }
    private val paliPanelView: PaliPanelView by paliPanelViewDelegate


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
    private var voiceDownloadReceiverRegistered = false
    private val voiceDownloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                VoiceDownloadService.ACTION_PROGRESS -> {
                    val status = intent.getStringExtra(VoiceDownloadService.EXTRA_STATUS).orEmpty()
                    val done = intent.getBooleanExtra(VoiceDownloadService.EXTRA_DONE, false)
                    val percent = Regex("(\\d{1,3})%").find(status)?.groupValues?.get(1)?.toIntOrNull()
                    if (voicePanelViewDelegate.isInitialized()) voicePanelView.showDownloadGate(!done, status, percent)
                    if (done && status.startsWith("✓")) {
                        // A verified new version is now active; reload it before the next session.
                        naraSarEngine.invalidateLoadedState()
                        isVoiceModelLoaded = false
                        if (voicePanelViewDelegate.isInitialized()) voicePanelView.showVoiceReadyUi()
                        prepareInstalledVoiceModel(autoStartAfterReady = true)
                    }
                }
                ACTION_VOICE_MIC_PERMISSION_RESULT -> {
                    val granted = intent.getBooleanExtra(EXTRA_VOICE_MIC_GRANTED, false)
                    if (granted && voicePanelViewDelegate.isInitialized() && currentPanel == ActivePanel.VOICE) {
                        if (isVoiceModelLoaded && naraSarEngine.isModelReady(this@VeloraImeService)) {
                            startVoiceCaptureAfterModelReady()
                        } else {
                            prepareInstalledVoiceModel(autoStartAfterReady = true)
                        }
                    } else if (!granted && voicePanelViewDelegate.isInitialized()) {
                        voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this@VeloraImeService, "voice_mic_permission"))
                    }
                }
            }
        }
    }
    private var hasActiveComposingPreview = false
    private var lastComposingPreviewText = ""
    private var lastHandwritingCommit = ""
    private var currentLayoutId = "my_mm_ios"
    private var preferredLayoutId = "my_mm_ios"
    private var lastLanguageLayoutId: String = "my_mm_ios"
    private var expectedComposerSelection: Pair<Int, Int>? = null
    // Reuse the request object on the per-keystroke InputConnection hot path.
    private val extractedTextRequest = android.view.inputmethod.ExtractedTextRequest()
    private var isCommittingMyanmarText = false
    private var lastSpaceTapTime: Long = 0L
    private var isPasswordInput: Boolean = false
    private var shiftState: ShiftState = ShiftState.OFF
    private val isShifted: Boolean get() = shiftState != ShiftState.OFF
    private val isCapsLock: Boolean get() = shiftState == ShiftState.CAPS_LOCKED
    private var lastShiftTapTime: Long = 0L
    private val capsLockWindowMs = 350L
    private val doubleSpaceWindowMs = 350L

    private enum class ActivePanel { KEYBOARD, HANDWRITING, EMOJI, CLIPBOARD, VOICE, PALI }
    private var currentPanel = ActivePanel.KEYBOARD
    private var lastKeyboardHeight = 0
    private var emojiSearchTransition = false
    private val isEmojiSearchMode: Boolean
        get() = emojiPanelViewDelegate.isInitialized() && emojiPanelView.isSearchMode
    private val suggestionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var suggestionJob: Job? = null
    private var panelPrewarmJob: Job? = null
    private var handwritingIdleUnloadJob: Job? = null
    private var voiceIdleUnloadJob: Job? = null

    private val adaptiveModelIdleTimeoutMs: Long by lazy {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also(activityManager::getMemoryInfo)
        if (activityManager.isLowRamDevice || memoryInfo.totalMem <= 4_500_000_000L) 20_000L else 45_000L
    }
    private var isHandlingKeyboardKey = false
    private var suggestionsScheduledDuringKeyHandling = false
    private var autoCapsUpdatedDuringKeyHandling = false

    private fun panelLayoutParamsForCurrentHeight(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            lastKeyboardHeight.takeIf { it > 0 } ?: LinearLayout.LayoutParams.WRAP_CONTENT
        )

    /** Update panel geometry only when the measured keyboard height actually changes. */
    private fun syncPanelHeight(panel: View) {
        val height = lastKeyboardHeight
        if (height <= 0) return
        val targetHeight = if (emojiPanelViewDelegate.isInitialized() && panel === emojiPanelView && isEmojiSearchMode) {
            (88f * resources.displayMetrics.density).toInt()
        } else height
        val params = panel.layoutParams ?: return
        if (params.height != targetHeight) {
            params.height = targetHeight
            panel.layoutParams = params
        }
    }

    private fun updateInitializedPanelHeights(height: Int) {
        if (height <= 0) return
        if (handwritingViewDelegate.isInitialized()) syncPanelHeight(handwritingView)
        if (emojiPanelViewDelegate.isInitialized()) syncPanelHeight(emojiPanelView)
        if (clipboardPanelViewDelegate.isInitialized()) syncPanelHeight(clipboardPanelView)
        if (voicePanelViewDelegate.isInitialized()) syncPanelHeight(voicePanelView)
        if (paliPanelViewDelegate.isInitialized()) syncPanelHeight(paliPanelView)
    }

    /**
     * A panel delegate survives InputMethodService input-view recreation. Move its
     * existing view out of the previous container before attaching it to the new one.
     */
    private fun attachPanelView(panel: View, index: Int = -1) {
        if (!::panelContainer.isInitialized) return
        if (panel.parent === panelContainer) return
        (panel.parent as? ViewGroup)?.removeView(panel)
        val params = panel.layoutParams as? LinearLayout.LayoutParams
            ?: panelLayoutParamsForCurrentHeight()
        if (index >= 0) {
            panelContainer.addView(panel, index.coerceAtMost(panelContainer.childCount), params)
        } else {
            panelContainer.addView(panel, params)
        }
    }

    private fun reattachInitializedPanels() {
        if (emojiPanelViewDelegate.isInitialized()) attachPanelView(emojiPanelView, 0)
        if (handwritingViewDelegate.isInitialized()) attachPanelView(handwritingView)
        if (clipboardPanelViewDelegate.isInitialized()) attachPanelView(clipboardPanelView)
        if (voicePanelViewDelegate.isInitialized()) attachPanelView(voicePanelView)
        if (paliPanelViewDelegate.isInitialized()) attachPanelView(paliPanelView)

        keyboardView.visibility = if (currentPanel == ActivePanel.KEYBOARD) View.VISIBLE else View.GONE
        if (handwritingViewDelegate.isInitialized()) {
            handwritingView.visibility = if (currentPanel == ActivePanel.HANDWRITING) View.VISIBLE else View.GONE
        }
        if (emojiPanelViewDelegate.isInitialized()) {
            emojiPanelView.visibility = if (currentPanel == ActivePanel.EMOJI) View.VISIBLE else View.GONE
        }
        if (clipboardPanelViewDelegate.isInitialized()) {
            clipboardPanelView.visibility = if (currentPanel == ActivePanel.CLIPBOARD) View.VISIBLE else View.GONE
        }
        if (voicePanelViewDelegate.isInitialized()) {
            voicePanelView.visibility = if (currentPanel == ActivePanel.VOICE) View.VISIBLE else View.GONE
        }
        if (paliPanelViewDelegate.isInitialized()) {
            paliPanelView.visibility = if (currentPanel == ActivePanel.PALI) View.VISIBLE else View.GONE
        }
    }

    private fun ensureHandwritingPanel(): IosHandwritingView =
        handwritingView.also {
            attachPanelView(it)
            syncPanelHeight(it)
        }

    private fun ensureEmojiPanel(): IosEmojiPanelView =
        emojiPanelView.also {
            attachPanelView(it, 0)
            syncPanelHeight(it)
        }

    private fun ensureClipboardPanel(): ClipboardPanelView =
        clipboardPanelView.also {
            attachPanelView(it)
            syncPanelHeight(it)
        }

    private fun ensureVoicePanel(): IosVoicePanelView =
        voicePanelView.also {
            attachPanelView(it)
            syncPanelHeight(it)
        }

    private fun ensurePaliPanel(): PaliPanelView =
        paliPanelView.also {
            attachPanelView(it)
            syncPanelHeight(it)
        }

    /** Build lightweight secondary panels after the first frame; handwriting remains user-triggered. */
    private fun schedulePanelPrewarm() {
        panelPrewarmJob?.cancel()
        panelPrewarmJob = suggestionScope.launch {
            delay(500L)
            if (!isActive || !::panelContainer.isInitialized) return@launch
            ensureEmojiPanel()
            delay(100L)
            if (!isActive) return@launch
            ensureClipboardPanel()
            delay(100L)
            if (!isActive) return@launch
            ensurePaliPanel()
            // Handwriting is intentionally excluded from pre-warming: attaching its view
            // checks/initializes the ML Kit model. Load it only when the user opens the panel.
            delay(100L)
            if (!isActive) return@launch
            ensureVoicePanel()
        }
    }

    // Measure actual IME window frame time on-device; this is telemetry, not a FPS guarantee.
    private var frameMetricsWindow: Window? = null
    private var frameMetricsThread: HandlerThread? = null
    private var frameMetricsHandler: Handler? = null
    private val frameMetricsLock = Any()
    private var measuredFrames = 0L
    private var slowFramesOverBudget = 0L
    private var droppedFrameReports = 0L
    private var worstFrameNanos = 0L
    @Volatile private var frameBudgetNanos = 16_666_667L
    private val frameDurationBuckets = LongArray(8)
    private val frameMetricsListener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
        val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        if (duration > 0L) {
            synchronized(frameMetricsLock) {
                measuredFrames++
                if (duration > frameBudgetNanos) slowFramesOverBudget++
                if (duration > worstFrameNanos) worstFrameNanos = duration
                droppedFrameReports += dropped.toLong()
                val bucket = when {
                    duration <= 4_166_667L -> 0
                    duration <= 8_333_333L -> 1
                    duration <= 11_111_111L -> 2
                    duration <= 16_666_667L -> 3
                    duration <= 33_333_333L -> 4
                    duration <= 50_000_000L -> 5
                    duration <= 100_000_000L -> 6
                    else -> 7
                }
                frameDurationBuckets[bucket]++
            }
        }
    }

    private fun startFrameMetricsCollection() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val targetWindow = window?.window ?: return
        if (frameMetricsWindow !== targetWindow) {
            stopFrameMetricsCollection()
            val refreshHz = targetWindow.decorView.display?.refreshRate?.takeIf { it > 0f } ?: 60f
        frameBudgetNanos = (1_000_000_000.0 / refreshHz).toLong()
        val handler = frameMetricsHandler ?: run {
                val thread = HandlerThread("VELORA-FrameMetrics").apply { start() }
                frameMetricsThread = thread
                Handler(thread.looper).also { frameMetricsHandler = it }
            }
            runCatching {
                targetWindow.addOnFrameMetricsAvailableListener(frameMetricsListener, handler)
                frameMetricsWindow = targetWindow
            }
        }
        synchronized(frameMetricsLock) {
            measuredFrames = 0L
            slowFramesOverBudget = 0L
            droppedFrameReports = 0L
            worstFrameNanos = 0L
            frameDurationBuckets.fill(0L)
        }
    }

    private fun stopFrameMetricsCollection() {
        val targetWindow = frameMetricsWindow ?: return
        runCatching { targetWindow.removeOnFrameMetricsAvailableListener(frameMetricsListener) }
        frameMetricsWindow = null
        val snapshot = synchronized(frameMetricsLock) {
            Triple(listOf(measuredFrames, slowFramesOverBudget, droppedFrameReports, worstFrameNanos), frameDurationBuckets.copyOf(), Unit)
        }
        val values = snapshot.first
        val buckets = snapshot.second
        if (values[0] > 0L) {
            fun percentileBound(percent: Double): String {
                val target = kotlin.math.ceil(values[0] * percent).toLong()
                var cumulative = 0L
                val bounds = arrayOf("4.17", "8.33", "11.11", "16.67", "33.33", "50", "100", ">100")
                for (index in buckets.indices) {
                    cumulative += buckets[index]
                    if (cumulative >= target) return bounds[index]
                }
                return ">100"
            }
            val worstMs = String.format(Locale.US, "%.2f", values[3] / 1_000_000.0)
            val refreshHz = targetWindow.decorView.display?.refreshRate ?: 0f
            val refreshText = String.format(Locale.US, "%.1f", refreshHz)
            val budgetMs = String.format(Locale.US, "%.2f", frameBudgetNanos / 1_000_000.0)
            val summary = "IME frame timing: refreshHz=$refreshText frames=${values[0]} " +
                "over${budgetMs}ms=${values[1]} droppedReports=${values[2]} worstMs=$worstMs " +
                "p50ms<=${percentileBound(0.50)} p95ms<=${percentileBound(0.95)}"
            frameMetricsHandler?.post { ErrorDiagnosticLogger.logPerformance(summary) }
        }
    }

    private fun releaseFrameMetricsCollection() {
        stopFrameMetricsCollection()
        frameMetricsThread?.quitSafely()
        frameMetricsThread = null
        frameMetricsHandler = null
    }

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
        suggestionScope.launch(Dispatchers.IO) {
            runCatching { suggestionEngine.warmUp() }
                .onFailure { ErrorDiagnosticLogger.logSilent("Dictionary warm-up failed", it) }
        }
        handwritingManager = HandwritingRecognizerManager()
        clipboardManager = ClipboardHistoryManager(this)
        clipboardManager.onNewClipAvailable = {
            if (::keyboardView.isInitialized) {
                keyboardView.post {
                    refreshTopBarChips()
                    if (currentPanel == ActivePanel.CLIPBOARD && clipboardPanelViewDelegate.isInitialized()) {
                        clipboardPanelView.setClips(clipboardManager.getItems())
                    }
                }
            }
        }
        naraSarEngine = NaraSarEngine(this)
        NaraSarRuntime.attach(naraSarEngine)
        val filter = IntentFilter().apply {
            addAction(VoiceDownloadService.ACTION_PROGRESS)
            addAction(ACTION_VOICE_MIC_PERMISSION_RESULT)
        }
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
        if (handwritingViewDelegate.isInitialized()) handwritingView.post { handwritingView.refreshUiLanguage() }
        if (clipboardPanelViewDelegate.isInitialized()) clipboardPanelView.post { clipboardPanelView.refreshUiLanguage() }
        if (voicePanelViewDelegate.isInitialized()) voicePanelView.post { voicePanelView.refreshUiLanguage() }
        if (emojiPanelViewDelegate.isInitialized()) emojiPanelView.post { emojiPanelView.refreshUiLanguage() }
        if (paliPanelViewDelegate.isInitialized()) paliPanelView.post { paliPanelView.refreshUiLanguage() }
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
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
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
                    currentInputConnection?.finishComposingText()
                    MyanmarComposer.reset()
                    val direction = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                    repeat(kotlin.math.abs(steps).coerceAtMost(40)) {
                        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, direction))
                        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, direction))
                    }
                }
            }
            onThemeChanged = { newTheme ->
                runDiagnostic("THEME_CHANGED") {
                    if (handwritingViewDelegate.isInitialized()) handwritingView.applyTheme(newTheme)
                    if (emojiPanelViewDelegate.isInitialized()) emojiPanelView.applyTheme(newTheme)
                    if (clipboardPanelViewDelegate.isInitialized()) clipboardPanelView.applyTheme(newTheme)
                    if (voicePanelViewDelegate.isInitialized()) voicePanelView.applyTheme(newTheme)
                    if (paliPanelViewDelegate.isInitialized()) paliPanelView.applyTheme(newTheme)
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
                        switchPanel(ActivePanel.HANDWRITING)
                    }
                    -104 -> switchPanel(ActivePanel.CLIPBOARD)
                    -108 -> switchPanel(if (currentPanel == ActivePanel.PALI) ActivePanel.KEYBOARD else ActivePanel.PALI)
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
                } else if (commitCustomCandidateIfMatched(selectedWord)) {
                    // Custom words and shortcuts are committed as explicit replacements.
                } else if (isMyanmarActive && !isSymbolsActive) {
                    val before = currentInputConnection?.getTextBeforeCursor(48, 0)?.toString().orEmpty()
                    val prefix = suggestionEngine.extractCurrentWord(before)
                    if (suggestionEngine.isSpellingCorrection(prefix, selectedWord, true)) {
                        commitReplacementCandidate(prefix, selectedWord)
                    } else {
                        MyanmarPredictionEngine.commitSelectedSuggestion(
                            this@VeloraImeService, currentInputConnection, selectedWord, true
                        )
                    }
                    updateSuggestions()
                } else if (!isSymbolsActive && currentLayoutId == "en_us_ios") {
                    val before = currentInputConnection?.getTextBeforeCursor(48, 0)?.toString().orEmpty()
                    val prefix = suggestionEngine.extractCurrentWord(before)
                    when {
                        suggestionEngine.isEnglishPaliTranslation(prefix, selectedWord) ->
                            commitReplacementCandidate(prefix, selectedWord)
                        suggestionEngine.isSpellingCorrection(prefix, selectedWord, false) ->
                            commitReplacementCandidate(prefix, selectedWord)
                        else -> MyanmarPredictionEngine.commitSelectedSuggestion(
                            this@VeloraImeService, currentInputConnection, selectedWord, false
                        )
                    }
                    updateSuggestions()
                    updateEnglishAutoCaps()
                } else {
                    commitCandidateWord(selectedWord)
                }
            }
            onShiftTapped = {
                val now = System.currentTimeMillis()
                shiftState = when {
                    shiftState == ShiftState.CAPS_LOCKED -> ShiftState.OFF
                    shiftState == ShiftState.SHIFTED &&
                        lastShiftTapTime != 0L &&
                        now - lastShiftTapTime <= capsLockWindowMs -> ShiftState.CAPS_LOCKED
                    shiftState == ShiftState.OFF -> ShiftState.SHIFTED
                    else -> ShiftState.OFF
                }
                lastShiftTapTime = now
                keyboardView.shiftState = shiftState
            }
            onKeyTriggered = { key, shifted ->
                lastShiftTapTime = 0L
                isHandlingKeyboardKey = true
                suggestionsScheduledDuringKeyHandling = false
                autoCapsUpdatedDuringKeyHandling = false
                try {
                    android.os.Trace.beginSection("VELORA.key.handle")
                    runDiagnostic("KEY_INPUT") {
                        handleKey(key, shifted)
                        if (!key.isSpecial && key.code != 32 && shiftState == ShiftState.SHIFTED) {
                            shiftState = ShiftState.OFF
                        }
                        // Already on the IME main thread: avoid queueing another UI task per key.
                        keyboardView.shiftState = shiftState
                        val code = key.code
                        val isLayoutSwitch = code == -2 || code == -101
                        val isPanelAction = code == -100 || code == -102 || code == -103 ||
                            code == -104 || code == -105 || code == -108 || isLayoutSwitch
                        if (!isLayoutSwitch && !isMyanmarActive && !isSymbolsActive && !autoCapsUpdatedDuringKeyHandling) {
                            updateEnglishAutoCaps()
                        }
                        if (!isLayoutSwitch && !suggestionsScheduledDuringKeyHandling) {
                            updateSuggestions(forceSuggestions = !isPanelAction)
                        }
                    }
                } finally {
                    android.os.Trace.endSection()
                    isHandlingKeyboardKey = false
                    suggestionsScheduledDuringKeyHandling = false
                    autoCapsUpdatedDuringKeyHandling = false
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

        keyboardView.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            if (view.height > 0 && !isEmojiSearchMode && view.height != lastKeyboardHeight) {
                lastKeyboardHeight = view.height
                updateInitializedPanelHeights(view.height)
            }
        }












        panelContainer = container
        panelLayoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        container.addView(keyboardView, panelLayoutParams)
        // Lazy delegates outlive this view; reparent every initialized panel into
        // the newly-created container before any toolbar action can target it.
        reattachInitializedPanels()
        schedulePanelPrewarm()
        return container
    }

    private fun handleVoiceMicToggle() {
        if (isVoiceRecording) {
            isVoiceRecording = false
            voicePanelView.stopListening()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestVoiceMicPermission()
            return
        }
        if (!naraSarEngine.hasStoragePermission()) {
            voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_storage_permission"))
            return
        }
        if (VoiceDownloadService.isDownloading) {
            isVoiceModelLoaded = false
            voicePanelView.showDownloadGate(true, VoiceDownloadService.latestStatus, null)
            return
        }
        if (!naraSarEngine.isVoiceModelReady()) {
            isVoiceModelLoaded = false
            voicePanelView.showDownloadGate(false, com.velora.keyboard.i18n.AppStrings.text(this, "voice_model_required"), null)
            return
        }
        voicePanelView.showVoiceReadyUi()
        if (isVoiceModelLoaded && naraSarEngine.isModelReady(this)) {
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
        isVoiceModelLoaded = false
        prepareInstalledVoiceModel()
    }

    private fun checkVoiceModelWhenPanelOpens() {
        if (VoiceDownloadService.isDownloading) {
            isVoiceModelLoaded = false
            voicePanelView.showDownloadGate(true, VoiceDownloadService.latestStatus, null)
            return
        }
        if (!naraSarEngine.hasStoragePermission()) {
            voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_storage_permission"))
            return
        }
        if (!naraSarEngine.isVoiceModelReady()) {
            isVoiceModelLoaded = false
            voicePanelView.showDownloadGate(false, com.velora.keyboard.i18n.AppStrings.text(this, "voice_model_required"), null)
            return
        }
        voicePanelView.showVoiceReadyUi()
        if (isVoiceModelLoaded && naraSarEngine.isModelReady(this)) {
            voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_ready_speak"))
        } else {
            prepareInstalledVoiceModel()
        }
    }

    private fun localizeVoiceStatus(status: String): String {
        val key = when (status) {
            "VOICE_MODEL_PREPARED" -> "voice_model_prepared"
            "VOICE_MODEL_STORAGE_REQUIRED" -> "voice_model_storage_required"
            "VOICE_MODEL_MISSING_DOWNLOAD" -> "voice_model_missing_download"
            "VOICE_MODEL_OPENING" -> "voice_model_opening"
            "VOICE_MODEL_OPEN_FAILED" -> "voice_model_open_failed"
            "VOICE_AUDIO_TOO_SHORT" -> "voice_audio_too_short"
            "VOICE_TRANSCRIPTION_FAILED" -> "voice_transcription_failed"
            "VOICE_AUDIO_UNSUPPORTED" -> "voice_audio_unsupported"
            "VOICE_MIC_START_FAILED" -> "mic_start_error"
            "VOICE_MODEL_NOT_READY" -> "voice_model_open_failed"
            else -> "voice_model_open_failed"
        }
        return com.velora.keyboard.i18n.AppStrings.text(this, key)
    }

    private fun prepareInstalledVoiceModel(autoStartAfterReady: Boolean = false) {
        if (isVoiceModelLoaded && naraSarEngine.isModelReady(this)) {
            if (autoStartAfterReady) startVoiceCaptureAfterModelReady()
            return
        }
        if (isVoiceModelLoading) return
        isVoiceModelLoading = true
        voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_model_checking"))
        naraSarEngine.ensureModelReady(
            onProgress = { message ->
                if (voicePanelViewDelegate.isInitialized()) voicePanelView.post {
                    voicePanelView.setStatusMessage(localizeVoiceStatus(message))
                }
            },
            onReady = {
                isVoiceModelLoading = false
                isVoiceModelLoaded = true
                if (voicePanelViewDelegate.isInitialized()) voicePanelView.post {
                    if (autoStartAfterReady) startVoiceCaptureAfterModelReady()
                    else voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_ready_speak"))
                }
            },
            onError = { error ->
                isVoiceModelLoading = false
                isVoiceModelLoaded = false
                if (voicePanelViewDelegate.isInitialized()) voicePanelView.post {
                    voicePanelView.setStatusMessage(localizeVoiceStatus(error))
                }
            }
        )
    }

    private fun requestVoiceMicPermission() {
        voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_mic_permission"))
        val permissionIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_REQUEST_VOICE_MIC_PERMISSION
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            startActivity(permissionIntent)
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Unable to launch microphone permission request", error)
        }
    }

    private fun startVoiceCaptureAfterModelReady() {
        if (!voicePanelViewDelegate.isInitialized() || currentPanel != ActivePanel.VOICE) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestVoiceMicPermission()
            return
        }
        if (!naraSarEngine.isModelReady(this)) {
            voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_model_open_failed"))
            return
        }
        try {
            isVoiceRecording = voicePanelView.startListening()
            if (!isVoiceRecording) {
                voicePanelView.setStatusMessage(com.velora.keyboard.i18n.AppStrings.text(this, "voice_wait"))
            }
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice auto-start AudioRecord error", error)
            isVoiceRecording = false
            voicePanelView.setListeningState(false, com.velora.keyboard.i18n.AppStrings.text(this, "mic_start_error"))
        }
    }

    private fun switchPanel(target: ActivePanel) {
        try {
        val preserveEmojiSearchHeight = emojiSearchTransition || isEmojiSearchMode
        if (target != ActivePanel.EMOJI && isEmojiSearchMode) {
            emojiPanelView.exitSearchMode(notify = false)
        }
        // Construct only the requested panel; idle pre-warming handles the rest.
        val targetPanelView: View? = when (target) {
            ActivePanel.HANDWRITING -> ensureHandwritingPanel()
            ActivePanel.EMOJI -> ensureEmojiPanel()
            ActivePanel.CLIPBOARD -> ensureClipboardPanel()
            ActivePanel.VOICE -> ensureVoicePanel()
            ActivePanel.PALI -> ensurePaliPanel()
            ActivePanel.KEYBOARD -> null
        }

        val leavingHandwriting = currentPanel == ActivePanel.HANDWRITING &&
            target != ActivePanel.HANDWRITING
        if (target == ActivePanel.HANDWRITING || target == ActivePanel.VOICE) {
            handwritingIdleUnloadJob?.cancel()
            handwritingIdleUnloadJob = null
            voiceIdleUnloadJob?.cancel()
            voiceIdleUnloadJob = null
            if (::naraSarEngine.isInitialized) naraSarEngine.cancelIdleUnload()
        }
        if (leavingHandwriting && handwritingViewDelegate.isInitialized()) {
            // The service owns the only candidate commit when leaving handwriting.
            finalizeHandwritingForKeyAction()
        }
        MyanmarComposer.commitActiveSyllable(currentInputConnection)
        if (leavingHandwriting && handwritingViewDelegate.isInitialized()) {
            lastHandwritingCommit = ""
            scheduleHandwritingIdleUnload(adaptiveModelIdleTimeoutMs)
        } else if (currentPanel != ActivePanel.VOICE || target == ActivePanel.VOICE) {
            currentInputConnection?.finishComposingText()
        }
        if (currentPanel == ActivePanel.EMOJI && target != ActivePanel.EMOJI &&
            emojiPanelViewDelegate.isInitialized()
        ) {
            emojiPanelView.releaseTransientViewCaches()
        }
        ErrorDiagnostic.recordEvent(this, "PANEL_LAYOUT target=$target")
        runDiagnostic("PANEL_LAYOUT target=$target") {
            if (currentPanel == ActivePanel.VOICE && target != ActivePanel.VOICE) {
                voicePanelView.stopListening()
                isVoiceRecording = false
                if (!isVoiceRecording) {
                    scheduleVoiceIdleUnload()
                    scheduleHandwritingIdleUnload(adaptiveModelIdleTimeoutMs)
                }
            }

            val measuredKeyboardHeight = keyboardView.height.takeIf { it > 0 }
                ?: keyboardView.measuredHeight.takeIf { it > 0 }
                ?: lastKeyboardHeight
            if (!preserveEmojiSearchHeight && measuredKeyboardHeight > 0 && measuredKeyboardHeight != lastKeyboardHeight) {
                lastKeyboardHeight = measuredKeyboardHeight
                updateInitializedPanelHeights(measuredKeyboardHeight)
            }

            currentPanel = target
            if (target == ActivePanel.KEYBOARD) {
                keyboardView.layoutParams = (keyboardView.layoutParams as LinearLayout.LayoutParams).apply {
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                }
                if (emojiPanelViewDelegate.isInitialized()) {
                    emojiPanelView.layoutParams = (emojiPanelView.layoutParams as LinearLayout.LayoutParams).apply {
                        height = lastKeyboardHeight.takeIf { it > 0 } ?: LinearLayout.LayoutParams.WRAP_CONTENT
                    }
                }
            }
            keyboardView.visibility = if (target == ActivePanel.KEYBOARD) View.VISIBLE else View.GONE
            if (handwritingViewDelegate.isInitialized()) {
                handwritingView.visibility = if (target == ActivePanel.HANDWRITING) View.VISIBLE else View.GONE
            }
            if (emojiPanelViewDelegate.isInitialized()) {
                emojiPanelView.visibility = if (target == ActivePanel.EMOJI) View.VISIBLE else View.GONE
            }
            if (clipboardPanelViewDelegate.isInitialized()) {
                clipboardPanelView.visibility = if (target == ActivePanel.CLIPBOARD) View.VISIBLE else View.GONE
            }
            if (voicePanelViewDelegate.isInitialized()) {
                voicePanelView.visibility = if (target == ActivePanel.VOICE) View.VISIBLE else View.GONE
            }
            if (paliPanelViewDelegate.isInitialized()) {
                paliPanelView.visibility = if (target == ActivePanel.PALI) View.VISIBLE else View.GONE
            }
            targetPanelView?.visibility = View.VISIBLE
            targetPanelView?.let(::syncPanelHeight)

            when (target) {
                ActivePanel.KEYBOARD -> {
                    applyActiveLayout("PANEL_KEYBOARD_LAYOUT")
                    updateSuggestions()
                    refreshTopBarChips(forceSuggestions = true)
                }
                ActivePanel.HANDWRITING -> {
                    handwritingIdleUnloadJob?.cancel()
                    handwritingIdleUnloadJob = null
                    handwritingView.isMyanmarMode = isMyanmarActive
                    handwritingView.clearCanvas()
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
                ActivePanel.PALI -> Unit
            }
            // Panel themes are applied on creation and from keyboardView.onThemeChanged.
        }
        } catch (t: Throwable) {
            ErrorDiagnosticLogger.logUi("Panel switch failed: $target", t)
            // Keep the IME window alive even if a panel cannot be inflated or attached.
            val shouldStopVoice = currentPanel == ActivePanel.VOICE
            runCatching {
                if (shouldStopVoice && voicePanelViewDelegate.isInitialized()) {
                    voicePanelView.stopListening()
                    isVoiceRecording = false
                }
                currentPanel = ActivePanel.KEYBOARD
                if (::keyboardView.isInitialized) {
                    (keyboardView.layoutParams as? LinearLayout.LayoutParams)?.let { params ->
                        params.height = LinearLayout.LayoutParams.WRAP_CONTENT
                        keyboardView.layoutParams = params
                    }
                    keyboardView.visibility = View.VISIBLE
                }
                if (handwritingViewDelegate.isInitialized()) handwritingView.visibility = View.GONE
                if (emojiPanelViewDelegate.isInitialized()) emojiPanelView.visibility = View.GONE
                if (clipboardPanelViewDelegate.isInitialized()) clipboardPanelView.visibility = View.GONE
                if (voicePanelViewDelegate.isInitialized()) voicePanelView.visibility = View.GONE
                if (paliPanelViewDelegate.isInitialized()) paliPanelView.visibility = View.GONE
                if (::keyboardView.isInitialized) {
                    applyActiveLayout("PANEL_SWITCH_FALLBACK")
                    updateSuggestions()
                }
            }.onFailure { fallbackError ->
                ErrorDiagnosticLogger.logUi("Keyboard fallback failed after panel switch: $target", fallbackError)
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // Refresh clipboard once per IME session; the actual read is dispatched to IO.
        clipboardManager.captureCurrentClip()
        startFrameMetricsCollection()
        MyanmarComposer.resetState()
        hasActiveComposingPreview = false
        lastSpaceTapTime = 0L
        lastShiftTapTime = 0L
        shiftState = ShiftState.OFF
        lastShiftTapTime = 0L
        if (::keyboardView.isInitialized) {
            keyboardView.shiftState = shiftState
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
            // switchPanel(KEYBOARD) below applies the selected layout once.
        }
        if (::keyboardView.isInitialized) {
            val action = (editor?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
            keyboardView.setImeActionType(action, isMyanmarActive)
            keyboardView.heightScale = KeyboardPrefs.getHeightScale(this) / 100f
            keyboardView.showKeyHints = KeyboardPrefs.isShowHintsEnabled(this)
            switchPanel(ActivePanel.KEYBOARD)
            refreshTopBarChips()
        }
        if (!isMyanmarActive && !isSymbolsActive) updateEnglishAutoCaps()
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
        if (!::keyboardView.isInitialized) return

        keyboardView.requestLayout()
        keyboardView.post {
            val width = resources.displayMetrics.widthPixels
            if (width > 0) {
                keyboardView.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                val refreshedHeight = keyboardView.measuredHeight
                if (refreshedHeight > 0) {
                    lastKeyboardHeight = refreshedHeight
                    val panelViews = listOfNotNull(
                        if (handwritingViewDelegate.isInitialized()) handwritingView else null,
                        if (emojiPanelViewDelegate.isInitialized()) emojiPanelView else null,
                        if (clipboardPanelViewDelegate.isInitialized()) clipboardPanelView else null,
                        if (voicePanelViewDelegate.isInitialized()) voicePanelView else null
                    )
                    panelViews.forEach { panel ->
                        panel.layoutParams = panel.layoutParams?.apply {
                            height = refreshedHeight
                        } ?: LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            refreshedHeight
                        )
                        panel.requestLayout()
                    }
                }
            }
            applyCurrentTheme()
        }
    }

    private fun applyCurrentTheme() {
        if (!::keyboardView.isInitialized) return
        val isSystemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val resolved = KeyboardTheme.resolve(KeyboardPrefs.getThemeMode(this), isSystemDark)

        keyboardView.applyTheme(resolved)
        listOfNotNull<ThemeablePanel>(
            if (emojiPanelViewDelegate.isInitialized()) emojiPanelView else null,
            if (handwritingViewDelegate.isInitialized()) handwritingView else null,
            if (clipboardPanelViewDelegate.isInitialized()) clipboardPanelView else null,
            if (voicePanelViewDelegate.isInitialized()) voicePanelView else null
        ).forEach { it.applyTheme(resolved) }
        if (paliPanelViewDelegate.isInitialized()) paliPanelView.applyTheme(resolved)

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
        stopFrameMetricsCollection()
        val wasVoicePanel = currentPanel == ActivePanel.VOICE
        MyanmarComposer.commitActiveSyllable(currentInputConnection)
        if (voicePanelViewDelegate.isInitialized()) voicePanelView.stopListening()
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
                // An unmatched selection change is an editor/cursor move. Finish
                // the old composing span before the next key is inserted at the
                // new selection, so stale composing text cannot replace nearby text.
                currentInputConnection?.finishComposingText()
                MyanmarComposer.reset()
            }
        }
    }

    private fun handleCommitCharacter(text: String) {
        val ic = currentInputConnection ?: return
        isCommittingMyanmarText = isMyanmarActive && !isSymbolsActive
        try {
            if (isCommittingMyanmarText) {
                MyanmarComposer.commitMyanmarText(ic, text)
            } else {
                ic.commitText(text, 1)
            }
        } finally {
            isCommittingMyanmarText = false
        }
        val extracted = ic.getExtractedText(extractedTextRequest, 0)
        if (extracted != null && extracted.selectionStart >= 0) {
            expectedComposerSelection = extracted.selectionStart to extracted.selectionEnd
        }
        onKeyTypedUpdateBar()
        // Non-keyboard input (for example handwriting candidates) has no outer key callback.
        if (!isHandlingKeyboardKey && currentLayoutId == "en_us_ios") {
            keyboardView.post { updateEnglishAutoCaps() }
        }
    }


    private fun updateEnglishAutoCaps() {
        if (isMyanmarActive || isSymbolsActive) return
        if (isHandlingKeyboardKey) autoCapsUpdatedDuringKeyHandling = true
        if (!::keyboardView.isInitialized) return
        if (currentLayoutId != "en_us_ios" || isPasswordInput || isCapsLock) return
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(8, 0)?.toString().orEmpty()
        val trimmed = before.trimEnd()
        val last = trimmed.lastOrNull()
        val shouldCap = before.isEmpty() || before.endsWith("\n") ||
            (last == '.' || last == '!' || last == '?')
        val nextState = if (shouldCap) ShiftState.SHIFTED else ShiftState.OFF
        if (shiftState != nextState) {
            shiftState = nextState
            keyboardView.shiftState = shiftState
        }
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
        if (shiftState != ShiftState.CAPS_LOCKED) shiftState = ShiftState.OFF
        if (::keyboardView.isInitialized) {
            keyboardView.shiftState = shiftState
        }
        ErrorDiagnostic.recordEvent(this, source)
        runDiagnostic(source) {
            keyboardView.layoutSpec = activeLayout()
            val action = (currentInputEditorInfo?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
            keyboardView.setImeActionType(action, isMyanmarActive)
            if (source != "SYMBOL_LAYOUT_TOGGLE" && source != "SYMBOL_LAYOUT_RETURN") {
                updateEnglishAutoCaps()
            }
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
        // Both Myanmar and English use the same five-key symbols row.
        // Base labels are Page 1; each key's shift label is its Page 2 symbol.
        val row3 = sourceRows[2]
        val row4 = sourceRows[3].map { key ->
            when (key.code) {
                -2 -> key.copy(label = if (isMyanmarContext) "ကခဂ" else "ABC")
                32 -> key.copy(label = if (isMyanmarContext) "မြန်မာ" else "English")
                else -> key
            }
        }
        return symbolsLayout.copy(rows = listOf(row1, row2, row3, row4))
    }

    private fun handleKey(key: KeySpec, shifted: Boolean) {
        if (currentPanel == ActivePanel.EMOJI && isEmojiSearchMode) {
            handleEmojiSearchKey(key, shifted)
            return
        }
        // IosKeyboardView sends feedback on ACTION_DOWN; do not trigger it again on key commit.
        if (key.code != 32) lastSpaceTapTime = 0L
        val connection = currentInputConnection
        when (key.code) {
            -105 -> switchPanel(ActivePanel.VOICE)
            -108 -> switchPanel(ActivePanel.PALI)
            -102 -> {
                lastHandwritingCommit = ""
                switchPanel(ActivePanel.HANDWRITING)
            }
            -103 -> switchPanel(ActivePanel.EMOJI)
            -104 -> switchPanel(ActivePanel.CLIPBOARD)
            -4 -> {
                shiftState = if (shiftState == ShiftState.OFF) ShiftState.SHIFTED else ShiftState.OFF
                keyboardView.shiftState = shiftState
                lastShiftTapTime = 0L
            }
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
                if (handwritingViewDelegate.isInitialized()) {
                    handwritingView.isMyanmarMode = isMyanmarActive
                }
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

    private fun handleEmojiSearchKey(key: KeySpec, shifted: Boolean) {
        suggestionsScheduledDuringKeyHandling = true
        autoCapsUpdatedDuringKeyHandling = true
        when (key.code) {
            -5 -> emojiPanelView.deleteSearchCharacter()
            -106 -> emojiPanelView.exitSearchMode()
            10 -> {
                emojiPanelView.exitSearchMode()
                currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
                updateSuggestions()
            }
            32 -> emojiPanelView.appendSearchText(" ")
            -4 -> {
                shiftState = if (shiftState == ShiftState.OFF) ShiftState.SHIFTED else ShiftState.OFF
                keyboardView.shiftState = shiftState
            }
            -101 -> {
                val nextLayout = if (lastLanguageLayoutId == "my_mm_ios") "en_us_ios" else "my_mm_ios"
                lastLanguageLayoutId = nextLayout
                isSymbolsActive = false
                isMyanmarActive = nextLayout == "my_mm_ios"
                applyActiveLayout("EMOJI_SEARCH_LANGUAGE_SWITCH")
            }
            -2 -> {
                isSymbolsActive = !isSymbolsActive
                if (isSymbolsActive) {
                    lastLanguageLayoutId = if (isMyanmarActive) "my_mm_ios" else "en_us_ios"
                } else {
                    isMyanmarActive = lastLanguageLayoutId == "my_mm_ios"
                }
                applyActiveLayout("EMOJI_SEARCH_SYMBOL_SWITCH")
            }
            -100, -102, -103, -104, -105, -108 -> Unit
            else -> {
                val textToSearch = when {
                    shifted && !key.shift.isNullOrEmpty() -> key.shift
                    shifted && key.commit != null -> key.commit.uppercase()
                    else -> key.commit
                }
                if (!textToSearch.isNullOrEmpty()) emojiPanelView.appendSearchText(textToSearch)
            }
        }
    }

    private fun learnCurrentWordBeforeCursor() {
        val connection = currentInputConnection ?: return
        val before = connection.getTextBeforeCursor(48, 0)?.toString().orEmpty()
        val finishedWord = suggestionEngine.extractCurrentWord(before)
        if (finishedWord.isNotEmpty()) {
            val previousText = before.dropLast(finishedWord.length).trim()
            val previousWord = suggestionEngine.extractCurrentWord(previousText).ifBlank { null }
            suggestionEngine.learnWord(finishedWord, previousWord)
        }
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

    private fun finalizeHandwritingForKeyAction() {
        if (currentPanel != ActivePanel.HANDWRITING || !handwritingViewDelegate.isInitialized()) return
        // Invalidate pending recognitions before consuming the current candidate.
        handwritingView.invalidateRecognitionRequests()
        handwritingView.commitCurrentCandidateOnce()
        // The InputConnection preview has already been finalized by onTextCommitted.
        // Do not emit an empty preview, which could clear text in the host editor.
        handwritingView.clearCanvas(notifyPreview = false)
    }

    private fun handleKeyAction(code: Int, label: String?) {
        if (code != -106) {
            val ic = currentInputConnection ?: run {
                ErrorDiagnosticLogger.logTouch("InputConnection is null on key code=$code")
                return
            }
        }
        if (code == 32 || code == 10 || code == -5) {
            finalizeHandwritingForKeyAction()
        }
        FeedbackManager.performKeyFeedback(this, if (handwritingViewDelegate.isInitialized()) handwritingView else null, code)
        if (code != 32) lastSpaceTapTime = 0L
        when (code) {
            -106 -> switchPanel(ActivePanel.KEYBOARD)
            -4 -> {
                shiftState = if (shiftState == ShiftState.OFF) ShiftState.SHIFTED else ShiftState.OFF
                if (::keyboardView.isInitialized) keyboardView.shiftState = shiftState
                lastShiftTapTime = 0L
            }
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
                // Handwriting candidates are finalized by onTextCommitted; do not finish again here.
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
        if (isHandlingKeyboardKey) suggestionsScheduledDuringKeyHandling = true
        scheduleTopBarSuggestions(forceSuggestions)
    }

    private fun onKeyTypedUpdateBar() {
        clipboardManager.dismissQuickPaste()
        if (isHandlingKeyboardKey) suggestionsScheduledDuringKeyHandling = true
        scheduleTopBarSuggestions(forceSuggestions = true)
    }

    private fun refreshTopBarChips(forceSuggestions: Boolean = false) {
        scheduleTopBarSuggestions(forceSuggestions)
    }

    /**
     * InputConnection access and UI state snapshots stay on Main.
     * Dictionary filtering/sorting runs on Dispatchers.Default and stale jobs are cancelled.
     */
    private fun scheduleTopBarSuggestions(forceSuggestions: Boolean = false) {
        suggestionJob?.cancel()
        suggestionJob = suggestionScope.launch {
            try {
                // Keep prediction/candidate work off the immediate key-commit path.
                // A short debounce coalesces rapid typing into one background update.
                delay(16L)
                if (currentPanel != ActivePanel.KEYBOARD || !::keyboardView.isInitialized) return@launch
                if (isPasswordInput) {
                    keyboardView.showSuggestions(emptyList(), hasActiveTyping = false, forceSuggestions = true)
                    return@launch
                }

                // InputConnection is an IME/UI-thread API; capture editor text before switching.
                val before = currentInputConnection?.getTextBeforeCursor(24, 0)?.toString().orEmpty()
                val currentPrefix = suggestionEngine.extractCurrentWord(before)
                val myanmarSnapshot = isMyanmarActive
                val symbolsSnapshot = isSymbolsActive

                // OTP/quick-clip reads are synchronized in-memory lookups. Keep them and
                // dictionary prediction together on Default so they do not add work to key commits.
                val (validOtp, validClip, dynamicSuggestions) = withContext(Dispatchers.Default) {
                    android.os.Trace.beginSection("VELORA.suggest.background")
                    try {
                        Triple(
                            OtpRepository.getValidOtp(),
                            clipboardManager.getValidQuickPaste(),
                            if (symbolsSnapshot) emptyList()
                            else suggestionEngine.getSuggestionsForText(before, myanmarSnapshot, 3)
                        )
                    } finally {
                        android.os.Trace.endSection()
                    }
                }
                if (!isActive || currentPanel != ActivePanel.KEYBOARD || !::keyboardView.isInitialized) {
                    return@launch
                }

                val barItems = ArrayList<String>(3)
                when {
                    validOtp != null -> barItems.add("🔑 $validOtp")
                    validClip != null -> {
                        val preview = if (validClip.length > 14) validClip.take(14) + "…" else validClip
                        barItems.add("📋 $preview")
                    }
                }
                val remainingSlots = (3 - barItems.size).coerceAtLeast(0)
                barItems.addAll(dynamicSuggestions.take(remainingSlots))

                val hasActiveTyping = forceSuggestions || currentPrefix.isNotEmpty() ||
                    validOtp != null || validClip != null
                ErrorDiagnostic.recordEvent(
                    this@VeloraImeService,
                    "TOP_BAR items=${barItems.size} otpAvailable=${validOtp != null} clipboardAvailable=${validClip != null} typing=$hasActiveTyping"
                )
                keyboardView.showSuggestions(
                    barItems.take(3),
                    hasActiveTyping = hasActiveTyping,
                    forceSuggestions = hasActiveTyping
                )
            } catch (cancelled: CancellationException) {
                // Rapid typing intentionally cancels stale suggestion jobs; this is not an error.
                throw cancelled
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logCandidate("TopBar suggestion update failed", error)
            }
        }
    }

    private fun commitCustomCandidateIfMatched(candidate: String): Boolean {
        if (isSymbolsActive) return false
        val before = currentInputConnection?.getTextBeforeCursor(48, 0)?.toString().orEmpty()
        val prefix = suggestionEngine.extractCurrentWord(before)
        if (prefix.isBlank() || !suggestionEngine.isCustomCandidate(prefix, candidate, isMyanmarActive)) {
            return false
        }
        commitReplacementCandidate(prefix, candidate)
        updateSuggestions()
        if (!isMyanmarActive) updateEnglishAutoCaps()
        return true
    }

    private fun commitReplacementCandidate(prefix: String, word: String) {
        val connection = currentInputConnection ?: return
        MyanmarComposer.resetState()
        connection.beginBatchEdit()
        try {
            if (prefix.isNotEmpty()) connection.deleteSurroundingText(prefix.length, 0)
            connection.commitText("$word ", 1)
            connection.finishComposingText()
        } finally {
            connection.endBatchEdit()
        }
        suggestionEngine.learnWord(word)
    }

    private fun commitCandidateWord(word: String) {
        val connection = currentInputConnection ?: run {
            ErrorDiagnosticLogger.logTouch("InputConnection is null while committing candidate")
            return
        }
        val before = connection.getTextBeforeCursor(48, 0)?.toString().orEmpty()
        val currentPrefix = suggestionEngine.extractCurrentWord(before)
        if (currentPrefix.isNotEmpty()) {
            connection.deleteSurroundingText(currentPrefix.length, 0)
        }
        suggestionEngine.learnWord(word)
        connection.commitText("$word ", 1)
        updateSuggestions()
    }

    private fun scheduleHandwritingIdleUnload(delayMs: Long = adaptiveModelIdleTimeoutMs) {
        handwritingIdleUnloadJob?.cancel()
        handwritingIdleUnloadJob = suggestionScope.launch {
            delay(delayMs)
            if (currentPanel != ActivePanel.HANDWRITING && currentPanel != ActivePanel.VOICE &&
                !isVoiceRecording && ::handwritingManager.isInitialized
            ) {
                withContext(Dispatchers.IO) {
                    runCatching { handwritingManager.unloadRecognizer() }
                        .onFailure { ErrorDiagnosticLogger.logSilent("Idle handwriting recognizer unload failed", it) }
                }
                handwritingIdleUnloadJob = null
            }
        }
    }

    private fun scheduleVoiceIdleUnload() {
        voiceIdleUnloadJob?.cancel()
        if (isVoiceRecording || currentPanel == ActivePanel.VOICE || !::naraSarEngine.isInitialized) return
        naraSarEngine.scheduleIdleUnload(adaptiveModelIdleTimeoutMs)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ErrorDiagnosticLogger.logMemory("InputMethodService.onTrimMemory(level=$level)")
        if (emojiPanelViewDelegate.isInitialized()) emojiPanelView.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE) {
            if (::suggestionEngine.isInitialized) suggestionEngine.clearCache()
            if (currentPanel != ActivePanel.HANDWRITING && ::handwritingManager.isInitialized) {
                handwritingIdleUnloadJob?.cancel()
                handwritingIdleUnloadJob = null
                suggestionScope.launch(Dispatchers.IO) {
                    runCatching { handwritingManager.unloadRecognizer() }
                        .onFailure { ErrorDiagnosticLogger.logSilent("Trim-memory handwriting unload failed", it) }
                }
            }
            if (currentPanel != ActivePanel.VOICE && ::naraSarEngine.isInitialized &&
                !naraSarEngine.isBusyForModelUpdate()
            ) {
                suggestionScope.launch(Dispatchers.IO) { naraSarEngine.unloadIfIdle() }
            }
        }
    }

    override fun onDestroy() {
        releaseFrameMetricsCollection()
        suggestionJob?.cancel()
        panelPrewarmJob?.cancel()
        handwritingIdleUnloadJob?.cancel()
        voiceIdleUnloadJob?.cancel()
        suggestionScope.cancel()
        if (::suggestionEngine.isInitialized) suggestionEngine.close()
        getSharedPreferences("velora_keyboard_prefs", MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(uiLanguageListener)
        if (OtpRepository.onOtpChanged === otpCallback) {
            OtpRepository.onOtpChanged = null
        }
        if (::handwritingManager.isInitialized) handwritingManager.close()
        if (::clipboardManager.isInitialized) clipboardManager.release()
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
        const val FRAME_BUDGET_NANOS = 8_333_333L
        const val ACTION_VOICE_MIC_PERMISSION_RESULT = "com.velora.keyboard.ACTION_VOICE_MIC_PERMISSION_RESULT"
        const val EXTRA_VOICE_MIC_GRANTED = "voice_mic_granted"
    }
}
