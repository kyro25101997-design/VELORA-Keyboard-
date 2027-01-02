package com.velora.keyboard.prediction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaliPhrasePredictorTest {
    private val predictor = PaliPhrasePredictor(
        listOf(
            "ဗုဒ္ဓံ သရဏံ ဂစ္ဆာမိ",
            "ဓမ္မံ သရဏံ ဂစ္ဆာမိ",
            "သံဃံ သရဏံ ဂစ္ဆာမိ",
            "သာဓု သာဓု သာဓု"
        )
    )

    @Test
    fun predictsNextPaliWordFromKnownPhrase() {
        assertEquals(listOf("သရဏံ"), predictor.nextWords("ဗုဒ္ဓံ", 3))
    }

    @Test
    fun completesPaliPhrasePrefix() {
        assertTrue(predictor.complete("ဓမ္မံ သရ", 3).contains("ဓမ္မံ သရဏံ ဂစ္ဆာမိ"))
    }
}