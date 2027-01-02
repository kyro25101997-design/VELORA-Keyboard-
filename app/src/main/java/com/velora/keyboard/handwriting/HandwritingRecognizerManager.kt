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
    private var activeLanguageTag: String? = null
    private var modelsReady = false
    @Volatile private var requestId = 0
    private val recognizerLock = Any()
    private val activeRecognitionCounts = java.util.IdentityHashMap<DigitalInkRecognizer, Int>()
    private val recognizersPendingClose = java.util.Collections.newSetFromMap(
        java.util.IdentityHashMap<DigitalInkRecognizer, Boolean>()
    )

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
            synchronized(recognizerLock) {
                if (request != requestId) return
                val replacement = DigitalInkRecognition.getClient(
                    DigitalInkRecognizerOptions.builder(model).build()
                )
                val previous = recognizer
                recognizer = replacement
                activeLanguageTag = if (isMyanmar) "my" else "en-US"
                previous?.let(::closeWhenUnusedLocked)
                isModelReady = true
            }
            onStatusChanged(if (isMyanmar) "HW_READY_MY" else "HW_READY_EN", true)
        } catch (error: Exception) {
            isModelReady = false
            ErrorDiagnosticLogger.logSilent("ML Kit dual client init error", error)
            onStatusChanged("ERROR:handwriting_start_failed", false)
        }
    }

    fun recognize(ink: Ink, onResults: (List<String>) -> Unit) {
        if (ink.strokes.isEmpty()) {
            onResults(emptyList())
            return
        }
        val activeRecognizer = synchronized(recognizerLock) {
            if (!isModelReady) {
                null
            } else {
                // Idle memory unloading may close the client while the handwriting
                // panel still reports READY. Recreate it from the retained model and
                // recognize this very ink immediately instead of dropping the stroke.
                var current = recognizer
                if (current == null) {
                    val languageTag = activeLanguageTag
                    val model = when (languageTag) {
                        "my" -> myModel
                        "en-US" -> enModel
                        else -> null
                    }
                    if (languageTag != null && model != null) {
                        current = runCatching {
                            DigitalInkRecognition.getClient(
                                DigitalInkRecognizerOptions.builder(model).build()
                            )
                        }.onFailure {
                            ErrorDiagnosticLogger.logSilent(
                                "ML Kit handwriting recognizer recovery failed: $languageTag", it
                            )
                        }.getOrNull()
                        recognizer = current
                    }
                }
                current?.also {
                    activeRecognitionCounts[it] = (activeRecognitionCounts[it] ?: 0) + 1
                }
            }
        }
        if (activeRecognizer == null) {
            onResults(emptyList())
            return
        }
        try {
            activeRecognizer.recognize(ink)
                .addOnSuccessListener { result ->
                    finishRecognition(activeRecognizer)
                    onResults(result.candidates.map { it.text }.take(3))
                }
                .addOnFailureListener { error ->
                    finishRecognition(activeRecognizer)
                    ErrorDiagnosticLogger.logSilent("ML Kit Handwriting recognition error", error)
                    onResults(emptyList())
                }
        } catch (error: Exception) {
            finishRecognition(activeRecognizer)
            ErrorDiagnosticLogger.logSilent("ML Kit Handwriting recognition start error", error)
            onResults(emptyList())
        }
    }

    private fun closeWhenUnusedLocked(target: DigitalInkRecognizer) {
        if ((activeRecognitionCounts[target] ?: 0) == 0) {
            runCatching { target.close() }.onFailure {
                ErrorDiagnosticLogger.logSilent("ML Kit recognizer close error", it)
            }
            recognizersPendingClose.remove(target)
        } else {
            recognizersPendingClose.add(target)
        }
    }

    private fun finishRecognition(target: DigitalInkRecognizer) {
        synchronized(recognizerLock) {
            val remaining = (activeRecognitionCounts[target] ?: 1) - 1
            if (remaining <= 0) {
                activeRecognitionCounts.remove(target)
                if (recognizersPendingClose.remove(target)) {
                    runCatching { target.close() }.onFailure {
                        ErrorDiagnosticLogger.logSilent("Deferred ML Kit recognizer close error", it)
                    }
                }
            } else {
                activeRecognitionCounts[target] = remaining
            }
        }
    }

    /**
     * Releases only the active ML Kit client while retaining downloaded model
     * handles and language state. recognize() can then lazily recreate the client.
     * Keep isModelReady true because the handwriting panel's model is still ready.
     */
    fun unloadRecognizer() {
        synchronized(recognizerLock) {
            recognizer?.let(::closeWhenUnusedLocked)
            recognizer = null
        }
    }

    fun close() {
        synchronized(recognizerLock) {
            requestId++
            recognizer?.let(::closeWhenUnusedLocked)
            recognizer = null
            myModel = null
            enModel = null
            activeLanguageTag = null
            modelsReady = false
            isModelReady = false
        }
    }
}
