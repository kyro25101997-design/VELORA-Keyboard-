package com.velora.keyboard.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceAccuracyMetricsTest {
    @Test fun identicalMyanmarTextHasZeroError() {
        val result = VoiceAccuracyMetrics.calculate("မြန်မာ စာ", "မြန်မာ စာ")
        assertEquals(0.0, result.cerPercent, 0.0)
        assertEquals(0.0, result.werPercent, 0.0)
    }

    @Test fun detectsCharacterAndWordEdits() {
        val result = VoiceAccuracyMetrics.calculate("မင်္ဂလာပါ ကိုကို", "မင်္ဂလာ ကိုကို")
        assertEquals(1, result.wordErrors)
        assertEquals(1, result.characterErrors)
        assertEquals(50.0, result.werPercent, 0.0)
    }

    @Test fun punctuationIsNotSilentlyRemoved() {
        val result = VoiceAccuracyMetrics.calculate("မင်္ဂလာပါ။", "မင်္ဂလာပါ")
        assertEquals(1, result.characterErrors)
        assertEquals(100.0, result.werPercent, 0.0)
    }

    @Test fun whitespaceIsStandardizedOnly() {
        val result = VoiceAccuracyMetrics.calculate("hello   world", "hello world")
        assertEquals(0.0, result.cerPercent, 0.0)
        assertEquals(0.0, result.werPercent, 0.0)
    }
}
