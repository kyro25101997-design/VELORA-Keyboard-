package com.velora.keyboard.handwriting

import com.google.android.gms.tasks.Tasks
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
        val request = ++requestId
        val myIdentifier = try {
            DigitalInkRecognitionModelIdentifier.fromLanguageTag("my")
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Myanmar handwriting model tag error", error)
            null
        }
        val enIdentifier = try {
            DigitalInkRecognitionModelIdentifier.fromLanguageTag("en-US")
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("English handwriting model tag error", error)
            null
        }
        if (myIdentifier == null || enIdentifier == null) {
            isModelReady = false
            onStatusChanged("လက်ရေးမော်ဒယ် အချက်အလက် ရှာမတွေ့ပါ", false)
            return
        }

        val burmese = myModel ?: DigitalInkRecognitionModel.builder(myIdentifier).build().also { myModel = it }
        val english = enModel ?: DigitalInkRecognitionModel.builder(enIdentifier).build().also { enModel = it }
        val manager = RemoteModelManager.getInstance()
        val checkMy = manager.isModelDownloaded(burmese)
        val checkEn = manager.isModelDownloaded(english)

        onStatusChanged("မြန်မာနှင့် English လက်ရေးမော်ဒယ်များ စစ်ဆေးနေပါသည်...", false)
        Tasks.whenAllComplete(checkMy, checkEn)
            .addOnSuccessListener {
                if (request != requestId) return@addOnSuccessListener
                val myReady = checkMy.isSuccessful && checkMy.result == true
                val enReady = checkEn.isSuccessful && checkEn.result == true
                val downloads = mutableListOf<com.google.android.gms.tasks.Task<Void>>()
                val conditions = DownloadConditions.Builder().build()
                if (!myReady) downloads.add(manager.download(burmese, conditions))
                if (!enReady) downloads.add(manager.download(english, conditions))

                if (downloads.isEmpty()) {
                    modelsReady = true
                    activateLanguage(isMyanmar, request, onStatusChanged)
                    return@addOnSuccessListener
                }

                val missing = when {
                    !myReady && !enReady -> "မြန်မာနှင့် English"
                    !myReady -> "မြန်မာ"
                    else -> "English"
                }
                onStatusChanged("$missing လက်ရေးမော်ဒယ် ဒေါင်းလုဒ်ဆွဲနေပါသည်...\nပြီးဆုံးမှသာ ရေးသားနိုင်ပါမည်", false)
                Tasks.whenAllComplete(downloads)
                    .addOnSuccessListener { completed ->
                        if (request != requestId) return@addOnSuccessListener
                        val allDownloaded = completed.all { it.isSuccessful }
                        if (!allDownloaded) {
                            val error = completed.firstOrNull { !it.isSuccessful }?.exception
                            if (error != null) ErrorDiagnosticLogger.logSilent("Dual handwriting model download failed", error)
                            isModelReady = false
                            modelsReady = false
                            onStatusChanged("ဒေါင်းလုဒ် မအောင်မြင်ပါ၊ အင်တာနက်စစ်ပြီး ထပ်စမ်းပါ", false)
                            return@addOnSuccessListener
                        }
                        modelsReady = true
                        activateLanguage(isMyanmar, request, onStatusChanged)
                    }
            }
            .addOnFailureListener { error ->
                if (request != requestId) return@addOnFailureListener
                ErrorDiagnosticLogger.logSilent("Dual handwriting model check failed", error)
                isModelReady = false
                onStatusChanged("မော်ဒယ် စစ်ဆေး၍မရပါ၊ ထပ်မံကြိုးစားပါ", false)
            }
    }

    fun checkAndPrepareModel(languageTag: String, onStatusChanged: (String, Boolean) -> Unit) {
        val request = ++requestId
        val normalizedTag = when (languageTag.lowercase()) {
            "my", "my-mm" -> "my"
            "en", "en-us" -> "en-US"
            else -> languageTag
        }
        onStatusChanged("⏳ လက်ရေးမော်ဒယ် စစ်ဆေးနေသည်...", false)
        val identifier = try {
            DigitalInkRecognitionModelIdentifier.fromLanguageTag(normalizedTag)
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Handwriting model identifier error: $normalizedTag", error)
            null
        }
        if (identifier == null) {
            isModelReady = false
            onStatusChanged("ဘာသာစကား မော်ဒယ် မတွေ့ပါ", false)
            return
        }
        val model = DigitalInkRecognitionModel.builder(identifier).build()
        val manager = RemoteModelManager.getInstance()
        manager.isModelDownloaded(model)
            .addOnSuccessListener { downloaded ->
                if (request != requestId) return@addOnSuccessListener
                if (downloaded) {
                    if (normalizedTag == "my") myModel = model else enModel = model
                    activateLanguage(normalizedTag == "my", request, onStatusChanged)
                } else {
                    onStatusChanged("⬇️ $normalizedTag လက်ရေးမော်ဒယ် ဒေါင်းလုဒ်ဆွဲနေသည်...\nအင်တာနက် လိုအပ်ပါသည်", false)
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
                            onStatusChanged("⚠️ ဒေါင်းလုဒ် မအောင်မြင်ပါ — အင်တာနက် စစ်ဆေးပါ", false)
                        }
                }
            }
            .addOnFailureListener { error ->
                if (request != requestId) return@addOnFailureListener
                ErrorDiagnosticLogger.logSilent("Handwriting model check failed: $normalizedTag", error)
                isModelReady = false
                onStatusChanged("မော်ဒယ် စစ်ဆေး၍မရပါ၊ ထပ်မံကြိုးစားပါ", false)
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
            onStatusChanged("လက်ရေးမော်ဒယ် မတွေ့ပါ၊ ပြန်စစ်ဆေးပါ", false)
            return
        }
        try {
            recognizer?.close()
            recognizer = DigitalInkRecognition.getClient(
                DigitalInkRecognizerOptions.builder(model).build()
            )
            isModelReady = true
            onStatusChanged(if (isMyanmar) "မြန်မာ လက်ရေးရေးနိုင်ပါပြီ" else "English လက်ရေးရေးနိုင်ပါပြီ", true)
        } catch (error: Exception) {
            isModelReady = false
            ErrorDiagnosticLogger.logSilent("ML Kit dual client init error", error)
            onStatusChanged("လက်ရေးစနစ် ဖွင့်၍မရပါ၊ ထပ်စမ်းပါ", false)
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
