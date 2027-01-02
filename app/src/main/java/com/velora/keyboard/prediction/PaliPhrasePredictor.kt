package com.velora.keyboard.prediction

/** Offline phrase completion and next-token prediction for Myanmar-script Pali. */
internal class PaliPhrasePredictor(phrases: Iterable<String>) {
    private val phrases = phrases.asSequence()
        .map { it.trim().replace(Regex("\\s+"), " ") }
        .filter { it.contains(' ') }
        .distinct()
        .toList()

    fun complete(prefix: String, limit: Int = 3): List<String> {
        if (prefix.isBlank() || limit <= 0) return emptyList()
        return phrases.asSequence()
            .filter { it.startsWith(prefix) }
            .sortedBy { it.length }
            .take(limit)
            .toList()
    }

    fun nextWords(previousWord: String, limit: Int = 3): List<String> {
        if (previousWord.isBlank() || limit <= 0) return emptyList()
        val counts = LinkedHashMap<String, Int>()
        phrases.forEach { phrase ->
            val words = phrase.split(' ')
            for (index in 0 until words.lastIndex) {
                if (words[index] == previousWord) {
                    val next = words[index + 1]
                    counts[next] = (counts[next] ?: 0) + 1
                }
            }
        }
        return counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }
        ).take(limit).map { it.key }
    }

    fun hasNextWords(previousWord: String): Boolean = nextWords(previousWord, 1).isNotEmpty()
}