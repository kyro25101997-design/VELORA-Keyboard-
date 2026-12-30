package com.velora.keyboard.handwriting

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger

class HandwritingRecognizerManager {

    private var recognizer: DigitalInkRecognizer? = null
    private var myModel: DigitalInkRecognitionModel? = null
    private var enModel: DigitalInkRecognitionModel? = null
    private var modelsReady = false
    private var requestId = 0

    var isModelReady: Boolean = false
        private set

    fun ensureModelsReady(
        isMyanmar: Boolean,
        onStatusChanged: (String, Boolean) -> Unit
    ) {
        checkAndPrepareModel(if (isMyanmar) "my" else "en-US", onStatusChanged)
    }

    fun checkAndPrepareModel(languageTag: String, onStatusChanged: (String, Boolean) -> Unit) {
        val request = ++requestId
        val normalizedTag = when (languageTag.lowercase()) {
            "my", "my-mm" -> "my"
            "en", "en-us" -> "en-US"
            else -> {
                onStatusChanged("ERROR:handwriting_model_missing", false)
                return
            }
        }
        onStatusChanged("HW_CHECKING", false)
        val identifier = try {
            DigitalInkRecognitionModelIdentifier.fromLanguageTag(normalizedTag)
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Handwriting model identifier error: $normalizedTag", error)
            null
        }
        if (identifier == null) {
            onStatusChanged("ERROR:handwriting_model_missing", false)
            return
        }

        val model = DigitalInkRecognitionModel.builder(identifier).build()
        val manager = RemoteModelManager.getInstance()
        val isMyanmar = normalizedTag == "my"

        // ML Kit owns Digital Ink model versions. Calling download() for an installed
        // model lets its manager check/refresh the managed model without replacing the
        // app or bundling a second copy. Keep the active recognizer usable during checks.
        manager.isModelDownloaded(model)
            .addOnSuccessListener { downloaded ->
                if (request != requestId) return@addOnSuccessListener
                if (downloaded) {
                    if (isMyanmar) myModel = model else enModel = model
                } else {
                    onStatusChanged("DOWNLOADING:$normalizedTag", false)
                }
                manager.download(model, DownloadConditions.Builder().requireWifi().build())
                    .addOnSuccessListener {
                        if (request != requestId) return@addOnSuccessListener
                        if (isMyanmar) myModel = model else enModel = model
                        activateLanguage(isMyanmar, request, onStatusChanged)
                    }
                    .addOnFailureListener { error ->
                        if (request != requestId) return@addOnFailureListener
                        ErrorDiagnosticLogger.logSilent("Handwriting model refresh/download failed: $normalizedTag", error)
                        val cachedModel = if (isMyanmar) myModel else enModel
                        if (downloaded && cachedModel != null) {
                            // A network/update failure must not take a working offline model away.
                            activateLanguage(isMyanmar, request, onStatusChanged)
                        } else {
                            isModelReady = false
                            onStatusChanged("ERROR:handwriting_download_failed", false)
                        }
                    }
            }
            .addOnFailureListener { error ->
                if (request != requestId) return@addOnFailureListener
                ErrorDiagnosticLogger.logSilent("Handwriting model check failed: $normalizedTag", error)
                val cachedModel = if (isMyanmar) myModel else enModel
                if (cachedModel != null) {
                    activateLanguage(isMyanmar, request, onStatusChanged)
                } else {
                    isModelReady = false
                    onStatusChanged("ERROR:handwriting_check_failed", false)
                }
            }
    }

    fun downloadModel(languageTag: String, onStatusChanged: (String, Boolean) -> Unit) {
        isModelReady = false
        val normalizedTag = when (languageTag.lowercase()) {
            "my", "my-mm" -> "my"
            "en", "en-us" -> "en-US"
            else -> {
                isModelReady = false
                onStatusChanged("ERROR:handwriting_model_missing", false)
                return
            }
        }
        val request = ++requestId
        val identifier = try {
            DigitalInkRecognitionModelIdentifier.fromLanguageTag(normalizedTag)
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Handwriting download identifier error: $normalizedTag", error)
            null
        }
        if (identifier == null) {
            isModelReady = false
            onStatusChanged("ERROR:handwriting_model_missing", false)
            return
        }
        val model = DigitalInkRecognitionModel.builder(identifier).build()
        val manager = RemoteModelManager.getInstance()
        onStatusChanged("DOWNLOADING:$normalizedTag", false)
        manager.download(model, DownloadConditions.Builder().build())
            .addOnSuccessListener {
                if (request != requestId) return@addOnSuccessListener
                if (normalizedTag == "my") myModel = model else enModel = model
                activateLanguage(normalizedTag == "my", request, onStatusChanged)
            }
            .addOnFailureListener { error ->
                if (request != requestId) return@addOnFailureListener
                ErrorDiagnosticLogger.logSilent("Handwriting model download failed: $normalizedTag", error)
                isModelReady = false
                onStatusChanged("ERROR:handwriting_download_failed", false)
            }
    }

    fun setLanguage(isMyanmar: Boolean, onStatusChanged: (String) -> Unit) {
        checkAndPrepareModel(if (isMyanmar) "my" else "en") { status, _ -> onStatusChanged(status) }
    }

    private fun activateLanguage(
        isMyanmar: Boolean,
        request: Int,
        onStatusChanged: (String, Boolean) -> Unit
    ) {
        if (request != requestId) return
        val model = if (isMyanmar) myModel else enModel
        if (model == null) {
            modelsReady = false
            isModelReady = false
            onStatusChanged("ERROR:handwriting_model_not_found", false)
            return
        }
        try {
            recognizer?.close()
            recognizer = DigitalInkRecognition.getClient(
                DigitalInkRecognizerOptions.builder(model).build()
            )
            isModelReady = true
            onStatusChanged(if (isMyanmar) "HW_READY_MY" else "HW_READY_EN", true)
        } catch (error: Exception) {
            isModelReady = false
            ErrorDiagnosticLogger.logSilent("ML Kit dual client init error", error)
            onStatusChanged("ERROR:handwriting_start_failed", false)
        }
    }

    fun recognize(ink: Ink, onResults: (List<String>) -> Unit) {
        val activeRecognizer = recognizer
        if (!isModelReady || activeRecognizer == null || ink.strokes.isEmpty()) {
            onResults(emptyList())
            return
        }
        activeRecognizer.recognize(ink)
            .addOnSuccessListener { result ->
                onResults(result.candidates.map { it.text }.take(3))
            }
            .addOnFailureListener { error ->
                ErrorDiagnosticLogger.logSilent("ML Kit Handwriting recognition error", error)
                onResults(emptyList())
            }
    }

    fun close() {
        requestId++
        recognizer?.close()
        recognizer = null
        myModel = null
        enModel = null
        modelsReady = false
        isModelReady = false
    }
}
