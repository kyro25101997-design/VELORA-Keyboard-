package com.velora.keyboard.prediction

import java.util.Locale
import kotlin.math.abs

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

    /** Conservative one-edit correction candidates for completed English tokens. */
    fun findCorrections(token: String, maxDistance: Int = 1, limit: Int = 3): List<String> {
        val normalized = token.trim().lowercase(Locale.ROOT)
        if (!WORD_PATTERN.matches(normalized) || normalized.length < 3 || limit <= 0) return emptyList()
        return sortedWords.asSequence()
            .filter { candidate ->
                candidate.firstOrNull() == normalized.first() &&
                    abs(candidate.length - normalized.length) <= maxDistance
            }
            .mapNotNull { candidate ->
                val distance = editDistanceAtMost(normalized, candidate, maxDistance)
                if (distance in 1..maxDistance) candidate to distance else null
            }
            .sortedWith(compareBy<Pair<String, Int>> { it.second }
                .thenBy { abs(it.first.length - normalized.length) }
                .thenBy { it.first })
            .take(limit)
            .map { it.first }
            .toList()
    }

    fun contains(word: String): Boolean = sortedWords.binarySearch(word.trim().lowercase(Locale.ROOT)) >= 0
    fun size(): Int = sortedWords.size

    private fun editDistanceAtMost(left: String, right: String, maxDistance: Int): Int {
        if (abs(left.length - right.length) > maxDistance) return maxDistance + 1
        var twoBack: IntArray? = null
        var previous = IntArray(right.length + 1) { it }
        var current = IntArray(right.length + 1)
        for (i in left.indices) {
            current[0] = i + 1
            for (j in right.indices) {
                val cost = if (left[i] == right[j]) 0 else 1
                var value = minOf(
                    previous[j + 1] + 1,
                    current[j] + 1,
                    previous[j] + cost
                )
                if (i > 0 && j > 0 && left[i] == right[j - 1] && left[i - 1] == right[j]) {
                    value = minOf(value, (twoBack?.get(j - 1) ?: Int.MAX_VALUE) + 1)
                }
                current[j + 1] = value
            }
            val oldPrevious = previous
            previous = current
            current = oldPrevious
            twoBack = oldPrevious.copyOf()
        }
        return previous[right.length]
    }

    private companion object {
        val WORD_PATTERN = Regex("[a-z]+(?:'[a-z]+)?")
    }
}