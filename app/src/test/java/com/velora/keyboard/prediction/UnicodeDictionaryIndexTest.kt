package com.velora.keyboard.prediction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnicodeDictionaryIndexTest {
    @Test
    fun findsMyanmarPrefixCandidatesInStableOrder() {
        val index = UnicodeDictionaryIndex(listOf("ကျေးဇူး", "ကျေးဇူးတင်ပါတယ်", "ကောင်း", "ကျေးဇူး"))
        assertEquals(listOf("ကျေးဇူး", "ကျေးဇူးတင်ပါတယ်"), index.findPrefix("ကျေးဇူး", 5))
    }

    @Test
    fun normalizesCanonicalUnicodeBeforeLookup() {
        val index = UnicodeDictionaryIndex(listOf("မင်္ဂလာပါ"))
        assertTrue(index.findPrefix("မင်္ဂလာ", 5).contains("မင်္ဂလာပါ"))
    }

    @Test
    fun offersOneEditMyanmarSpellingCorrectionWithoutAutoChangingText() {
        val index = UnicodeDictionaryIndex(listOf("မင်္ဂလာပါ", "ကျေးဇူးတင်ပါတယ်"))
        assertEquals(listOf("မင်္ဂလာပါ"), index.findCorrections("မင်္ဂလာဘ", 1, 3))
    }
}