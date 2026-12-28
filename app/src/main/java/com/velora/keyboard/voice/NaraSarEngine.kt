package com.velora.keyboard.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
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
 * repository's INT8 acoustic ONNX graph. The lightweight greedy CTC decoder
 * is intentionally identified as a baseline; Nara's full reference decoder
 * also uses its bilingual language model and Burmese syllable constraints.
 */
class NaraSarEngine(private val context: Context) {

    companion object {
        private const val TAG = "NaraSarEngine"
        private const val SAMPLE_RATE = 16_000
        private const val MAX_RECORDING_SECONDS = 30
        private const val MIN_MODEL_BYTES = 300_000_000L
        private const val MODEL_URL =
            "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/onnx/acoustic.onnx"
        private const val CONFIG_URL =
            "https://huggingface.co/YeeNyunn/nara-sar/resolve/main/sar.json"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sharedModelDir: File by lazy {
        (context.getExternalFilesDir("nara_sar") ?: File(context.filesDir, "nara_sar")).apply { mkdirs() }
    }
    private val onnxFile: File get() = File(sharedModelDir, "acoustic.onnx")
    private val lmFile: File get() = File(sharedModelDir, "language.lm")
    private val configFile: File get() = File(sharedModelDir, "sar.json")

    @Volatile private var ortEnv: OrtEnvironment? = null
    @Volatile private var ortSession: OrtSession? = null
    @Volatile private var inputName: String? = null
    @Volatile private var idToToken: Map<Int, String> = emptyMap()

    @Volatile private var isRecording = false
    @Volatile private var isPreparing = false
    private val sampleLock = Any()
    private val recordedSamples = ArrayList<Float>()
    private var audioRecord: AudioRecord? = null
    private var recordingThread: Thread? = null

    fun hasStoragePermission(): Boolean = sharedModelDir.exists() || sharedModelDir.mkdirs()

    fun isModelCachedOnDevice(): Boolean {
        return onnxFile.exists() && onnxFile.length() > MIN_MODEL_BYTES &&
            lmFile.exists() && lmFile.length() > 80_000_000L &&
            configFile.exists() && configFile.length() > 100_000L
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
                    downloadFile(MODEL_URL, onnxFile) { percent ->
                        postMain { onProgress("Acoustic model: " + percent + "%") }
                    }
                    postMain { onProgress("Nara SAR bilingual language model ဒေါင်းလုဒ်...") }
                    downloadFile("https://huggingface.co/YeeNyunn/nara-sar/resolve/main/language.lm", lmFile) { percent ->
                        postMain { onProgress("Language model: " + percent + "%") }
                    }
                    downloadFile(CONFIG_URL, configFile) { percent ->
                        postMain { onProgress("Nara config: " + percent + "%") }
                    }
                }
                loadOnnxSession()
                NaraSarFinalDecoder(sharedModelDir).close()
                postMain { onReady() }
            } catch (error: Exception) {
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

    private fun loadVocabulary() {
        val json = JSONObject(configFile.readText(Charsets.UTF_8))
        val map = LinkedHashMap<Int, String>()
        val id2char = json.optJSONObject("id2char")
        if (id2char != null) {
            val keys = id2char.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                key.toIntOrNull()?.let { map[it] = id2char.optString(key) }
            }
        } else {
            val idToTokenObject = json.optJSONObject("id2token")
                ?: json.optJSONObject("vocab")
            if (idToTokenObject != null) {
                val keys = idToTokenObject.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    key.toIntOrNull()?.let { map[it] = idToTokenObject.optString(key) }
                }
            } else {
                val vocabArray = json.optJSONArray("vocab")
                if (vocabArray != null) {
                    for (index in 0 until vocabArray.length()) {
                        map[index] = vocabArray.optString(index)
                    }
                }
            }
        }
        check(map.isNotEmpty()) { "sar.json ထဲတွင် id2char vocabulary မတွေ့ပါ" }
        idToToken = map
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
            Log.w(TAG, "Error closing ONNX session", error)
        }
        ortSession = null
        inputName = null
        // OrtEnvironment is process-global; do not close the shared singleton.
    }
}
