package com.velora.keyboard.prediction

import java.text.Normalizer
import kotlin.math.abs

/** Unicode-safe sorted prefix index shared by Myanmar and Myanmar-script Pali lexicons. */
internal class UnicodeDictionaryIndex(words: Iterable<String>) {
    private val sortedWords: List<String> = words.asSequence()
        .map(::normalize)
        .filter { it.isNotEmpty() && it.codePointCount(0, it.length) <= 80 }
        .distinct()
        .sorted()
        .toList()

    fun findPrefix(prefix: String, limit: Int = 12): List<String> {
        val normalized = normalize(prefix)
        if (normalized.isBlank() || limit <= 0) return emptyList()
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
        return matches.sortedWith(compareBy<String> { it.codePointCount(0, it.length) }.thenBy { it })
            .take(limit)
    }

    /** Conservative one-edit spelling suggestions; called off the key-commit path. */
    fun findCorrections(token: String, maxDistance: Int = 1, limit: Int = 3): List<String> {
        val normalized = normalize(token)
        if (normalized.isBlank() || limit <= 0 || maxDistance <= 0) return emptyList()
        val targetLength = normalized.codePointCount(0, normalized.length)
        if (targetLength < 3) return emptyList()
        val first = normalized.codePointAt(0)
        return sortedWords.asSequence()
            .filter { candidate ->
                candidate.codePointAt(0) == first &&
                    abs(candidate.codePointCount(0, candidate.length) - targetLength) <= maxDistance
            }
            .mapNotNull { candidate ->
                val distance = editDistanceAtMost(normalized, candidate, maxDistance)
                if (distance in 1..maxDistance) candidate to distance else null
            }
            .sortedWith(compareBy<Pair<String, Int>> { it.second }
                .thenBy { abs(it.first.codePointCount(0, it.first.length) - targetLength) }
                .thenBy { it.first })
            .take(limit)
            .map { it.first }
            .toList()
    }

    fun contains(word: String): Boolean = sortedWords.binarySearch(normalize(word)) >= 0
    fun size(): Int = sortedWords.size

    private fun editDistanceAtMost(left: String, right: String, maxDistance: Int): Int {
        val a = left.codePoints().toArray()
        val b = right.codePoints().toArray()
        if (abs(a.size - b.size) > maxDistance) return maxDistance + 1
        var twoBack: IntArray? = null
        var previous = IntArray(b.size + 1) { it }
        var current = IntArray(b.size + 1)
        for (i in a.indices) {
            current[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                var value = minOf(
                    previous[j + 1] + 1,
                    current[j] + 1,
                    previous[j] + cost
                )
                if (i > 0 && j > 0 && a[i] == b[j - 1] && a[i - 1] == b[j]) {
                    value = minOf(value, (twoBack?.get(j - 1) ?: Int.MAX_VALUE) + 1)
                }
                current[j + 1] = value
            }
            val oldPrevious = previous
            previous = current
            current = oldPrevious
            twoBack = oldPrevious.copyOf()
        }
        return previous[b.size]
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.trim().replace("\u200B", ""), Normalizer.Form.NFC)
}