package com.velora.keyboard.prediction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishDictionaryIndexTest {
    @Test
    fun prefixLookupIsCaseInsensitiveAndReturnsShortRelevantMatches() {
        val index = EnglishDictionaryIndex(listOf("Application", "apply", "Apple", "app", "APP", "banana"))
        assertEquals(listOf("app", "apple", "apply", "application"), index.findPrefix("APP", 10))
    }

    @Test
    fun apostropheSpellingsAreIncluded() {
        val index = EnglishDictionaryIndex(listOf("can't", "cant", "won't", "wont"))
        assertEquals(listOf("cant", "can't"), index.findPrefix("can", 10))
    }

    @Test
    fun invalidTokensAndDuplicatesAreFiltered() {
        val index = EnglishDictionaryIndex(listOf("color", "COLOR", "café", "word2", "word"))
        assertEquals(2, index.size())
        assertTrue(index.findPrefix("co", 10).contains("color"))
    }

    @Test
    fun oneEditSpellingCorrectionIsAvailable() {
        val index = EnglishDictionaryIndex(listOf("color", "colour", "collar", "banana"))
        assertTrue(index.findCorrections("colur", 1, 3).contains("color"))
    }

    @Test
    fun adjacentTranspositionIsOneSpellingError() {
        val index = EnglishDictionaryIndex(listOf("hello", "help", "world"))
        assertTrue(index.findCorrections("hlelo", 1, 3).contains("hello"))
    }

    @Test
    fun nonMatchingPrefixReturnsNoResults() {
        val index = EnglishDictionaryIndex(listOf("hello", "world"))
        assertTrue(index.findPrefix("xyz", 3).isEmpty())
    }
}
