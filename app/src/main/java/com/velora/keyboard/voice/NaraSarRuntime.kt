package com.velora.keyboard.voice

import android.content.Context

/**
 * Narrow process-local bridge between the voice panel and the service-owned Nara engine.
 * The active engine is registered by VeloraImeService for the lifetime of the IME.
 */
object NaraSarRuntime {
    @Volatile private var engine: NaraSarEngine? = null

    fun attach(engine: NaraSarEngine) { this.engine = engine }
    fun detach(engine: NaraSarEngine) {
        if (this.engine === engine) this.engine = null
    }
    fun isReady(context: Context): Boolean = engine?.isModelReady(context) == true
    fun isRecording(): Boolean = engine?.isRecordingNow() == true
    fun isBusy(): Boolean = engine?.isBusyForModelUpdate() == true
    fun transcribe(context: Context, pcm16k: ShortArray): String =
        checkNotNull(engine) { "Nara SAR Engine မချိတ်ဆက်ရသေးပါ" }.transcribePcm(context, pcm16k)
}
