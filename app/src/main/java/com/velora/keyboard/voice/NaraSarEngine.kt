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
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import kotlin.concurrent.thread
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
        private const val MODEL_URL = "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/onnx/acoustic.onnx"
        private const val LM_URL = "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/language.lm"
        private const val CONFIG_URL = "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/sar.json"
        private const val LICENSE_URL = "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/LICENSE"
        private const val NOTICE_URL = "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/NOTICE"
        private const val MODEL_SHA = "f16c6e4bc3274699004bef99af18bb4be08add6ec7d8b0a036fa48210cdab058"
        private const val LM_SHA = "a3d35159009285b32973acbfea40ebc1dd03df71032b83119217f255d4ce3558"
        private const val CONFIG_SHA = "2ccd3f72f3db378ec2a2749d99ed8e28e532a356d8ed0ab634c2962f75852571"
        private const val LICENSE_SHA = "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"
        private const val NOTICE_SHA = "5608e30fea7207e29fdf6f5b8c9d071f74593fe8410af85df19af67597a12fb6"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    /**
     * Public model directory. Users can find and keep the Nara SAR files
     * under Download/VELORA/models outside the app's private sandbox.
     */
    private val sharedModelDir: File by lazy {
        val modelDirectory = if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            // Android 10 enforces scoped storage for targetSdk 34.
            context.getExternalFilesDir("nara_sar") ?: File(context.filesDir, "nara_sar")
        } else {
            File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "VELORA/models"
            )
        }
        modelDirectory.apply { mkdirs() }
    }
    private val onnxFile: File get() = File(sharedModelDir, "acoustic.onnx")
    private val lmFile: File get() = File(sharedModelDir, "language.lm")
    private val configFile: File get() = File(sharedModelDir, "sar.json")

    @Volatile private var ortEnv: OrtEnvironment? = null
    @Volatile private var ortSession: OrtSession? = null
    @Volatile private var inputName: String? = null

    @Volatile private var isRecording = false
    @Volatile private var isPreparing = false
    private val sampleLock = Any()
    private val recordedSamples = ArrayList<Float>()
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null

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

    fun isModelCachedOnDevice(): Boolean {
        return onnxFile.exists() && onnxFile.length() > MIN_MODEL_BYTES &&
            lmFile.exists() && lmFile.length() > 80_000_000L &&
            configFile.exists() && configFile.length() > 100_000L &&
            File(sharedModelDir, "LICENSE").exists() && File(sharedModelDir, "NOTICE").exists()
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
        check(ortSession != null) { "Nara SAR Model မဖွင့်ရသေးပါ" }
        val floatSamples = FloatArray(pcm16k.size) { index -> pcm16k[index] / 32768.0f }
        return runInference(floatSamples)
    }

    @Synchronized
    fun ensureModelReady(
        onProgress: (String) -> Unit,
        onReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (isPreparing) {
            postMain { onProgress("Nara SAR Model ပြင်ဆင်နေပြီးပါပြီ...") }
            return
        }
        if (!hasStoragePermission()) {
            postMain { onError("Downloads Folder သုံးရန် Storage Permission ဖွင့်ပေးပါ") }
            return
        }
        isPreparing = true
        thread(name = "NaraSar-ModelSetup") {
            try {
                if (!isModelCachedOnDevice()) {
                    sharedModelDir.mkdirs()
                    postMain { onProgress("Nara SAR acoustic model ဒေါင်းလုဒ်...") }
                    downloadFile(MODEL_URL, onnxFile, MODEL_SHA) { percent ->
                        postMain { onProgress("Acoustic model: " + percent + "%") }
                    }
                    postMain { onProgress("Nara SAR bilingual language model ဒေါင်းလုဒ်...") }
                    downloadFile(LM_URL, lmFile, LM_SHA) { percent ->
                        postMain { onProgress("Language model: " + percent + "%") }
                    }
                    downloadFile(CONFIG_URL, configFile, CONFIG_SHA) { percent ->
                        postMain { onProgress("Nara config: " + percent + "%") }
                    }
                    downloadFile(LICENSE_URL, File(sharedModelDir, "LICENSE"), LICENSE_SHA) { }
                    downloadFile(NOTICE_URL, File(sharedModelDir, "NOTICE"), NOTICE_SHA) { }
                }
                loadOnnxSession()
                NaraSarFinalDecoder(sharedModelDir).close()
                postMain { onReady() }
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Nara SAR model/ONNX preparation error", error)
                Log.e(TAG, "Unable to prepare Nara SAR", error)
                postMain { onError(error.message ?: "Nara SAR Model ပြင်ဆင်မရပါ") }
            } finally {
                isPreparing = false
            }
        }
    }

    private fun downloadFile(
        urlString: String,
        destination: File,
        expectedSha256: String? = null,
        onPercent: (Int) -> Unit
    ) {
        val temporary = File(destination.parentFile, destination.name + ".part")
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 90_000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("User-Agent", "VELORA-Keyboard/1.0")
            }
            connection.connect()
            val response = connection.responseCode
            check(response in 200..299) { "Model server HTTP $response" }
            val total = connection.contentLengthLong
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(FileOutputStream(temporary)).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastPercent = -1
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        if (total > 0L) {
                            val percent = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onPercent(percent)
                            }
                        }
                    }
                    output.flush()
                }
            }
            check(temporary.exists() && temporary.length() > 100L) {
                "Downloaded file is empty"
            }
            if (expectedSha256 != null) {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                temporary.inputStream().buffered().use { input ->
                    val bytes = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(bytes)
                        if (count < 0) break
                        digest.update(bytes, 0, count)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                check(actual.equals(expectedSha256, true)) {
                    "SHA-256 verification failed for " + destination.name
                }
            }
            if (destination.exists()) destination.delete()
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                temporary.delete()
            }
        } finally {
            connection?.disconnect()
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun loadOnnxSession() {
        ortSession?.close()
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions()
        options.setIntraOpNumThreads(2)
        try {
            val session = environment.createSession(onnxFile.absolutePath, options)
            check(session.inputNames.contains("audio")) { "Nara ONNX input 'audio' မတွေ့ပါ" }
            ortEnv = environment
            inputName = "audio"
            ortSession = session
        } finally {
            options.close()
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun startRecording(onAmplitude: (Float) -> Unit) {
        check(hasMicPermission()) { "Microphone Permission မရသေးပါ။ VELORA App ထဲမှ ဖွင့်ပေးပါ။" }
        check(ortSession != null) { "Nara SAR Model မဖွင့်ရသေးပါ" }
        if (isRecording) return

        val minimumBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        check(minimumBuffer > 0) { "ဒီဖုန်းမှာ 16 kHz AudioRecord မရနိုင်ပါ" }

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimumBuffer * 2, SAMPLE_RATE)
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "Microphone ကို စတင်ဖွင့်မရပါ"
        }

        synchronized(sampleLock) { recordedSamples.clear() }
        audioRecord = recorder
        recorder.startRecording()
        isRecording = true

        recordingThread = thread(name = "NaraSar-AudioCapture") {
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

    fun stopAndTranscribe(
        onResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        stopRecorder()
        val samples = synchronized(sampleLock) { recordedSamples.toFloatArray() }
        thread(name = "NaraSar-Inference") {
            try {
                check(samples.size >= SAMPLE_RATE / 2) { "အသံတိုလွန်းနေပါသည်။ ထပ်ပြောကြည့်ပါ။" }
                val transcript = runInference(samples)
                postMain { onResult(transcript) }
            } catch (error: Exception) {
                ErrorDiagnosticLogger.logSilent("Nara SAR ONNX inference error", error)
                Log.e(TAG, "Transcription failed", error)
                postMain { onError(error.message ?: "အသံကို စာသားပြောင်းမရပါ") }
            }
        }
    }

    fun cancelRecording() {
        stopRecorder()
        synchronized(sampleLock) { recordedSamples.clear() }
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
        try {
            recordingThread?.join(1_000L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        recordingThread = null
    }

    private fun runInference(audio: FloatArray): String {
        val session = checkNotNull(ortSession)
        val environment = checkNotNull(ortEnv)
        val name = checkNotNull(inputName)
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
            return parts.joinToString(" ").trim()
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
        cancelRecording()
        try {
            ortSession?.close()
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Nara SAR ONNX session close error", error)
            Log.w(TAG, "Error closing ONNX session", error)
        }
        ortSession = null
        inputName = null
        // OrtEnvironment is process-global; do not close the shared singleton.
    }
}
