package com.velora.keyboard.prediction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishPaliDictionaryIndexTest {
    private val index = EnglishPaliDictionaryIndex(
        listOf("love\tမေတ္တာ", "loving-kindness\tမေတ္တာ", "wisdom\tပညာ", "buddha\tဗုဒ္ဓ")
    )

    @Test
    fun prefixLookupReturnsPaliEquivalent() {
        assertEquals(listOf("မေတ္တာ"), index.findPrefix("lov", 5))
    }

    @Test
    fun exactLookupAndCandidateRoutingAreCaseInsensitive() {
        assertEquals(listOf("ပညာ"), index.findExact("WISDOM"))
        assertTrue(index.isTranslation("Love", "မေတ္တာ"))
    }
}