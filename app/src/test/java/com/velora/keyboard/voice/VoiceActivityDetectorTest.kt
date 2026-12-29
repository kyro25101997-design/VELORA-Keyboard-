package com.velora.keyboard.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceActivityDetectorTest {
    @Test
    fun leadingSilenceDoesNotStopBeforeSpeech() {
        val detector = VoiceActivityDetector()
        repeat(20) {
            assertFalse(detector.shouldStop(rms = 0.0, sampleCount = 2_048))
        }
        assertFalse(detector.hasDetectedSpeech)
    }

    @Test
    fun speechThenSilenceTriggersStopAfterThreshold() {
        val detector = VoiceActivityDetector(silenceDurationMs = 1_500L)
        assertFalse(detector.shouldStop(rms = 1_200.0, sampleCount = 2_048))
        repeat(10) {
            assertFalse(detector.shouldStop(rms = 100.0, sampleCount = 2_048))
        }
        assertTrue(detector.shouldStop(rms = 100.0, sampleCount = 2_048))
    }

    @Test
    fun renewedSpeechResetsSilenceTimer() {
        val detector = VoiceActivityDetector(silenceDurationMs = 1_500L)
        assertFalse(detector.shouldStop(rms = 1_000.0, sampleCount = 2_048))
        repeat(5) {
            assertFalse(detector.shouldStop(rms = 100.0, sampleCount = 2_048))
        }
        assertFalse(detector.shouldStop(rms = 1_000.0, sampleCount = 2_048))
        repeat(10) {
            assertFalse(detector.shouldStop(rms = 100.0, sampleCount = 2_048))
        }
        assertTrue(detector.shouldStop(rms = 100.0, sampleCount = 2_048))
    }
}
