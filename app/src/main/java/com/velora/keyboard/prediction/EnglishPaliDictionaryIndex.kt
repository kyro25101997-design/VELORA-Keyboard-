package com.velora.keyboard.prediction

import java.util.Locale

/** Small, curated English-to-Pali glossary. Values are Myanmar-script Pali forms. */
internal class EnglishPaliDictionaryIndex(lines: Iterable<String>) {
    private data class Entry(val english: String, val pali: String)

    private val entries = lines.mapNotNull { line ->
        val parts = line.split('\t', limit = 2)
        if (parts.size != 2) return@mapNotNull null
        val english = parts[0].trim().lowercase(Locale.ROOT)
        val pali = parts[1].trim()
        if (english.isBlank() || pali.isBlank()) null else Entry(english, pali)
    }.distinctBy { it.english to it.pali }.sortedBy { it.english }

    fun findPrefix(prefix: String, limit: Int = 3): List<String> {
        val key = prefix.trim().lowercase(Locale.ROOT)
        if (key.isBlank() || limit <= 0) return emptyList()
        return entries.asSequence()
            .filter { it.english.startsWith(key) }
            .map { it.pali }
            .distinct()
            .take(limit)
            .toList()
    }

    fun findExact(english: String): List<String> {
        val key = english.trim().lowercase(Locale.ROOT)
        if (key.isBlank()) return emptyList()
        return entries.asSequence().filter { it.english == key }.map { it.pali }.distinct().toList()
    }

    fun isTranslation(prefix: String, paliCandidate: String): Boolean =
        findPrefix(prefix, 32).any { it == paliCandidate }
}