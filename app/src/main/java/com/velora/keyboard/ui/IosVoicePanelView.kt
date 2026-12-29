package com.velora.keyboard.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.theme.PanelThemeHelper
import kotlin.concurrent.thread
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

    private companion object {
        const val SAMPLE_RATE = 16000
        const val MAX_RECORD_SECONDS = 60
        const val MAX_SAMPLES = SAMPLE_RATE * MAX_RECORD_SECONDS
        const val VAD_SILENCE_DURATION_MS = 1_500L
        const val VAD_SPEECH_THRESHOLD_RMS = 500.0
    }

    private val density = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val repeatDeleteHandler = Handler(Looper.getMainLooper())
    private val repeatDeleteRunnable = object : Runnable {
        override fun run() {
            onKeyAction(-5)
            repeatDeleteHandler.postDelayed(this, 65L)
        }
    }
    private val inferenceLock = Any()
    private val pcmLock = Any()
    private val pcmRing = ShortArray(MAX_SAMPLES)
    private var ringWriteIndex = 0
    private var ringSize = 0
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    @Volatile private var listening = false
    @Volatile private var finalizing = false
    @Volatile private var paused = false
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
    private val pauseButton: TextView
    private val creditText: TextView
    private val micContainer: FrameLayout
    private val micCircleBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val micButton: ImageView
    private val btnKeyboardIcon: ImageView
    private val btnBackspaceIcon: ImageView
    private val waveView: AudioWaveformView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (264f * density).toInt())
        setPadding((12f * density).toInt(), (10f * density).toInt(), (12f * density).toInt(), (6f * density).toInt())

        statusText = TextView(context).apply {
            text = AppStrings.voiceIdle(context)
            textSize = 14f
            gravity = Gravity.CENTER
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
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (44f * density).toInt()).apply {
                topMargin = (8f * density).toInt()
                bottomMargin = (8f * density).toInt()
            }
        }
        micContainer = FrameLayout(context).apply {
            layoutParams = LayoutParams((78f * density).toInt(), (78f * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x333B82F6)
            }
        }
        micButton = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            background = micCircleBg.apply { setColor(KeyboardTheme.IOS_LIGHT.actionReturnBgColor) }
            setImageDrawable(KeyIconRenderer.createIconDrawable(context, -105, Color.WHITE, 28f))
            layoutParams = FrameLayout.LayoutParams((66f * density).toInt(), (66f * density).toInt(), Gravity.CENTER)
            setOnClickListener {
                com.velora.keyboard.feedback.KeyFeedbackManager.performFeedback(this, 32)
                onMicToggleClicked?.invoke()
            }
        }
        micContainer.addView(micButton)
        creditText = TextView(context).apply {
            text = AppStrings.text(context, "powered_nara")
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, (6f * density).toInt(), 0, (6f * density).toInt())
        }
        val bottomRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (42f * density).toInt())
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
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (34f * density).toInt()).apply {
                topMargin = (4f * density).toInt()
            }
        }
        fun control(label: String, action: () -> Unit): TextView = TextView(context).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(0xFFE8EEF8.toInt())
            background = GradientDrawable().apply {
                cornerRadius = 18f * density
                setColor(0x332E3B50)
                setStroke((1f * density).toInt(), 0x335F7898)
            }
            setPadding((14f * density).toInt(), 0, (14f * density).toInt(), 0)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).apply {
                marginStart = (4f * density).toInt(); marginEnd = (4f * density).toInt()
            }
            setOnClickListener { action() }
        }
        controlsRow.addView(control("ပယ်ဖျက်", { onCancelClicked?.invoke() }))
        pauseButton = control("ခဏရပ်", { onPauseToggleClicked?.invoke() })
        controlsRow.addView(pauseButton)
        controlsRow.addView(control("ပြီးပြီ", { onFinishClicked?.invoke() }))
        addView(statusText)
        addView(timerText)
        addView(transcriptText)
        addView(waveView)
        addView(micContainer)
        addView(creditText)
        addView(controlsRow)
        addView(bottomRow)
    }

    @SuppressLint("MissingPermission")
    fun startListening(): Boolean {
        if (listening || finalizing) return false
        accumulatedRecordingMs = 0L
        timerText.text = "00:00 / 01:00"
        return startCapture(resetBuffer = true)
    }

    @SuppressLint("MissingPermission")
    private fun startCapture(resetBuffer: Boolean): Boolean {
        if (listening || finalizing) return false
        val minimumBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minimumBuffer > 0) { "ဒီဖုန်းမှာ 16 kHz AudioRecord မရနိုင်ပါ" }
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
        if (resetBuffer) synchronized(pcmLock) {
            ringWriteIndex = 0
            ringSize = 0
        }
        transcriptText.text = ""
        transcriptText.visibility = View.GONE
        val vad = com.velora.keyboard.voice.VoiceActivityDetector(
            sampleRate = SAMPLE_RATE,
            silenceDurationMs = VAD_SILENCE_DURATION_MS,
            speechThresholdRms = VAD_SPEECH_THRESHOLD_RMS
        )
        recorder.startRecording()
        audioRecord = recorder
        paused = false
        listening = true
        recordingStartedAt = SystemClock.elapsedRealtime()
        pauseButton.text = "ခဏရပ်"
        mainHandler.removeCallbacks(timerRunnable)
        mainHandler.post(timerRunnable)
        setListeningState(true, AppStrings.text(context, "voice_silence"))
        recordingThread = thread(name = "VELORA-Voice-Capture") {
            val buffer = ShortArray(2048)
            try {
                while (listening) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count <= 0) continue
                    var sumSquares = 0.0
                    var reachedLimit = false
                    synchronized(pcmLock) {
                        val acceptedCount = minOf(count, MAX_SAMPLES - ringSize)
                        for (i in 0 until acceptedCount) {
                            val sample = buffer[i]
                            pcmRing[ringWriteIndex] = sample
                            ringWriteIndex = (ringWriteIndex + 1) % pcmRing.size
                            ringSize++
                            sumSquares += sample.toDouble() * sample.toDouble()
                        }
                        reachedLimit = ringSize >= MAX_SAMPLES
                    }
                    val rms = sqrt(sumSquares / count)
                    mainHandler.post { updateAmplitude((rms / 12000.0).toFloat().coerceIn(0f, 1f)) }
                    if (reachedLimit || vad.shouldStop(rms, count)) {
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
        val samples = snapshotPcm()
        thread(name = "VELORA-Voice-Final") {
            var result = ""
            try {
                synchronized(inferenceLock) {
                    if (samples.size >= SAMPLE_RATE / 4) {
                        result = com.velora.keyboard.voice.NaraSarRuntime.transcribe(context, samples).trim()
                    }
                }
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Voice ONNX inference error", error)
                mainHandler.post { setStatusMessage(error.message ?: "အသံကို စာသားပြောင်းမရပါ") }
            }
            synchronized(pcmLock) {
                ringWriteIndex = 0
                ringSize = 0
            }
            finalizing = false
            val committed = result.trim()
            mainHandler.post {
                if (committed.isNotEmpty()) {
                    // Commit the final Nara SAR result to the editor without leaving
                    // a duplicate raw-transcript preview in the voice panel.
                    onFinalText(committed + " ")
                }
                transcriptText.text = ""
                transcriptText.visibility = View.GONE
                setStatusMessage(
                    if (listening) AppStrings.voiceListening(context)
                    else "စကားပြောရန် မိုက်ခလုတ်ကို နှိပ်ပါ"
                )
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
        try { recordingThread?.join(400L) } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        recordingThread = null
        timerText.text = formatDuration(accumulatedRecordingMs)
        if (snapshotPcm().size >= SAMPLE_RATE / 4 && !finalizing) {
            finalizeUtterance()
            setStatusMessage(AppStrings.text(context, "voice_processing"))
        } else if (finalizing) {
            setStatusMessage("စာသားပြောင်းလဲနေပါသည်...")
        } else {
            setListeningState(false, AppStrings.voiceIdle(context))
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
        try { recordingThread?.join(400L) } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        recordingThread = null
        timerText.text = formatDuration(accumulatedRecordingMs)
        pauseButton.text = "ဆက်ပြော"
        setStatusMessage("ခဏရပ်ထားသည်")
    }

    fun resumeListening(): Boolean {
        if (!paused || finalizing) return false
        return try {
            startCapture(resetBuffer = false)
        } catch (error: Exception) {
            paused = true
            setStatusMessage(error.message ?: "မိုက်ခရိုဖုန်း ပြန်ဖွင့်မရပါ")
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
        try { recordingThread?.join(400L) } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        recordingThread = null
        synchronized(pcmLock) { ringWriteIndex = 0; ringSize = 0 }
        accumulatedRecordingMs = 0L
        timerText.text = "00:00 / 01:00"
        transcriptText.text = ""
        transcriptText.visibility = View.GONE
        pauseButton.text = "ခဏရပ်"
        setListeningState(false, AppStrings.voiceIdle(context))
    }

    private fun formatDuration(durationMs: Long): String {
        val seconds = (durationMs / 1000L).coerceAtMost(MAX_RECORD_SECONDS.toLong())
        return "%02d:%02d / 01:00".format(seconds / 60L, seconds % 60L)
    }

    private fun snapshotPcm(): ShortArray = synchronized(pcmLock) {
        val result = ShortArray(ringSize)
        val start = (ringWriteIndex - ringSize + pcmRing.size) % pcmRing.size
        for (i in 0 until ringSize) result[i] = pcmRing[(start + i) % pcmRing.size]
        result
    }

    fun refreshUiLanguage() {
        creditText.text = AppStrings.text(context, "powered_nara")
        if (!listening && !finalizing) statusText.text = AppStrings.voiceIdle(context)
        updateMicVisualState()
    }

    fun setListeningState(listening: Boolean, message: String) {
        this.listening = listening
        statusText.text = message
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
        micCircleBg.setColor(circleColor)
        micContainer.animate().cancel()
        if (listening) {
            startMicBreathingAnimation()
        } else {
            micContainer.scaleX = 1.0f
            micContainer.scaleY = 1.0f
        }
        micContainer.invalidate()
    }

    private fun startMicBreathingAnimation() {
        if (!listening) return
        micContainer.animate()
            .scaleX(1.09f)
            .scaleY(1.09f)
            .setDuration(650L)
            .withEndAction {
                if (!listening) return@withEndAction
                micContainer.animate()
                    .scaleX(1.0f)
                    .scaleY(1.0f)
                    .setDuration(650L)
                    .withEndAction { startMicBreathingAnimation() }
                    .start()
            }
            .start()
    }

    fun setStatusMessage(message: String) {
        statusText.text = message
        updateMicVisualState()
    }
    fun updateAmplitude(rms: Float) {
        waveView.updateAmplitude((rms * 5f).coerceIn(0.08f, 1.0f), listening)
    }

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        statusText.setTextColor(theme.textColor)
        timerText.setTextColor(theme.hintTextColor)
        creditText.setTextColor(theme.hintTextColor)
        creditText.alpha = 0.8f
        updateMicVisualState()
        micButton.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -105, theme.actionReturnTextColor, 28f))
        waveView.setBarColor(theme.actionReturnBgColor, theme.dividerColor)
        btnKeyboardIcon.background = PanelThemeHelper.createCardDrawable(theme, 6f * density, isSpecial = true, density = density)
        btnBackspaceIcon.background = PanelThemeHelper.createCardDrawable(theme, 6f * density, isSpecial = true, density = density)
        btnKeyboardIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -106, theme.iconColor, 24f))
        btnBackspaceIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -5, theme.iconColor, 24f))
        invalidate()
    }

    override fun onDetachedFromWindow() {
        repeatDeleteHandler.removeCallbacks(repeatDeleteRunnable)
        mainHandler.removeCallbacks(timerRunnable)
        micContainer.animate().cancel()
        super.onDetachedFromWindow()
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
        private val animator = object : Runnable {
            override fun run() {
                if (!isActive && smoothAmp <= 0.09f) return
                phase += 0.16f
                smoothAmp += (currentAmp - smoothAmp) * 0.25f
                invalidate()
                postDelayed(this, 16L)
            }
        }

        fun setBarColor(active: Int, idle: Int) {
            activeColor = active
            idleColor = idle
            invalidate()
        }

        fun updateAmplitude(amp: Float, active: Boolean) {
            val wasInactive = !isActive
            currentAmp = if (active) amp.coerceIn(0.12f, 1.0f) else 0.08f
            isActive = active
            if (active && wasInactive) {
                removeCallbacks(animator)
                post(animator)
            } else if (!active && wasInactive.not()) {
                removeCallbacks(animator)
                post(animator)
            }
            invalidate()
        }

        fun reset() {
            updateAmplitude(0.08f, false)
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

            wavePaint.shader = android.graphics.LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(activeColor, idleColor, activeColor),
                null,
                android.graphics.Shader.TileMode.CLAMP
            )
            for ((index, layer) in layers.withIndex()) {
                val (ampScale, freqMult, strokeW) = layer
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
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            removeCallbacks(animator)
        }
    }
}
