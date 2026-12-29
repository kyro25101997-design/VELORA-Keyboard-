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
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.velora.keyboard.theme.KeyboardTheme
import com.velora.keyboard.theme.ThemeablePanel
import com.velora.keyboard.theme.PanelThemeHelper
import kotlin.concurrent.thread
import kotlin.math.sqrt

class IosVoicePanelView @JvmOverloads constructor(
    context: Context,
    private val onPartialText: (String) -> Unit,
    private val onFinalText: (String) -> Unit,
    private val onKeyAction: (Int) -> Unit,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs), ThemeablePanel {
    var onMicToggleClicked: (() -> Unit)? = null
    var onSwitchToKeyboard: (() -> Unit)? = null
    var onBackspaceClicked: (() -> Unit)? = null

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val SILENCE_RMS_THRESHOLD = 450.0
        const val SILENCE_FINALIZE_MS = 1_300L
        const val PARTIAL_DECODE_INTERVAL_MS = 350L
        const val MAX_BUFFER_SAMPLES = SAMPLE_RATE * 30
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
    private val pcmRing = ShortArray(MAX_BUFFER_SAMPLES)
    private var ringWriteIndex = 0
    private var ringSize = 0
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null
    @Volatile private var listening = false
    @Volatile private var finalizing = false
    @Volatile private var partialInferenceRunning = false
    @Volatile private var speechDetected = false
    @Volatile private var lastSpeechTimestamp = 0L
    @Volatile private var lastPartialTimestamp = 0L
    @Volatile private var lastPartialResult = ""
    private var currentTheme: KeyboardTheme = KeyboardTheme.IOS_LIGHT

    private val statusText: TextView
    private val creditText: TextView
    private val micButton: ImageView
    private val btnKeyboardIcon: ImageView
    private val btnBackspaceIcon: ImageView
    private val waveView: WaveformBarView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (240f * density).toInt())
        setPadding((12f * density).toInt(), (10f * density).toInt(), (12f * density).toInt(), (6f * density).toInt())

        statusText = TextView(context).apply {
            text = "မိုက်ခရိုဖုန်းကို နှိပ်ပြီး စကားပြောပါ (မြန်မာ / English)"
            textSize = 14f
            gravity = Gravity.CENTER
        }
        waveView = WaveformBarView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (44f * density).toInt()).apply {
                topMargin = (8f * density).toInt()
                bottomMargin = (8f * density).toInt()
            }
        }
        micButton = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(KeyboardTheme.IOS_LIGHT.actionReturnBgColor)
            }
            setImageDrawable(KeyIconRenderer.createIconDrawable(context, -105, Color.WHITE, 28f))
            layoutParams = LayoutParams((66f * density).toInt(), (66f * density).toInt())
            setOnClickListener {
                com.velora.keyboard.feedback.KeyFeedbackManager.performFeedback(this, 32)
                onMicToggleClicked?.invoke()
            }
        }
        creditText = TextView(context).apply {
            text = "Powered by Nara SAR (Offline ASR)"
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
        addView(statusText)
        addView(waveView)
        addView(micButton)
        addView(creditText)
        addView(bottomRow)
    }

    @SuppressLint("MissingPermission")
    fun startListening() {
        if (listening) return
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
            "Microphone ကို စတင်ဖွင့်မရပါ"
        }
        synchronized(pcmLock) {
            ringWriteIndex = 0
            ringSize = 0
        }
        lastPartialResult = ""
        speechDetected = false
        finalizing = false
        lastSpeechTimestamp = System.currentTimeMillis()
        lastPartialTimestamp = lastSpeechTimestamp
        recorder.startRecording()
        audioRecord = recorder
        listening = true
        setListeningState(true, "နားထောင်နေပါသည်...")
        recordingThread = thread(name = "VELORA-Voice-Capture") {
            val buffer = ShortArray(2048)
            try {
                while (listening) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count <= 0) continue
                    var sumSquares = 0.0
                    synchronized(pcmLock) {
                        for (i in 0 until count) {
                            val sample = buffer[i]
                            pcmRing[ringWriteIndex] = sample
                            ringWriteIndex = (ringWriteIndex + 1) % pcmRing.size
                            if (ringSize < pcmRing.size) ringSize++
                            sumSquares += sample.toDouble() * sample.toDouble()
                        }
                    }
                    val rms = sqrt(sumSquares / count)
                    val now = System.currentTimeMillis()
                    if (rms >= SILENCE_RMS_THRESHOLD) {
                        speechDetected = true
                        lastSpeechTimestamp = now
                    }
                    mainHandler.post { updateAmplitude((rms / 12000.0).toFloat().coerceIn(0f, 1f)) }

                    if (speechDetected && !finalizing &&
                        now - lastSpeechTimestamp >= SILENCE_FINALIZE_MS
                    ) {
                        finalizeUtterance()
                    } else if (speechDetected && !finalizing &&
                        now - lastPartialTimestamp >= PARTIAL_DECODE_INTERVAL_MS
                    ) {
                        lastPartialTimestamp = now
                        decodePartial()
                    }
                }
            } catch (error: Exception) {
                if (listening) mainHandler.post { setStatusMessage(error.message ?: "Microphone ဖတ်မရပါ") }
            }
        }
    }

    private fun decodePartial() {
        if (partialInferenceRunning) return
        val samples = snapshotPcm()
        if (samples.size < SAMPLE_RATE / 2) return
        partialInferenceRunning = true
        thread(name = "VELORA-Voice-Partial") {
            try {
                synchronized(inferenceLock) {
                    if (!listening || finalizing) return@synchronized
                    try {
                        val result = com.velora.keyboard.voice.NaraSarRuntime.transcribe(context, samples)
                        if (result.isNotBlank() && result != lastPartialResult && listening && !finalizing) {
                            lastPartialResult = result
                            mainHandler.post { if (listening && !finalizing) onPartialText?.invoke(result) }
                        }
                    } catch (_: Exception) {
                        // Partial inference is best-effort; final inference reports errors.
                    }
                }
            } finally {
                partialInferenceRunning = false
            }
        }
    }

    private fun finalizeUtterance() {
        if (finalizing) return
        finalizing = true
        val samples = snapshotPcm()
        thread(name = "VELORA-Voice-Final") {
            var result = ""
            try {
                synchronized(inferenceLock) {
                    if (samples.size >= SAMPLE_RATE / 2) {
                        result = com.velora.keyboard.voice.NaraSarRuntime.transcribe(context, samples).trim()
                    }
                }
            } catch (error: Exception) {
                mainHandler.post { setStatusMessage(error.message ?: "အသံကို စာသားပြောင်းမရပါ") }
            }
            if (result.isBlank()) result = lastPartialResult.trim()
            synchronized(pcmLock) {
                ringWriteIndex = 0
                ringSize = 0
            }
            lastPartialResult = ""
            speechDetected = false
            finalizing = false
            lastSpeechTimestamp = System.currentTimeMillis()
            lastPartialTimestamp = lastSpeechTimestamp
            val committed = result.trim()
            mainHandler.post {
                if (committed.isNotEmpty()) onFinalText?.invoke("$committed ")
                else onFinalText?.invoke("")
                if (listening) setStatusMessage("ဆက်ပြောနိုင်ပါသည်...")
            }
        }
    }

    fun stopListening() {
        repeatDeleteHandler.removeCallbacks(repeatDeleteRunnable)
        if (!listening) return
        listening = false
        val recorder = audioRecord
        audioRecord = null
        try {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } catch (_: Exception) { }
        try { recorder?.release() } catch (_: Exception) { }
        try { recordingThread?.join(400L) } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        recordingThread = null
        if (speechDetected && !finalizing) {
            finalizeUtterance()
        } else if (!finalizing) {
            mainHandler.post { onFinalText?.invoke("") }
        }
        setListeningState(false, "အသံဖမ်းခြင်း ရပ်ထားပါသည်")
    }

    private fun snapshotPcm(): ShortArray = synchronized(pcmLock) {
        val result = ShortArray(ringSize)
        val start = (ringWriteIndex - ringSize + pcmRing.size) % pcmRing.size
        for (i in 0 until ringSize) result[i] = pcmRing[(start + i) % pcmRing.size]
        result
    }

    fun setListeningState(listening: Boolean, message: String) {
        this.listening = listening
        statusText.text = message
        (micButton.background as? GradientDrawable)?.setColor(
            if (listening) Color.parseColor("#FF3B30") else currentTheme.actionReturnBgColor
        )
        if (!listening) waveView.updateAmplitude(0f)
    }

    fun setStatusMessage(message: String) { statusText.text = message }
    fun updateAmplitude(rms: Float) { waveView.updateAmplitude(rms) }

    override fun applyTheme(theme: KeyboardTheme) {
        currentTheme = theme
        PanelThemeHelper.applyPanelBackground(this, theme)
        statusText.setTextColor(theme.textColor)
        creditText.setTextColor(theme.hintTextColor)
        creditText.alpha = 0.8f
        (micButton.background as? GradientDrawable)?.setColor(
            if (listening) Color.RED else theme.actionReturnBgColor
        )
        micButton.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -105, theme.actionReturnTextColor, 28f))
        btnKeyboardIcon.background = PanelThemeHelper.createCardDrawable(theme, 8f * density, true, density)
        btnBackspaceIcon.background = PanelThemeHelper.createCardDrawable(theme, 8f * density, true, density)
        btnKeyboardIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -106, theme.iconColor, 20f))
        btnBackspaceIcon.setImageDrawable(KeyIconRenderer.createIconDrawable(context, -5, theme.iconColor, 20f))
        invalidate()
    }

    override fun onDetachedFromWindow() {
        repeatDeleteHandler.removeCallbacks(repeatDeleteRunnable)
        super.onDetachedFromWindow()
    }

    private class WaveformBarView(context: Context) : View(context) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#007AFF")
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 6f
        }
        private val levels = FloatArray(16) { 0.1f }
        fun updateAmplitude(rms: Float) {
            for (i in 0 until levels.size - 1) levels[i] = levels[i + 1]
            levels[levels.lastIndex] = (rms * 5f).coerceIn(0.08f, 1.0f)
            invalidate()
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val step = width / (levels.size + 1).toFloat()
            val cy = height / 2f
            for (i in levels.indices) {
                val x = step * (i + 1)
                val halfH = (height * 0.45f) * levels[i]
                canvas.drawLine(x, cy - halfH, x, cy + halfH, barPaint)
            }
        }
    }
}
