package com.velora.keyboard.voice

/**
 * RMS-based VAD gate for 16 kHz mono PCM16 capture.
 * Leading silence is ignored until speech has been detected.
 */
internal class VoiceActivityDetector(
    private val sampleRate: Int = 16_000,
    private val silenceDurationMs: Long = 1_500L,
    private val speechThresholdRms: Double = 500.0
) {
    init {
        require(sampleRate > 0)
        require(silenceDurationMs > 0L)
        require(speechThresholdRms >= 0.0)
    }

    private var silenceMs = 0L
    var hasDetectedSpeech: Boolean = false
        private set

    fun shouldStop(rms: Double, sampleCount: Int): Boolean {
        if (sampleCount <= 0 || !rms.isFinite()) return false
        val blockDurationMs = (sampleCount.toLong() * 1_000L / sampleRate).coerceAtLeast(1L)
        if (rms >= speechThresholdRms) {
            hasDetectedSpeech = true
            silenceMs = 0L
            return false
        }
        if (!hasDetectedSpeech) return false
        silenceMs += blockDurationMs
        return silenceMs >= silenceDurationMs
    }
}
