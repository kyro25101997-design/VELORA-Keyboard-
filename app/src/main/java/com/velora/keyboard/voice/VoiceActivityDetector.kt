package com.velora.keyboard.voice

/**
 * RMS-based VAD gate for 16 kHz mono PCM16 capture.
 * An 8-second leading-silence timeout prevents idle microphones from being
 * transcribed; after speech begins, 2.5 seconds of silence ends the utterance.
 */
internal class VoiceActivityDetector(
    private val sampleRate: Int = 16_000,
    private val initialSpeechTimeoutMs: Long = 8_000L,
    private val silenceDurationMs: Long = 2_500L,
    private val speechThresholdRms: Double = 500.0,
    initialSpeechDetected: Boolean = false
) {
    init {
        require(sampleRate > 0)
        require(initialSpeechTimeoutMs > 0L)
        require(silenceDurationMs > 0L)
        require(speechThresholdRms >= 0.0)
    }

    private var leadingSilenceMs = 0L
    private var silenceMs = 0L
    var hasDetectedSpeech: Boolean = initialSpeechDetected
        private set

    fun shouldStop(rms: Double, sampleCount: Int): Boolean {
        if (sampleCount <= 0 || !rms.isFinite()) return false
        val blockDurationMs = (sampleCount.toLong() * 1_000L / sampleRate).coerceAtLeast(1L)
        if (rms >= speechThresholdRms) {
            hasDetectedSpeech = true
            silenceMs = 0L
            return false
        }
        if (!hasDetectedSpeech) {
            leadingSilenceMs += blockDurationMs
            return leadingSilenceMs >= initialSpeechTimeoutMs
        }
        silenceMs += blockDurationMs
        return silenceMs >= silenceDurationMs
    }
}
