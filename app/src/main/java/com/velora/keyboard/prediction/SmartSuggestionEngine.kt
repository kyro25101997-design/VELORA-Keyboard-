package com.velora.keyboard.prediction

import android.content.Context
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Offline multilingual prediction engine.
 *
 * Myanmar and Myanmar-script Pali use separate lexicons and are combined only
 * while Myanmar input is active. English remains independent, with optional
 * English-to-Pali equivalents and non-destructive spelling suggestions.
 */
class SmartSuggestionEngine(private val context: Context) {

    private val userPrefs = context.getSharedPreferences("velora_user_dict", Context.MODE_PRIVATE)
    private val customDictionaryManager = CustomDictionaryManager(context.applicationContext)
    private val userWordCounts = mutableMapOf<String, Int>()
    private val userBigramCounts = mutableMapOf<String, Int>()

    private val sqliteIndexDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SqliteDictionaryIndex(context.applicationContext)
    }
    private val sqliteIndex by sqliteIndexDelegate
    // Only the small core list is retained for explicit, completed-word spell checks.
    private val coreMyanmarDictionary by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        UnicodeDictionaryIndex(loadCoreMyanmarWords())
    }
    private val paliPhrasePredictor by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        // Full Pali headwords live in SQLite; retain only the small phrase corpus in memory.
        PaliPhrasePredictor(loadAssetLines("dict/pali_phrases.txt"))
    }
    private val englishDictionary by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        EnglishDictionaryIndex(loadAssetLines("dict/en_us_words.txt"))
    }
    private val englishPaliDictionary by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        EnglishPaliDictionaryIndex(loadAssetLines("dict/english_pali.tsv"))
    }

    private val defaultMyanmarStart = listOf("မင်္ဂလာပါ", "ဟုတ်ကဲ့", "ကျေးဇူးတင်ပါတယ်")
    private val defaultEnglishStart = listOf("Hello", "Thanks", "Okay")
    private val nextMyanmarWords = mapOf(
        "မင်္ဂလာပါ" to listOf("နေကောင်းလား", "ခင်ဗျာ", "ရှင့်"),
        "ဟုတ်ကဲ့" to listOf("ကျေးဇူးတင်ပါတယ်", "ရပါတယ်", "အဆင်ပြေပါတယ်"),
        "ကျေးဇူးတင်ပါတယ်" to listOf("ခင်ဗျာ", "ရှင့်", "နော်"),
        "နေကောင်းလား" to listOf("နေကောင်းပါတယ်", "ဘာလုပ်နေလဲ", "အဆင်ပြေလား")
    )
    private val nextEnglishWords = mapOf(
        "hello" to listOf("how", "there", "everyone"),
        "hi" to listOf("how", "there", "friend"),
        "how" to listOf("are", "is", "much"),
        "are" to listOf("you", "we", "they"),
        "thank" to listOf("you", "god", "heavens"),
        "thanks" to listOf("for", "a", "so"),
        "i" to listOf("am", "will", "have"),
        "good" to listOf("morning", "night", "luck"),
        "see" to listOf("you", "it", "what"),
        "let" to listOf("me", "us", "it")
    )

    init {
        loadUserDictionary()
        loadUserBigrams()
    }

    private fun loadAssetLines(path: String): List<String> = try {
        context.assets.open(path).bufferedReader(Charsets.UTF_8).use { reader ->
            reader.readLines().asSequence()
                .map { normalize(it) }
                .filter { it.isNotEmpty() }
                .distinct()
                .toList()
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** Keep only a bounded core lexicon in memory for explicit Myanmar spell checks. */
    private fun loadCoreMyanmarWords(): List<String> = try {
        context.assets.open("dict/my_mm_words.txt").bufferedReader(Charsets.UTF_8).use { reader ->
            reader.lineSequence()
                .map(::normalize)
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_CORE_MYANMAR_WORDS)
                .toList()
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun loadUserDictionary() {
        val raw = userPrefs.getString("learned_words_json", null) ?: return
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val word = keys.next()
                userWordCounts[word] = obj.optInt(word, 1).coerceAtLeast(1)
            }
        } catch (_: Exception) {
            userWordCounts.clear()
        }
    }

    private fun loadUserBigrams() {
        val raw = userPrefs.getString("learned_bigrams_json", null) ?: return
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val pair = keys.next()
                userBigramCounts[pair] = obj.optInt(pair, 1).coerceAtLeast(1)
            }
        } catch (_: Exception) {
            userBigramCounts.clear()
        }
    }

    private val learningSaveExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "Velora-Learning-Save").apply { isDaemon = true }
    }
    private var pendingLearningSave: ScheduledFuture<*>? = null

    /** Coalesce frequent commits and serialize learned data away from the key/UI thread. */
    private fun scheduleLearningSave() {
        pendingLearningSave?.cancel(false)
        pendingLearningSave = learningSaveExecutor.schedule(
            { persistLearningData() },
            750L,
            TimeUnit.MILLISECONDS
        )
    }

    private fun persistLearningData() {
        val words = synchronized(this) {
            userWordCounts.entries.sortedByDescending { it.value }.take(3000)
                .map { it.key to it.value }
        }
        val bigrams = synchronized(this) {
            userBigramCounts.entries.sortedByDescending { it.value }.take(5000)
                .map { it.key to it.value }
        }
        val wordsJson = JSONObject().apply { words.forEach { (word, count) -> put(word, count) } }
        val bigramsJson = JSONObject().apply { bigrams.forEach { (pair, count) -> put(pair, count) } }
        userPrefs.edit()
            .putString("learned_words_json", wordsJson.toString())
            .putString("learned_bigrams_json", bigramsJson.toString())
            .apply()
    }

    /** Learn the committed word and, when available, its preceding word pair. */
    @Synchronized
    fun learnWord(word: String, previousWord: String? = null) {
        val clean = normalize(word).trimEnd('။', '၊', '.', ',', '!', '?', ';', ':')
        if (clean.length < 2) return
        userWordCounts[clean] = (userWordCounts[clean] ?: 0) + 1
        val previous = previousWord?.let(::normalize)?.trimEnd('။', '၊', '.', ',', '!', '?', ';', ':')
        if (!previous.isNullOrBlank() && previous != clean) {
            val key = "$previous\u0001$clean"
            userBigramCounts[key] = (userBigramCounts[key] ?: 0) + 1
        }
        scheduleLearningSave()
    }

    /** Pre-copy/open the bundled SQLite dictionary; call from Dispatchers.IO. */
    fun warmUp() {
        sqliteIndex.warmUp()
    }

    /** Drop transient prefix results when Android reports memory pressure. */
    fun clearCache() {
        if (sqliteIndexDelegate.isInitialized()) sqliteIndex.clearCache()
    }

    /** Prefix predictions for the currently selected language. */
    @Synchronized
    fun getSuggestions(prefix: String, isMyanmar: Boolean, limit: Int = 3): List<String> {
        if (limit <= 0) return emptyList()
        val cleanPrefix = normalize(prefix)
        if (cleanPrefix.isBlank()) return if (isMyanmar) defaultMyanmarStart.take(limit) else defaultEnglishStart.take(limit)

        // Only the best `limit` learned words can reach the final candidate list.
        // Keep the same stable, descending-frequency order without sorting every match.
        val learned = topMatchingEntries(userWordCounts, limit) { word ->
            containsMyanmar(word) == isMyanmar &&
                word.startsWith(cleanPrefix, ignoreCase = !isMyanmar) &&
                !word.equals(cleanPrefix, ignoreCase = !isMyanmar)
        }.map { it.key }

        val combined = LinkedHashSet<String>()
        combined.addAll(customDictionaryManager.match(cleanPrefix, isMyanmar, limit).map { it.phrase })
        combined.addAll(learned)

        if (isMyanmar) {
            val myanmarMatches = sqliteIndex.findPrefix("my", cleanPrefix, limit)
                .filterNot { it == cleanPrefix }
            combined.addAll(myanmarMatches)

            val hasPaliMark = cleanPrefix.any { character ->
                character == '\u1039' || character in "\u100B\u100C\u100D\u100E\u100F\u1020"
            }
            if (hasPaliMark || myanmarMatches.size < limit) {
                combined.addAll(
                    sqliteIndex.findPrefix("pali", cleanPrefix, limit * 4)
                        .filterNot { it == cleanPrefix }
                )
            }
            combined.addAll(paliPhrasePredictor.complete(cleanPrefix, limit * 2))
        } else {
            // Pali equivalents are offered alongside normal English candidates.
            if (cleanPrefix.codePointCount(0, cleanPrefix.length) >= 3) {
                combined.addAll(englishPaliDictionary.findPrefix(cleanPrefix, limit))
            }
            combined.addAll(
                englishDictionary.findPrefix(cleanPrefix.lowercase(Locale.ROOT), maxOf(limit * 8, 24))
                    .filterNot { it.equals(cleanPrefix, ignoreCase = true) }
            )
            if (combined.size < limit) {
                combined.addAll(englishDictionary.findCorrections(cleanPrefix, 1, limit))
            }
        }

        val results = combined.take(limit)
        if (isMyanmar) return results
        return results.map { candidate ->
            if (englishPaliDictionary.isTranslation(cleanPrefix, candidate)) candidate
            else when {
                cleanPrefix.length >= 2 && cleanPrefix.all { it.isUpperCase() } -> candidate.uppercase(Locale.ROOT)
                cleanPrefix.firstOrNull()?.isUpperCase() == true ->
                    candidate.replaceFirstChar { it.titlecase(Locale.ROOT) }
                else -> candidate
            }
        }
    }

    /** Full-context prediction supports next-word and Pali phrase continuation. */
    @Synchronized
    fun getSuggestionsForText(textBeforeCursor: String, isMyanmar: Boolean, limit: Int = 3): List<String> {
        if (limit <= 0) return emptyList()
        if (textBeforeCursor.isBlank()) return if (isMyanmar) defaultMyanmarStart.take(limit) else defaultEnglishStart.take(limit)
        if (textBeforeCursor.lastOrNull()?.isWhitespace() == true) {
            val previous = extractCurrentWord(textBeforeCursor.trimEnd())
            if (previous.isBlank()) return if (isMyanmar) defaultMyanmarStart.take(limit) else defaultEnglishStart.take(limit)
            return getNextWordSuggestions(previous, isMyanmar, limit)
        }
        val prefix = extractCurrentWord(textBeforeCursor)
        return getSuggestions(prefix, isMyanmar, limit)
    }

    @Synchronized
    fun getNextWordSuggestions(previousWord: String, isMyanmar: Boolean, limit: Int = 3): List<String> {
        if (previousWord.isBlank() || limit <= 0) return emptyList()
        // Keep only the highest-frequency learned continuations; avoid allocating
        // substringBefore() for every bigram while scanning the map.
        val learned = topMatchingEntries(userBigramCounts, limit) { key ->
            val separator = key.indexOf('\u0001')
            separator == previousWord.length &&
                key.regionMatches(0, previousWord, 0, separator)
        }.map { entry ->
            entry.key.substring(entry.key.indexOf('\u0001') + 1)
        }
        val builtIn = if (isMyanmar) {
            paliPhrasePredictor.nextWords(previousWord, limit) + (nextMyanmarWords[previousWord] ?: emptyList())
        } else {
            nextEnglishWords[previousWord.lowercase(Locale.ROOT)] ?: listOf("the", "to", "and")
        }
        return (learned + builtIn).distinct().take(limit).ifEmpty {
            if (isMyanmar) defaultMyanmarStart.take(limit) else listOf("the", "to", "and").take(limit)
        }
    }

    /**
     * Returns at most [limit] matching entries ordered by descending frequency.
     * Equal-frequency entries retain the map's iteration order, matching stable sortedByDescending.
     */
    private inline fun topMatchingEntries(
        entries: Map<String, Int>,
        limit: Int,
        matches: (String) -> Boolean
    ): List<Map.Entry<String, Int>> {
        if (limit <= 0) return emptyList()
        val top = ArrayList<Map.Entry<String, Int>>(limit)
        for (entry in entries.entries) {
            if (!matches(entry.key)) continue
            var insertAt = 0
            while (insertAt < top.size && top[insertAt].value >= entry.value) {
                insertAt++
            }
            if (insertAt < limit) {
                top.add(insertAt, entry)
                if (top.size > limit) top.removeAt(top.lastIndex)
            }
        }
        return top
    }

    /** Explicit spell-check API for completed tokens; never silently rewrites user text. */
    @Synchronized
    fun getSpellingSuggestions(word: String, isMyanmar: Boolean, limit: Int = 3): List<String> {
        val clean = normalize(word)
        if (clean.length < 3 || limit <= 0) return emptyList()
        return if (isMyanmar) {
            coreMyanmarDictionary.findCorrections(clean, 1, limit)
        } else {
            englishDictionary.findCorrections(clean, 1, limit)
        }
    }

    /** Flush pending learning data and release the read-only SQLite connection. */
    fun close() {
        synchronized(this) {
            pendingLearningSave?.cancel(false)
            pendingLearningSave = null
        }
        try {
            learningSaveExecutor.execute { persistLearningData() }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            // The executor may already be shutting down; no further writes are scheduled.
        }
        learningSaveExecutor.shutdown()
        customDictionaryManager.close()
        if (sqliteIndexDelegate.isInitialized()) sqliteIndex.close()
    }

    fun isEnglishPaliTranslation(englishPrefix: String, paliCandidate: String): Boolean =
        englishPaliDictionary.isTranslation(englishPrefix, paliCandidate)

    fun isCustomCandidate(prefix: String, candidate: String, isMyanmar: Boolean): Boolean =
        customDictionaryManager.isCustomCandidate(prefix, candidate, isMyanmar)

    fun isSpellingCorrection(prefix: String, candidate: String, isMyanmar: Boolean): Boolean =
        getSpellingSuggestions(prefix, isMyanmar, 8).contains(candidate)

    fun extractCurrentWord(textBeforeCursor: String): String {
        if (textBeforeCursor.isEmpty()) return ""
        val sb = StringBuilder()
        for (i in textBeforeCursor.length - 1 downTo 0) {
            val ch = textBeforeCursor[i]
            if (
                ch.isWhitespace() ||
                ch == '\u104A' || ch == '\u104B' ||
                ch in ".,!?;:()[]{}<>/\\\""
            ) break
            sb.append(ch)
        }
        return sb.reverse().toString()
    }

    private fun containsMyanmar(text: String): Boolean =
        text.any { it in '\u1000'..'\u109F' || it in '\uA9E0'..'\uA9FF' || it in '\uAA60'..'\uAA7F' }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.trim().replace("\u200B", ""), Normalizer.Form.NFC)

    private companion object {
        const val MAX_CORE_MYANMAR_WORDS = 10_000
    }
}