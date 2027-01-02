package com.velora.keyboard.prediction

import android.content.Context
import org.json.JSONObject

class SmartSuggestionEngine(private val context: Context) {

    private val myanmarWords: List<String>
    private val paliWords: List<String>
    // Build the large index lazily on the background suggestion worker, not during IME startup.
    private val englishDictionary: EnglishDictionaryIndex by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        EnglishDictionaryIndex(loadAssetLines("dict/en_us_words.txt"))
    }

    private val userPrefs = context.getSharedPreferences("velora_user_dict", Context.MODE_PRIVATE)
    private val userWordCounts = mutableMapOf<String, Int>()

    init {
        myanmarWords = loadAssetLines("dict/my_mm_words.txt")
        paliWords = loadAssetLines("dict/pali_words.txt")
        loadUserDictionary()
    }

    private fun loadAssetLines(path: String): List<String> {
        return try {
            context.assets.open(path)
                .bufferedReader()
                .use { reader ->
                    reader.readLines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                }
        } catch (_: Exception) {
            emptyList()
        }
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

    private fun saveUserDictionary() {
        val obj = JSONObject()
        userWordCounts.entries
            .sortedByDescending { it.value }
            .take(1000)
            .forEach { (word, count) -> obj.put(word, count) }

        userPrefs.edit().putString("learned_words_json", obj.toString()).apply()
    }

    /**
     * Space သို့မဟုတ် Return ဖြင့် အဆုံးသတ်သော စကားလုံးကို အသုံးပြုမှုအကြိမ်ရေနှင့် မှတ်သားသည်။
     */
    fun learnWord(word: String) {
        val clean = word.trim()
        if (clean.length < 2) return
        userWordCounts[clean] = (userWordCounts[clean] ?: 0) + 1
        saveUserDictionary()
    }

    /**
     * Myanmar/Pali သို့မဟုတ် English အဘိဓာန်နှင့် User Learned Words ကို ပေါင်းစပ်ရှာဖွေသည်။
     */
    fun getSuggestions(prefix: String, isMyanmar: Boolean, limit: Int = 3): List<String> {
        if (limit <= 0) return emptyList()

        if (prefix.isBlank()) {
            return if (isMyanmar) {
                listOf("မင်္ဂလာပါ", "ဟုတ်ကဲ့", "ကျေးဇူးတင်ပါတယ်").take(limit)
            } else {
                listOf("Hello", "Thanks", "Okay").take(limit)
            }
        }

        val lowerPrefix = prefix.lowercase()
        val learnedMatches = userWordCounts.entries
            .filter { (word, _) ->
                val matchesLang = if (isMyanmar) containsMyanmar(word) else !containsMyanmar(word)
                matchesLang &&
                    word.lowercase().startsWith(lowerPrefix) &&
                    !word.equals(prefix, ignoreCase = true)
            }
            .sortedByDescending { it.value }
            .map { it.key }

        val basePool = if (isMyanmar) myanmarWords + paliWords else emptyList()
        val dictPrefixMatches = if (isMyanmar) {
            basePool.asSequence()
                .filter {
                    it.startsWith(prefix) && !it.equals(prefix, ignoreCase = true)
                }
                .sortedBy { it.length }
                .toList()
        } else {
            englishDictionary.findPrefix(lowerPrefix, maxOf(limit * 8, 24))
                .filterNot { it.equals(prefix, ignoreCase = true) }
        }

        val combined = LinkedHashSet<String>()
        combined.addAll(learnedMatches)
        combined.addAll(dictPrefixMatches)

        // Avoid a full dictionary scan on every keystroke. Myanmar keeps its
        // small substring fallback; English uses the indexed prefix results.
        if (isMyanmar && combined.size < limit) {
            basePool.asSequence()
                .filter {
                    it.contains(lowerPrefix) &&
                        !it.equals(prefix, ignoreCase = true)
                }
                .take(limit * 2)
                .forEach { combined.add(it) }
        }

        val results = combined.take(limit)
        return if (!isMyanmar && prefix.first().isUpperCase()) {
            results.map { it.replaceFirstChar { char -> char.uppercase() } }
        } else {
            results
        }
    }

    private fun containsMyanmar(text: String): Boolean {
        return text.any { it in '\u1000'..'\u109F' }
    }

    fun extractCurrentWord(textBeforeCursor: String): String {
        if (textBeforeCursor.isEmpty()) return ""
        val sb = StringBuilder()
        for (i in textBeforeCursor.length - 1 downTo 0) {
            val ch = textBeforeCursor[i]
            if (
                ch.isWhitespace() ||
                ch == '\u104A' ||
                ch == '\u104B' ||
                ch in '!'..'&' ||
                ch in '('..'/' ||
                ch in ':'..'@'
            ) {
                break
            }
            sb.append(ch)
        }
        return sb.reverse().toString()
    }
}
