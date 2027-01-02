package com.velora.keyboard.prediction

import java.util.Locale

/**
 * Compact prefix-search index for the bundled English word list.
 * Words are normalized once and sorted once; lookups use binary search.
 */
internal class EnglishDictionaryIndex(words: List<String>) {
    private val sortedWords: List<String> = words.asSequence()
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { WORD_PATTERN.matches(it) }
        .distinct()
        .sorted()
        .toList()

    fun findPrefix(prefix: String, limit: Int = 12): List<String> {
        if (prefix.isBlank() || limit <= 0) return emptyList()
        val normalized = prefix.lowercase(Locale.ROOT)
        var low = 0
        var high = sortedWords.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (sortedWords[middle] < normalized) low = middle + 1 else high = middle
        }

        val matches = ArrayList<String>(minOf(limit * 4, 32))
        var index = low
        while (index < sortedWords.size) {
            val word = sortedWords[index]
            if (!word.startsWith(normalized)) break
            matches.add(word)
            index++
        }
        return matches.sortedWith(compareBy<String> { it.length }.thenBy { it }).take(limit)
    }

    fun size(): Int = sortedWords.size

    private companion object {
        val WORD_PATTERN = Regex("[a-z]+(?:'[a-z]+)?")
    }
}
