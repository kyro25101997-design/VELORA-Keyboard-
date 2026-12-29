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
    private var currentModel: DigitalInkRecognitionModel? = null
    private var requestId = 0

    var isModelReady: Boolean = false
        private set

    fun setLanguage(isMyanmar: Boolean, onStatusChanged: (String) -> Unit) {
        val request = ++requestId
        val tag = if (isMyanmar) "my" else "en-US"
        val identifier = DigitalInkRecognitionModelIdentifier.fromLanguageTag(tag)
        if (identifier == null) {
            isModelReady = false
            onStatusChanged("ဒီဘာသာစကားအတွက် Handwriting Model မရရှိပါ")
            return
        }

        val model = DigitalInkRecognitionModel.builder(identifier).build()
        currentModel = model
        isModelReady = false
        recognizer?.close()
        recognizer = null

        val remoteModelManager = RemoteModelManager.getInstance()
        remoteModelManager.isModelDownloaded(model)
            .addOnSuccessListener { downloaded ->
                if (request != requestId) return@addOnSuccessListener
                if (downloaded) {
                    initRecognizer(model, request)
                    onStatusChanged(if (isMyanmar) "မြန်မာ လက်ရေးရေးနိုင်ပါပြီ" else "Write English here")
                } else {
                    onStatusChanged("Handwriting model ဒေါင်းလုဒ်ဆွဲနေသည်...")
                    remoteModelManager.download(model, DownloadConditions.Builder().build())
                        .addOnSuccessListener {
                            if (request != requestId) return@addOnSuccessListener
                            initRecognizer(model, request)
                            onStatusChanged(if (isMyanmar) "မြန်မာ လက်ရေးရေးနိုင်ပါပြီ" else "Write English here")
                        }
                        .addOnFailureListener {
                            if (request == requestId) {
                                isModelReady = false
                                onStatusChanged("Model ဒေါင်းလုဒ်မအောင်မြင်ပါ (အင်တာနက်စစ်ဆေးပါ)")
                            }
                        }
                }
            }
            .addOnFailureListener {
                if (request == requestId) {
                    isModelReady = false
                    onStatusChanged("Handwriting Model ကို ဖွင့်မရပါ")
                }
            }
    }

    private fun initRecognizer(model: DigitalInkRecognitionModel, request: Int) {
        if (request != requestId) return
        recognizer?.close()
        recognizer = DigitalInkRecognition.getClient(
            DigitalInkRecognizerOptions.builder(model).build()
        )
        isModelReady = true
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
        currentModel = null
        isModelReady = false
    }
}
