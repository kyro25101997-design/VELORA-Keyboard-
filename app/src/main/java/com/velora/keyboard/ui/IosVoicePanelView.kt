package com.velora.keyboard.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.Choreographer
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.theme.PanelThemeHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.sin
import kotlin.math.sqrt

class IosVoicePanelView @JvmOverloads constructor(
    context: Context,
    private val onFinalText: (String) -> Unit,
    private val onKeyAction: (Int) -> Unit,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs), ThemeablePanel {
    var onMicToggleClicked: (() -> Unit)? = null
    var onAutoStopDetected: (() -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null
    var onPauseToggleClicked: (() -> Unit)? = null
    var onCancelClicked: (() -> Unit)? = null
    var onFinishClicked: (() -> Unit)? = null
    var onDownloadModelClicked: (() -> Unit)? = null
    private lateinit var downloadGate: LinearLayout
    private lateinit var downloadStatusText: TextView
    private lateinit var downloadGateProgress: ProgressBar
    private lateinit var downloadButton: TextView
    private lateinit var downloadTitleText: TextView
    private lateinit var downloadDescriptionText: TextView
    private lateinit var cancelButton: TextView
    private lateinit var finishButton: TextView
    private var downloadInProgress = false

    private companion object {
        const val SAMPLE_RATE = 16000
        const val MAX_RECORD_SECONDS = 60
        const val MAX_SAMPLES = SAMPLE_RATE * MAX_RECORD_SECONDS
        const val VAD_INITIAL_SPEECH_TIMEOUT_MS = 8_000L
        const val VAD_SILENCE_DURATION_MS = 2_500L
        const val VAD_SPEECH_THRESHOLD_RMS = 500.0
    }

    private val density = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val voiceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repeatDeleteHandler = Handler(Looper.getMainLooper())
    private val repeatDeleteRunnable = object : Runnable {
        override fun run() {
            onKeyAction(-5)
            repeatDeleteHandler.postDelayed(this, 65L)
        }
    }
    private val inferenceLock = Any()
    private val pcmBuffer = VoicePcmBuffer(MAX_SAMPLES)
    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    @Volatile private var listening = false
    @Volatile private var finalizing = false
    @Volatile private var paused = false
    @Volatile private var speechDetectedInCapture = false
    private var recordingStartedAt = 0L
    private var accumulatedRecordingMs = 0L
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (!listening && !paused) return
            val elapsed = accumulatedRecordingMs + if (listening) SystemClock.elapsedRealtime() - recordingStartedAt else 0L
            timerText.text = formatDuration(elapsed)
            mainHandler.postDelayed(this, 250L)
        }
    }
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT

    private val statusText: TextView
    private val timerText: TextView
    private val transcriptText: TextView
    private val controlsRow: LinearLayout
    private lateinit var pauseButton: TextView
    private val creditText: TextView
    private val micContainer: FrameLayout
    private val orbView: GlassOrbView
    private val micButton: ImageView
    private val btnKeyboardIcon: ImageView
    private val btnBackspaceIcon: ImageView
    private val waveView: AudioWaveformView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        setPadding((8f * density).toInt(), 0, (8f * density).toInt(), 0)
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val navigationBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            view.setPadding(
                (8f * density).toInt(),
                0,
                (8f * density).toInt(),
                navigationBottom
            )
            insets
        }

        statusText = TextView(context).apply {
            text = ""
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 2
            includeFontPadding = false
            setPadding(0, dp(2), 0, dp(2))
            visibility = View.GONE
        }
        timerText = TextView(context).apply {
            text = "00:00 / 01:00"
            textSize = 12f
            gravity = Gravity.CENTER
            alpha = 0.78f
            setPadding(0, (2f * density).toInt(), 0, (2f * density).toInt())
        }
        transcriptText = TextView(context).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            maxLines = 3
            visibility = View.GONE
            setPadding((8f * density).toInt(), (4f * density).toInt(), (8f * density).toInt(), (4f * density).toInt())
        }
        waveView = AudioWaveformView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(22)).apply {
                topMargin = dp(2)
                bottomMargin = dp(2)
            }
        }
        micContainer = FrameLayout(context).apply {
            layoutParams = LayoutParams((76f * density).toInt(), (76f * density).toInt())
            background = null
            clipChildren = false
            clipToPadding = false
        }
        orbView = GlassOrbView(context).apply {
            layoutParams = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER)
        }
        micContainer.addView(orbView)
        micButton = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            background = null
            setImageDrawable(KeyIconRenderer.createIconDrawable(context, -105, Color.WHITE, 28f))
            layoutParams = FrameLayout.LayoutParams((60f * density).toInt(), (60f * density).toInt(), Gravity.CENTER)
            setOnClickListener {
                com.velora.keyboard.feedback.KeyFeedbackManager.performFeedback(this, 32)
                onMicToggleClicked?.invoke()
            }
        }
        micContainer.addView(micButton)
        creditText = TextView(context).apply {
            text = AppStrings.text(context, "voice_idle_prompt")
            textSize = 11.5f
            gravity = Gravity.CENTER
            maxLines = 2
            includeFontPadding = false
            setPadding(0, 0, 0, 0)
            visibility = View.VISIBLE
        }
        val bottomRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (8f * density).toInt(),
                (2f * density).toInt(),
                (8f * density).toInt(),
                (4f * density).toInt()
            )
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(42))
        }
        btnKeyboardIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = (4f * density).toInt() }
            setOnClickListener {
                com.velora.keyboard.feedback.KeyFeedbackManager.performFeedback(this, 32)
                onKeyAction(-106)
            }
        }
        btnBackspaceIcon = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(
                (10f * density).toInt(), (8f * density).toInt(),
                (10f * density).toInt(), (8f * density).toInt()
            )
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { marginStart = (4f * density).toInt() }
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.alpha = 0.5f
                        onKeyAction(-5)
                        repeatDeleteHandler.postDelayed(repeatDeleteRunnable, 350L)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.alpha = 1.0f
                        repeatDeleteHandler.removeCallbacks(repeatDeleteRunnable)
                        true
                    }
                    else -> true
                }
            }
        }
        bottomRow.addView(btnKeyboardIcon)
        bottomRow.addView(btnBackspaceIcon)
        controlsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = 0
            }
            minimumHeight = dp(32)
        }
        fun control(label: String, action: () -> Unit): TextView = TextView(context).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(currentTheme.textColor)
            includeFontPadding = false
            background = GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(0x332E3B50)
                setStroke((1f * density).toInt(), 0x335F7898)
            }
            setPadding(dp(12), dp(7), dp(12), dp(7))
            minHeight = dp(32)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = (4f * density).toInt(); marginEnd = (4f * density).toInt()
            }
            setOnClickListener { action() }
        }
        cancelButton = control(AppStrings.text(context, "voice_cancel"), { onCancelClicked?.invoke() })
        controlsRow.addView(cancelButton)
        pauseButton = control(AppStrings.text(context, "voice_pause"), { onPauseToggleClicked?.invoke() })
        controlsRow.addView(pauseButton)
        finishButton = control(AppStrings.text(context, "voice_finish"), { onFinishClicked?.invoke() })
        controlsRow.addView(finishButton)
        val headerContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = (10f * density).toInt()
            }
        }
        headerContainer.addView(statusText)
        headerContainer.addView(timerText)
        headerContainer.addView(transcriptText)

        val centerMicContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val micContentContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            addView(micContainer, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(creditText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
        }
        centerMicContainer.addView(waveView)
        centerMicContainer.addView(micContentContainer)

        // Reserve the action controls and bottom bar outside the weighted center area.
        controlsRow.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(4)
        }
        bottomRow.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(42))

        addView(headerContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(centerMicContainer, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(controlsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(4)
        })
        addView(bottomRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))

        downloadGate = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding((24f * density).toInt(), (20f * density).toInt(),
                (24f * density).toInt(), (20f * density).toInt())
            setBackgroundColor(0xFF101B2B.toInt())
        }
        downloadTitleText = TextView(context).apply {
            text = AppStrings.text(context, "voice_download_title")
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        downloadDescriptionText = TextView(context).apply {
            text = AppStrings.text(context, "voice_download_description")
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFFB8C7DA.toInt())
            setPadding(0, (10f * density).toInt(), 0, (14f * density).toInt())
        }
        downloadStatusText = TextView(context).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(0xFFE8EEF8.toInt())
        }
        downloadGateProgress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
            progressTintList = android.content.res.ColorStateList.valueOf(0xFF60A5FA.toInt())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33475566)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (6f * density).toInt()).apply {
                topMargin = (12f * density).toInt()
                bottomMargin = (12f * density).toInt()
            }
        }
        downloadButton = TextView(context).apply {
            text = AppStrings.text(context, "voice_download")
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding((22f * density).toInt(), (12f * density).toInt(),
                (22f * density).toInt(), (12f * density).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(0xFF2563EB.toInt())
            }
            setOnClickListener { if (downloadButton.isEnabled) onDownloadModelClicked?.invoke() }
        }
        downloadGate.addView(downloadTitleText)
        downloadGate.addView(downloadDescriptionText)
        downloadGate.addView(downloadStatusText)
        downloadGate.addView(downloadGateProgress)
        downloadGate.addView(downloadButton)
        addView(downloadGate, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        downloadGate.visibility = View.GONE
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    /**
     * Keep the action row and bottom bar reserved; scale only the flexible voice content.
     * The microphone remains proportional to the available panel height but is bounded
     * so compact keyboard heights cannot consume the action controls' space.
     */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h <= 0) return

        val panelHeightDp = h / density
        val scale = (panelHeightDp / 240f).coerceIn(0.80f, 1.04f)
        val micSize = (dp(56) * scale).toInt().coerceIn(dp(44), dp(64))
        val micFrameSize = micSize

        (micContainer.layoutParams as? LayoutParams)?.let { params ->
            if (params.width != micFrameSize || params.height != micFrameSize) {
                params.width = micFrameSize
                params.height = micFrameSize
                micContainer.layoutParams = params
            }
        }
        (micButton.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
            if (params.width != micSize || params.height != micSize) {
                params.width = micSize
                params.height = micSize
                micButton.layoutParams = params
            }
        }

        creditText.textSize = 11.5f
        creditText.includeFontPadding = false
        creditText.setPadding(0, 0, 0, 0)
        waveView.layoutParams?.let { params ->
            val waveHeight = (dp(22) * scale).toInt().coerceIn(dp(16), dp(28))
            val margin = (dp(2) * scale).toInt()
            if (params.height != waveHeight || (params as? LayoutParams)?.topMargin != margin ||
                (params as? LayoutParams)?.bottomMargin != margin) {
                params.height = waveHeight
                (params as? LayoutParams)?.let {
                    it.topMargin = margin
                    it.bottomMargin = margin
                }
                waveView.layoutParams = params
            }
        }
        statusText.textSize = (10.5f + ((scale - 0.80f) / 0.24f) * 2f).coerceIn(10.5f, 12.5f)
        statusText.maxLines = 2
        statusText.includeFontPadding = false
        timerText.textSize = (11f + scale).coerceIn(11f, 12f)
        (getChildAt(0)?.layoutParams as? LayoutParams)?.let { params ->
            val top = (dp(10) * scale).toInt()
            if (params.topMargin != top) {
                params.topMargin = top
                getChildAt(0).layoutParams = params
            }
        }
        getChildAt(0)?.setPadding(0, (dp(2) * scale).toInt(), 0, (dp(2) * scale).toInt())
        for (index in 0 until controlsRow.childCount) {
            (controlsRow.getChildAt(index) as? TextView)?.let { button ->
                button.textSize = (10f + scale).coerceIn(10f, 11f)
                button.setPadding((dp(12) * scale).toInt(), (dp(6) * scale).toInt(),
                    (dp(12) * scale).toInt(), (dp(6) * scale).toInt())
            }
        }
        (controlsRow.layoutParams as? LayoutParams)?.let { params ->
            val top = (dp(2) * scale).toInt()
            if (params.topMargin != top) {
                params.topMargin = top
                controlsRow.layoutParams = params
            }
        }
        (getChildAt(childCount - 1)?.layoutParams as? LayoutParams)?.let { params ->
            if (params.height != dp(42)) {
                params.height = dp(42)
                getChildAt(childCount - 1).layoutParams = params
            }
        }
    }

    fun showDownloadGate(isDownloading: Boolean, status: String, progress: Int?) {
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !== downloadGate) child.visibility = View.GONE
        }
        downloadGate.visibility = View.VISIBLE
        downloadInProgress = isDownloading
        downloadStatusText.text = status.ifBlank {
            AppStrings.text(context, if (isDownloading) "voice_model_downloading" else "voice_model_required")
        }
        downloadGateProgress.visibility = if (isDownloading || progress != null) View.VISIBLE else View.GONE
        downloadGateProgress.isIndeterminate = progress == null
        if (progress != null) downloadGateProgress.progress = progress.coerceIn(0, 100)
        downloadButton.isEnabled = !isDownloading
        downloadButton.alpha = if (isDownloading) 0.55f else 1f
        downloadButton.text = AppStrings.text(context,
            if (isDownloading) "voice_download_downloading_button" else "voice_download")
    }

    fun showVoiceReadyUi() {
        if (!::downloadGate.isInitialized) return
        downloadInProgress = false
        downloadGate.visibility = View.GONE
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child !== downloadGate) child.visibility = View.VISIBLE
        }
    }

    @SuppressLint("MissingPermission")
    fun startListening(): Boolean {
        if (listening || finalizing || paused) {
            if (paused) setStatusMessage(AppStrings.text(context, "voice_paused_hint"))
            return false
        }
        accumulatedRecordingMs = 0L
        timerText.text = "00:00 / 01:00"
        return startCapture(resetBuffer = true)
    }

    @SuppressLint("MissingPermission")
    private fun startCapture(resetBuffer: Boolean): Boolean {
        if (listening || finalizing) return false
        check(recordingJob?.isActive != true) { AppStrings.text(context, "voice_capture_previous") }
        val minimumBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minimumBuffer > 0) { AppStrings.text(context, "voice_audio_unsupported") }
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimumBuffer * 2, SAMPLE_RATE)
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            AppStrings.text(context, "mic_start_error")
        }
        if (resetBuffer) {
            pcmBuffer.clear()
            speechDetectedInCapture = false
        }
        transcriptText.text = ""
        transcriptText.visibility = View.GONE
        val vad = com.velora.keyboard.voice.VoiceActivityDetector(
            sampleRate = SAMPLE_RATE,
            initialSpeechTimeoutMs = VAD_INITIAL_SPEECH_TIMEOUT_MS,
            silenceDurationMs = VAD_SILENCE_DURATION_MS,
            speechThresholdRms = VAD_SPEECH_THRESHOLD_RMS,
            initialSpeechDetected = speechDetectedInCapture
        )
        try {
            recorder.startRecording()
        } catch (error: Exception) {
            recorder.release()
            throw error
        }
        audioRecord = recorder
        paused = false
        listening = true
        recordingStartedAt = SystemClock.elapsedRealtime()
        pauseButton.text = AppStrings.text(context, "voice_pause")
        mainHandler.removeCallbacks(timerRunnable)
        mainHandler.post(timerRunnable)
        setListeningState(true, AppStrings.text(context, "voice_silence"))
        recordingJob = voiceScope.launch(Dispatchers.IO) {
            val buffer = ShortArray(2048)
            try {
                while (listening) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count <= 0) continue
                    var sumSquares = 0.0
                    for (i in 0 until count) {
                        val sample = buffer[i]
                        sumSquares += sample.toDouble() * sample.toDouble()
                    }
                    val rms = sqrt(sumSquares / count)
                    val shouldStop = vad.shouldStop(rms, count)
                    speechDetectedInCapture = vad.hasDetectedSpeech
                    // Ignore leading room noise completely; only speech sessions reach Nara SAR.
                    if (vad.hasDetectedSpeech) pcmBuffer.append(buffer, count)
                    val reachedLimit = pcmBuffer.size() >= MAX_SAMPLES
                    mainHandler.post { updateAmplitude((rms / 12000.0).toFloat().coerceIn(0f, 1f)) }
                    if (reachedLimit || shouldStop) {
                        mainHandler.post { onAutoStopDetected?.invoke() }
                        break
                    }
                }
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Voice AudioRecord capture error", error)
                if (listening) mainHandler.post { setStatusMessage(error.message ?: AppStrings.text(context, "mic_read_error")) }
            }
        }
        return true
    }

    private fun finalizeUtterance() {
        if (finalizing) return
        finalizing = true
        mainHandler.post { setStatusMessage(AppStrings.text(context, "voice_processing")) }
        val samples = pcmBuffer.snapshot()
        voiceScope.launch(Dispatchers.Default) {
            var result = ""
            var failed = false
            try {
                synchronized(inferenceLock) {
                    result = com.velora.keyboard.voice.NaraSarRuntime.transcribe(context, samples).trim()
                }
            } catch (error: Exception) {
                failed = true
                ErrorDiagnosticLogger.logSilent("Voice ONNX inference error", error)
            }
            pcmBuffer.clear()
            val committed = result.trim()
            mainHandler.post {
                if (committed.isNotEmpty()) {
                    // Preserve Nara SAR output exactly; do not rewrite its punctuation.
                    onFinalText(committed + " ")
                }
                transcriptText.text = ""
                transcriptText.visibility = View.GONE
                finalizing = false
                when {
                    failed -> setStatusMessage(AppStrings.text(context, "voice_transcription_failed"))
                    committed.isEmpty() -> setStatusMessage(AppStrings.text(context, "voice_no_speech_recognized"))
                    listening -> setStatusMessage(AppStrings.voiceListening(context))
                    else -> setListeningState(false, AppStrings.voiceIdle(context))
                }
            }
        }
    }

    fun stopListening() {
        repeatDeleteHandler.removeCallbacks(repeatDeleteRunnable)
        if (!listening && !paused) return
        if (listening) accumulatedRecordingMs += SystemClock.elapsedRealtime() - recordingStartedAt
        listening = false
        paused = false
        mainHandler.removeCallbacks(timerRunnable)
        val recorder = audioRecord
        audioRecord = null
        try {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice AudioRecord stop error", error)
        }
        try {
            recorder?.release()
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice AudioRecord release error", error)
        }
        if (!awaitCaptureStopped()) {
            paused = true
            setStatusMessage(AppStrings.text(context, "voice_capture_wait_finish"))
            return
        }
        timerText.text = formatDuration(accumulatedRecordingMs)
        if (finalizing) {
            setStatusMessage(AppStrings.text(context, "voice_processing_wait"))
        } else if (!speechDetectedInCapture) {
            pcmBuffer.clear()
            setStatusMessage(AppStrings.text(context, "voice_no_speech"))
        } else if (pcmBuffer.size() < SAMPLE_RATE / 4) {
            pcmBuffer.clear()
            setStatusMessage(AppStrings.text(context, "voice_audio_too_short"))
        } else {
            finalizeUtterance()
            setStatusMessage(AppStrings.text(context, "voice_processing"))
        }
    }

    fun isPaused(): Boolean = paused

    fun pauseListening() {
        if (!listening || finalizing) return
        accumulatedRecordingMs += SystemClock.elapsedRealtime() - recordingStartedAt
        listening = false
        paused = true
        mainHandler.removeCallbacks(timerRunnable)
        val recorder = audioRecord
        audioRecord = null
        try {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice pause error", error)
        }
        try { recorder?.release() } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice pause release error", error)
        }
        if (!awaitCaptureStopped()) {
            setStatusMessage(AppStrings.text(context, "voice_capture_wait_resume"))
            return
        }
        timerText.text = formatDuration(accumulatedRecordingMs)
        pauseButton.text = AppStrings.text(context, "voice_resume")
        updateMicVisualState()
        waveView.updateAmplitude(0.08f, false)
        setStatusMessage(AppStrings.text(context, "voice_paused_hint"))
    }

    fun resumeListening(): Boolean {
        if (!paused || finalizing) return false
        return try {
            startCapture(resetBuffer = false)
        } catch (error: Exception) {
            paused = true
            setStatusMessage(AppStrings.text(context, "voice_mic_restart_error"))
            false
        }
    }

    fun cancelListening() {
        if (finalizing) return
        repeatDeleteHandler.removeCallbacks(repeatDeleteRunnable)
        mainHandler.removeCallbacks(timerRunnable)
        val recorder = audioRecord
        audioRecord = null
        listening = false
        paused = false
        try {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice cancel stop error", error)
        }
        try { recorder?.release() } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice cancel release error", error)
        }
        if (!awaitCaptureStopped()) {
            paused = true
            setStatusMessage(AppStrings.text(context, "voice_capture_wait_cancel"))
            return
        }
        pcmBuffer.clear()
        speechDetectedInCapture = false
        accumulatedRecordingMs = 0L
        timerText.text = "00:00 / 01:00"
        transcriptText.text = ""
        transcriptText.visibility = View.GONE
        pauseButton.text = AppStrings.text(context, "voice_pause")
        setListeningState(false, AppStrings.voiceIdle(context))
    }

    private fun formatDuration(durationMs: Long): String {
        val seconds = (durationMs / 1000L).coerceAtMost(MAX_RECORD_SECONDS.toLong())
        return "%02d:%02d / 01:00".format(seconds / 60L, seconds % 60L)
    }

    /**
     * Stop/release the active AudioRecord and wait for its reader thread to exit.
     * A session is never resumed or finalized while an old reader can still append PCM.
     */
    private fun awaitCaptureStopped(): Boolean {
        val recorder = audioRecord
        audioRecord = null
        try {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice AudioRecord stop error", error)
        }
        try {
            recorder?.release()
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Voice AudioRecord release error", error)
        }
        val reader = recordingJob
        if (reader != null) {
            reader.cancel()
            val stopped = runBlocking {
                withTimeoutOrNull(2_000L) {
                    reader.join()
                    true
                } ?: false
            }
            if (!stopped) return false
        }
        recordingJob = null
        return true
    }

    fun refreshUiLanguage() {
        creditText.text = AppStrings.text(context, "voice_idle_prompt")
        downloadTitleText.text = AppStrings.text(context, "voice_download_title")
        downloadDescriptionText.text = AppStrings.text(context, "voice_download_description")
        downloadStatusText.text = AppStrings.text(
            context,
            if (downloadInProgress) "voice_model_downloading" else "voice_model_required"
        )
        downloadButton.text = AppStrings.text(
            context,
            if (downloadInProgress) "voice_download_downloading_button" else "voice_download"
        )
        cancelButton.text = AppStrings.text(context, "voice_cancel")
        pauseButton.text = AppStrings.text(context, if (paused) "voice_resume" else "voice_pause")
        finishButton.text = AppStrings.text(context, "voice_finish")
        val idle = !paused && !finalizing && !listening
        statusText.text = when {
            paused -> AppStrings.text(context, "voice_paused_hint")
            finalizing -> AppStrings.text(context, "voice_processing")
            listening -> AppStrings.voiceListening(context)
            else -> ""
        }
        statusText.visibility = if (idle) View.GONE else View.VISIBLE
        updateMicVisualState()
    }

    fun setListeningState(listening: Boolean, message: String) {
        this.listening = listening
        val idle = !listening && !paused && !finalizing &&
            message == AppStrings.voiceIdle(context)
        statusText.text = if (idle) "" else message
        statusText.visibility = if (idle) View.GONE else View.VISIBLE
        updateMicVisualState()
        waveView.updateAmplitude(0.08f, listening)
        if (!listening) waveView.reset()
    }

    private fun updateMicVisualState() {
        val circleColor = when {
            listening -> 0xFFFF3B30.toInt()
            finalizing -> 0xFFFF9500.toInt()
            else -> currentTheme.actionReturnBgColor
        }
        orbView.setState(listening, paused, finalizing)
        orbView.setThemeColors(circleColor, currentTheme.dividerColor)
        creditText.visibility = if (!listening && !paused && !finalizing) View.VISIBLE else View.GONE
        micContainer.invalidate()
    }

    fun setStatusMessage(message: String) {
        statusText.text = message
        statusText.visibility = View.VISIBLE
        updateMicVisualState()
    }
    fun updateAmplitude(rms: Float) {
        val level = rms.coerceIn(0f, 1f)
        orbView.updateAmplitude(level)
        waveView.updateAmplitude((level * 5f).coerceIn(0.08f, 1.0f), listening)
    }

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        statusText.setTextColor(theme.textColor)
        timerText.setTextColor(theme.hintTextColor)
        creditText.setTextColor(theme.hintTextColor)
        creditText.alpha = 0.8f
        for (button in listOf(cancelButton, pauseButton, finishButton)) {
            button.setTextColor(theme.textColor)
            button.alpha = if (button.isEnabled) 1f else 0.45f
        }
        micButton.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -105, theme.actionReturnTextColor, 28f))
        waveView.setBarColor(theme.actionReturnBgColor, theme.dividerColor)
        orbView.setThemeColors(theme.actionReturnBgColor, theme.dividerColor)
        updateMicVisualState()
        btnKeyboardIcon.background = PanelThemeHelper.createCardDrawable(theme, 6f * density, isSpecial = true, density = density)
        btnBackspaceIcon.background = PanelThemeHelper.createCardDrawable(theme, 6f * density, isSpecial = true, density = density)
        btnKeyboardIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -106, theme.iconColor, 24f))
        btnBackspaceIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -5, theme.iconColor, 24f))
        invalidate()
    }

    override fun onDetachedFromWindow() {
        repeatDeleteHandler.removeCallbacks(repeatDeleteRunnable)
        mainHandler.removeCallbacks(timerRunnable)
        orbView.stopAnimation()
        super.onDetachedFromWindow()
    }

    /**
     * Premium glass microphone orb. Ring expansion and core motion follow the real
     * RMS level delivered by AudioRecord; no synthetic audio level is generated.
     */
    private class GlassOrbView(context: Context) : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val bounds = RectF()
        private var accentColor = 0xFF0A84FF.toInt()
        private var secondaryColor = 0x668E8E93
        private var active = false
        private var paused = false
        private var processing = false
        private var targetAmplitude = 0f
        private var smoothAmplitude = 0f
        private var phase = 0f
        private var coreShader: RadialGradient? = null
        private var glowShader: RadialGradient? = null
        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!active) return
                smoothAmplitude += (targetAmplitude - smoothAmplitude) * 0.22f
                phase += 0.075f + smoothAmplitude * 0.11f
                invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        fun setThemeColors(primary: Int, secondary: Int) {
            accentColor = primary
            secondaryColor = secondary
            rebuildShaders(width.toFloat(), height.toFloat())
            invalidate()
        }

        fun setState(isActive: Boolean, isPaused: Boolean, isProcessing: Boolean) {
            active = isActive
            paused = isPaused
            processing = isProcessing
            if (active) {
                Choreographer.getInstance().removeFrameCallback(frameCallback)
                Choreographer.getInstance().postFrameCallback(frameCallback)
            } else {
                Choreographer.getInstance().removeFrameCallback(frameCallback)
                if (paused) {
                    targetAmplitude = smoothAmplitude
                } else {
                    targetAmplitude = 0f
                    smoothAmplitude = 0f
                }
                invalidate()
            }
        }

        fun updateAmplitude(level: Float) {
            if (active) targetAmplitude = level.coerceIn(0f, 1f)
        }

        fun stopAnimation() {
            active = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildShaders(w.toFloat(), h.toFloat())
        }

        private fun rebuildShaders(w: Float, h: Float) {
            if (w <= 0f || h <= 0f) return
            val cx = w * 0.5f
            val cy = h * 0.5f
            val radius = minOf(w, h) * 0.36f
            val r = Color.red(accentColor)
            val g = Color.green(accentColor)
            val b = Color.blue(accentColor)
            coreShader = RadialGradient(
                cx - radius * 0.30f, cy - radius * 0.38f, radius * 1.45f,
                intArrayOf(Color.argb(245, 255, 255, 255), accentColor, Color.argb(235, r, g, b)),
                floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
            )
            glowShader = RadialGradient(
                cx, cy, minOf(w, h) * 0.49f,
                intArrayOf(Color.argb(78, r, g, b), Color.argb(0, r, g, b)),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
            )
            fillPaint.shader = coreShader
            glowPaint.shader = glowShader
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val size = minOf(width, height).toFloat()
            if (size <= 0f) return
            val cx = width * 0.5f
            val cy = height * 0.5f
            val amp = smoothAmplitude
            val pulse = if (active) kotlin.math.sin(phase).toFloat() * 0.012f else 0f
            val base = size * 0.5f

            glowPaint.alpha = when {
                active -> 220
                processing -> 155
                paused -> 110
                else -> 85
            }
            canvas.drawCircle(cx, cy, base * (0.96f + amp * 0.08f), glowPaint)

            ringPaint.color = when {
                active -> accentColor
                processing -> 0xFFFF9F0A.toInt()
                paused -> 0xFF8E8E93.toInt()
                else -> secondaryColor
            }
            ringPaint.alpha = if (active) 185 + (amp * 65f).toInt() else 115
            ringPaint.strokeWidth = size * 0.018f
            canvas.drawCircle(cx, cy, base * (0.79f + amp * 0.13f + pulse), ringPaint)
            ringPaint.alpha = if (active) 105 + (amp * 80f).toInt() else 65
            ringPaint.strokeWidth = size * 0.012f
            canvas.drawCircle(cx, cy, base * (0.91f + amp * 0.09f - pulse), ringPaint)

            val coreRadius = base * (0.62f + amp * 0.035f + pulse)
            fillPaint.alpha = 255
            canvas.drawCircle(cx, cy, coreRadius, fillPaint)

            highlightPaint.color = Color.WHITE
            highlightPaint.alpha = if (active) 76 else 58
            bounds.set(cx - coreRadius * 0.62f, cy - coreRadius * 0.73f,
                cx + coreRadius * 0.32f, cy - coreRadius * 0.05f)
            canvas.drawOval(bounds, highlightPaint)

            arcPaint.color = Color.WHITE
            arcPaint.alpha = if (active) 170 else 95
            arcPaint.strokeWidth = size * 0.018f
            val arcRadius = coreRadius * 1.12f
            bounds.set(cx - arcRadius, cy - arcRadius, cx + arcRadius, cy + arcRadius)
            canvas.drawArc(bounds, 205f, if (active) 105f + amp * 65f else 92f, false, arcPaint)
        }

        override fun onDetachedFromWindow() {
            stopAnimation()
            super.onDetachedFromWindow()
        }
    }

    private class AudioWaveformView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val wavePath = android.graphics.Path()
        private var idleColor = 0x338E8E93
        private var activeColor = 0xFF0A84FF.toInt()
        private var currentAmp = 0.08f
        private var smoothAmp = 0.08f
        private var isActive = false
        private var phase = 0f
        private val layers = listOf(
            Triple(1.0f, 1.0f, 2.6f * density),
            Triple(0.68f, 1.45f, 1.8f * density),
            Triple(0.42f, 2.1f, 1.3f * density)
        )
        private var waveShader: LinearGradient? = null
        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!isActive && smoothAmp <= 0.09f) return
                phase += 0.16f
                smoothAmp += (currentAmp - smoothAmp) * 0.25f
                invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        private fun rebuildWaveShader(w: Float) {
            waveShader = if (w > 0f) LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(activeColor, idleColor, activeColor),
                null,
                Shader.TileMode.CLAMP
            ) else null
        }

        fun setBarColor(active: Int, idle: Int) {
            activeColor = active
            idleColor = idle
            rebuildWaveShader(width.toFloat())
            invalidate()
        }

        fun updateAmplitude(amp: Float, active: Boolean) {
            val wasInactive = !isActive
            currentAmp = if (active) amp.coerceIn(0.12f, 1.0f) else 0.08f
            isActive = active
            if (active && wasInactive) {
                Choreographer.getInstance().removeFrameCallback(frameCallback)
                Choreographer.getInstance().postFrameCallback(frameCallback)
            } else if (!active && wasInactive.not()) {
                Choreographer.getInstance().removeFrameCallback(frameCallback)
                Choreographer.getInstance().postFrameCallback(frameCallback)
            }
        }

        fun reset() {
            updateAmplitude(0.08f, false)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildWaveShader(w.toFloat())
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val centerY = h / 2f
            if (!isActive) {
                wavePaint.shader = null
                wavePaint.color = idleColor
                wavePaint.alpha = 255
                wavePaint.strokeWidth = 2f * density
                canvas.drawLine(w * 0.15f, centerY, w * 0.85f, centerY, wavePaint)
                return
            }

            wavePaint.shader = waveShader
            var index = 0
            while (index < layers.size) {
                val layer = layers[index]
                val ampScale = layer.first
                val freqMult = layer.second
                val strokeW = layer.third
                wavePaint.strokeWidth = strokeW
                wavePaint.alpha = when (index) { 0 -> 255; 1 -> 170; else -> 105 }
                wavePath.reset()
                val maxAmplitude = (h * 0.44f) * smoothAmp * ampScale
                val stepPx = 4f * density
                var x = 0f
                while (x <= w) {
                    val normX = x / w
                    val envelope = sin(Math.PI * normX).toFloat()
                    val angle = (normX * Math.PI * 2.5 * freqMult).toFloat() + phase + (index * 1.1f)
                    val y = centerY + sin(angle) * maxAmplitude * envelope * envelope
                    if (x == 0f) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                    x += stepPx
                }
                canvas.drawPath(wavePath, wavePaint)
                index++
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }
    }
}
