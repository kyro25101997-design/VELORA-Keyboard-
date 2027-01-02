package com.velora.keyboard.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Local Nara SAR ONNX runner.
 *
 * Audio is captured as mono 16 kHz PCM, normalized, then passed to the
 * Nara INT8 acoustic graph with a Kotlin port of the published CTC beam
 * decoder, bilingual binary language model and Burmese syllable constraints.
 */
class NaraSarEngine(private val context: Context) {

    companion object {
        private const val TAG = "NaraSarEngine"
        private const val SAMPLE_RATE = 16_000
        private const val MAX_RECORDING_SECONDS = 30
        private const val MIN_MODEL_BYTES = 300_000_000L
        private const val DEFAULT_IDLE_UNLOAD_DELAY_MS = 45_000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val idleUnloadRunnable = Runnable {
        engineScope.launch(Dispatchers.IO) { unloadIfIdle() }
    }
    /**
     * Nara SAR files are stored independently from ML Kit's managed handwriting model.
     * Public location: Download/VELORA_Voice_Model/
     */
    private val sharedModelDir: File by lazy {
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "VELORA_Voice_Model"
        ).apply { mkdirs() }
    }
    private val onnxFile: File get() = File(sharedModelDir, "acoustic.onnx")
    private val lmFile: File get() = File(sharedModelDir, "language.lm")
    private val configFile: File get() = File(sharedModelDir, "sar.json")

    @Volatile private var ortEnv: OrtEnvironment? = null
    @Volatile private var ortSession: OrtSession? = null
    @Volatile private var inputName: String? = null

    @Volatile private var isRecording = false
    @Volatile private var isTranscribing = false
    @Volatile private var isPreparing = false
    private val sampleLock = Any()
    /** Serializes ONNX session creation, inference, and close. */
    private val sessionLock = Any()
    private val recordedSamples = ArrayList<Float>()
    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null

    fun isRecordingNow(): Boolean = isRecording

    /** Prevent model replacement while the voice engine is recording, loading, or decoding. */
    fun isBusyForModelUpdate(): Boolean = isRecording || isPreparing || isTranscribing

    fun hasStoragePermission(): Boolean {
        val granted = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                Environment.isExternalStorageManager()
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> true
            else -> context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        return granted && (sharedModelDir.exists() || sharedModelDir.mkdirs())
    }

    /**
     * Required voice assets are checked independently before any microphone capture.
     * Keep these thresholds aligned with the public VELORA voice-model contract.
     */
    fun isVoiceModelReady(): Boolean {
        val ready = onnxFile.isFile && onnxFile.length() > 1_000_000L &&
            configFile.isFile && configFile.length() > 100L
        if (!ready) invalidateLoadedState()
        return ready
    }

    @Synchronized
    fun invalidateLoadedState() {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        synchronized(sessionLock) {
            try { ortSession?.close() } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Nara SAR stale ONNX session close error", error)
            }
            ortSession = null
            ortEnv = null
            inputName = null
        }
        isPreparing = false
    }

    fun isModelCachedOnDevice(): Boolean {
        val cached = isVoiceModelReady() &&
            lmFile.isFile && lmFile.length() > 80_000_000L &&
            File(sharedModelDir, "LICENSE").isFile &&
            File(sharedModelDir, "NOTICE").isFile
        if (!cached) invalidateLoadedState()
        return cached
    }

    /** Checks the model files and the initialized ONNX session before voice capture starts. */
    fun isModelReady(context: Context): Boolean {
        return context.applicationContext.packageName == this.context.applicationContext.packageName &&
            isModelCachedOnDevice() && ortSession != null && ortEnv != null && inputName != null
    }

    /** Converts the in-memory 16 kHz PCM16 samples directly into Nara SAR inference input. */
    @Synchronized
    fun transcribePcm(context: Context, pcm16k: ShortArray): String {
        require(context.applicationContext.packageName == this.context.applicationContext.packageName) {
            "Nara SAR context mismatch"
        }
        if (pcm16k.isEmpty()) return ""
        val floatSamples = FloatArray(pcm16k.size) { index -> pcm16k[index] / 32768.0f }
        return runInference(floatSamples)
    }

    private data class PrepareCallback(
        val onProgress: (String) -> Unit,
        val onReady: () -> Unit,
        val onError: (String) -> Unit
    )

    private val prepareCallbacks = mutableListOf<PrepareCallback>()

    @Synchronized
    fun ensureModelReady(
        onProgress: (String) -> Unit,
        onReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        if (isModelReady(context)) {
            postMain { onReady() }
            return
        }
        if (!hasStoragePermission()) {
            postMain { onError("VOICE_MODEL_STORAGE_REQUIRED") }
            return
        }
        if (!isVoiceModelReady()) {
            postMain { onError("VOICE_MODEL_MISSING_DOWNLOAD") }
            return
        }
        prepareCallbacks += PrepareCallback(onProgress, onReady, onError)
        if (isPreparing) return
        isPreparing = true
        engineScope.launch(Dispatchers.IO) {
            var failure: String? = null
            try {
                val progressCallbacks = synchronized(this@NaraSarEngine) { prepareCallbacks.toList() }
                progressCallbacks.forEach { callback ->
                    postMain { callback.onProgress("VOICE_MODEL_OPENING") }
                }
                loadOnnxSession()
                NaraSarFinalDecoder(sharedModelDir).close()
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Nara SAR model/ONNX preparation error", error)
                Log.e(TAG, "Unable to prepare Nara SAR", error)
                failure = "VOICE_MODEL_OPEN_FAILED"
            }
            val callbacks = synchronized(this@NaraSarEngine) {
                isPreparing = false
                prepareCallbacks.toList().also { prepareCallbacks.clear() }
            }
            callbacks.forEach { callback ->
                if (failure == null) postMain { callback.onReady() }
                else postMain { callback.onError(failure!!) }
            }
            // The IME owns idle timing; keep the model resident while its panel is open.
        }
    }

    private fun loadOnnxSession() = synchronized(sessionLock) {
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions()
        options.setCPUArenaAllocator(false)
        options.setMemoryPatternOptimization(false)
        options.setIntraOpNumThreads(2)
        var newSession: OrtSession? = null
        try {
            newSession = environment.createSession(onnxFile.absolutePath, options)
            check(newSession.inputNames.contains("audio")) { "Nara ONNX input 'audio' မတွေ့ပါ" }
            val previous = ortSession
            ortSession = newSession
            ortEnv = environment
            inputName = "audio"
            newSession = null
            runCatching { previous?.close() }.onFailure {
                ErrorDiagnosticLogger.logSilent("Nara SAR previous ONNX session close error", it)
            }
        } finally {
            runCatching { newSession?.close() }
            options.close()
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun startRecording(onAmplitude: (Float) -> Unit) {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        check(hasMicPermission()) { "Microphone Permission မရသေးပါ။ VELORA App ထဲမှ ဖွင့်ပေးပါ။" }
        check(ortSession != null) { "Nara SAR Model မဖွင့်ရသေးပါ" }
        if (isRecording) return

        val minimumBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minimumBuffer > 0) { "VOICE_AUDIO_UNSUPPORTED" }

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimumBuffer * 2, SAMPLE_RATE)
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "VOICE_MIC_START_FAILED"
        }

        synchronized(sampleLock) { recordedSamples.clear() }
        audioRecord = recorder
        recorder.startRecording()
        isRecording = true

        recordingJob = engineScope.launch(Dispatchers.IO) {
            val buffer = ShortArray(2048)
            try {
                while (isRecording) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count <= 0) continue

                    var sumSquares = 0.0
                    synchronized(sampleLock) {
                        for (i in 0 until count) {
                            val sample = buffer[i] / 32768f
                            recordedSamples.add(sample)
                            sumSquares += sample * sample
                        }
                        val maximumSamples = SAMPLE_RATE * MAX_RECORDING_SECONDS
                        if (recordedSamples.size > maximumSamples) {
                            recordedSamples.subList(0, recordedSamples.size - maximumSamples).clear()
                        }
                    }
                    val rms = sqrt(sumSquares / count).toFloat()
                    onAmplitude(rms.coerceIn(0f, 1f))
                }
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Nara SAR AudioRecord capture error", error)
                Log.e(TAG, "Audio capture stopped", error)
            }
        }
    }

    private fun hasMicPermission(): Boolean =
        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    @Synchronized
    fun stopAndTranscribe(
        onResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        // Keep the model-update guard active after microphone capture ends and
        // until ONNX inference and decoding have fully completed.
        isTranscribing = true
        stopRecorder()
        // Copy once for inference, then release the boxed Float list immediately.
        val samples = synchronized(sampleLock) {
            recordedSamples.toFloatArray().also { recordedSamples.clear() }
        }
        try {
            engineScope.launch(Dispatchers.Default) {
                try {
                    check(samples.size >= SAMPLE_RATE / 2) { "VOICE_AUDIO_TOO_SHORT" }
                    val transcript = runInference(samples)
                    postMain { onResult(transcript) }
                } catch (error: Exception) {
                    ErrorDiagnosticLogger.logSilent("Nara SAR ONNX inference error", error)
                    Log.e(TAG, "Transcription failed", error)
                    postMain { onError("VOICE_TRANSCRIPTION_FAILED") }
                } finally {
                    samples.fill(0f)
                    isTranscribing = false
                }
            }
        } catch (error: Exception) {
            isTranscribing = false
            throw error
        }
    }

    fun cancelRecording() {
        stopRecorder()
        synchronized(sampleLock) { recordedSamples.clear() }
    }

    /** Called by the IME only after the voice panel closes and recording has stopped. */
    fun scheduleIdleUnload(delayMs: Long = DEFAULT_IDLE_UNLOAD_DELAY_MS) {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        mainHandler.postDelayed(idleUnloadRunnable, delayMs.coerceAtLeast(0L))
    }

    fun cancelIdleUnload() {
        mainHandler.removeCallbacks(idleUnloadRunnable)
    }

    /** Release the native ONNX session immediately when the system reports memory pressure. */
    @Synchronized
    fun unloadIfIdle() {
        if (isRecording || isTranscribing || isPreparing) return
        synchronized(sessionLock) {
            val sessionToClose = ortSession
            val environmentToClose = ortEnv
            try {
                sessionToClose?.close()
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Nara SAR idle ONNX session unload error", error)
                Log.w(TAG, "Error unloading idle ONNX session", error)
            } finally {
                ortSession = null
                inputName = null
                try {
                    // ONNX Runtime 1.19.2 keeps OrtEnvironment process-global;
                    // close() is intentionally a no-op, while session.close()
                    // releases the model's native session allocations.
                    environmentToClose?.close()
                } catch (error: Exception) {
                    ErrorDiagnosticLogger.logSilent("Nara SAR idle ONNX environment close error", error)
                    Log.w(TAG, "Error closing idle ONNX environment", error)
                } finally {
                    ortEnv = null
                }
            }
        }
    }

    @Synchronized
    private fun stopRecorder() {
        isRecording = false
        val recorder = audioRecord
        audioRecord = null
        try {
            if (recorder != null) {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
                recorder.release()
            }
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Nara SAR AudioRecord release error", error)
            Log.w(TAG, "Error while releasing recorder", error)
        }
        recordingJob?.cancel()
        recordingJob = null
    }

    private fun runInference(audio: FloatArray): String = synchronized(sessionLock) {
        val session = checkNotNull(ortSession) { "VOICE_MODEL_NOT_READY" }
        val environment = checkNotNull(ortEnv) { "VOICE_MODEL_NOT_READY" }
        val name = checkNotNull(inputName) { "VOICE_MODEL_NOT_READY" }
        val decoder = NaraSarFinalDecoder(sharedModelDir)
        try {
            val parts = ArrayList<String>()
            for ((start, end) in splitAtQuietPoints(audio)) {
                val input = normalizeChunk(audio.copyOfRange(start, end))
                check(input.size <= 168_000) { "Nara audio chunk exceeds model limit" }
                if (input.any { kotlin.math.abs(it) > 1e-5f }) {
                    val tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(input),
                        longArrayOf(1L, input.size.toLong()))
                    tensor.use {
                        val result = session.run(mapOf(name to tensor))
                        result.use { output ->
                            check(output.size() > 0)
                            val logits = extractLogits(output[0].value)
                            check(logits.all { it.size == 9865 && it.all(Float::isFinite) }) {
                                "Nara acoustic output shape/data mismatch"
                            }
                            val decoded = decoder.decode(logits).trim()
                            if (decoded.isNotEmpty()) parts.add(decoded)
                        }
                    }
                }
            }
            parts.joinToString(" ").trim()
        } finally {
            decoder.close()
        }
    }

    private fun splitAtQuietPoints(samples: FloatArray): List<Pair<Int, Int>> {
        val result = ArrayList<Pair<Int, Int>>()
        var start = 0
        while (start < samples.size) {
            var end = minOf(start + 160_000, samples.size)
            if (end < samples.size) {
                var quietest = Double.POSITIVE_INFINITY
                var best = end
                var at = maxOf(start, end - 32_000)
                while (at <= end - 3_200) {
                    var energy = 0.0
                    for (i in at until at + 3_200) energy += samples[i].toDouble() * samples[i]
                    if (energy < quietest) { quietest = energy; best = at }
                    at += 320
                }
                end = maxOf(start + 128_000, best + 1_600)
                if (samples.size - end < 4_000) end = samples.size
            }
            result.add(start to end)
            start = end
        }
        return result
    }

    private fun normalizeChunk(input: FloatArray): FloatArray {
        var mean = 0.0
        for (sample in input) mean += sample.toDouble()
        mean /= input.size
        var energy = 0.0
        for (sample in input) {
            val centered = sample.toDouble() - mean
            energy += centered * centered
        }
        val rms = kotlin.math.sqrt(energy / input.size + 1e-5)
        return FloatArray(input.size) { ((input[it] - mean) / rms).toFloat() }
    }

    private fun extractLogits(value: Any): Array<FloatArray> {
        val outer = value as? Array<*> ?: error("ONNX output rank mismatch")
        val rows = if (outer.isNotEmpty() && outer[0] is Array<*>) outer[0] as Array<*> else outer
        return Array(rows.size) { rows[it] as? FloatArray ?: error("Invalid ONNX logits row") }
    }

    private fun postMain(action: () -> Unit) {
        mainHandler.post(action)
    }

    @Synchronized
    fun release() {
        mainHandler.removeCallbacks(idleUnloadRunnable)
        cancelRecording()
        mainHandler.removeCallbacks(idleUnloadRunnable)
        synchronized(sessionLock) {
            try {
                ortSession?.close()
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Nara SAR ONNX session close error", error)
                Log.w(TAG, "Error closing ONNX session", error)
            } finally {
                ortSession = null
                ortEnv = null
                inputName = null
            }
        }
        engineScope.cancel()
        // OrtEnvironment is process-global; do not close the shared singleton.
    }
}
