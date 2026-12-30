package com.velora.keyboard.prediction

import android.content.Context
import android.view.inputmethod.InputConnection
import java.util.Locale
import com.velora.keyboard.composition.MyanmarComposer

object MyanmarPredictionEngine {
    private const val PREFS_MY = "velora_user_words_my"
    private const val PREFS_EN = "velora_user_words_en"
    @Volatile private var isInitialized = false
    private val userWordsMy = LinkedHashMap<String, Int>()
    private val userWordsEn = LinkedHashMap<String, Int>()

    private val baseMyanmarDict = listOf(
        "မင်္ဂလာပါ", "မင်္ဂလာနံနက်ခင်းပါ", "မင်္ဂလာညချမ်းပါ", "မင်း", "မင်းတို့", "မင်းနဲ့",
        "ကျေးဇူးတင်ပါတယ်", "ကျေးဇူးအများကြီးတင်ပါတယ်", "ကျွန်တော်", "ကျွန်မ", "ကျွန်ုပ်",
        "ဟုတ်ကဲ့", "ဟုတ်ပါတယ်", "ဟုတ်လား", "မဟုတ်ပါဘူး", "မဟုတ်ဘူး",
        "နေကောင်းလား", "နေကောင်းပါတယ်", "ဘာလုပ်နေလဲ", "ဘယ်သွားမလို့လဲ", "ဘယ်မှာလဲ", "ဘယ်အချိန်လဲ",
        "အဆင်ပြေလား", "အဆင်ပြေပါတယ်", "အရမ်းကောင်းတယ်", "အရမ်းလှတယ်", "အရမ်းချစ်တယ်",
        "ခဏလေး", "ခဏစောင့်ပါ", "အခုပဲ", "အခုလာပြီ", "လာနေပြီ", "ရောက်ပြီ", "ပြန်ရောက်ပြီ",
        "စားပြီးပြီလား", "စားပြီးပါပြီ", "အိပ်တော့မယ်", "ချစ်တယ်", "သတိရတယ်", "ဂရုစိုက်နော်",
        "ပြည်ထောင်စု", "မြန်မာ", "မြန်မာနိုင်ငံ", "ရန်ကုန်", "မန္တလေး", "ပြင်ဦးလွင်", "နေပြည်တော်",
        "မလှသေးဘူး", "ပေါ်နေခြင်း", "အတည်ပြုပါတယ်", "ဆောင်ရွက်နေပါသည်"
    )

    private val nextWordMapMy = mapOf(
        "မင်္ဂလာပါ" to listOf("နေကောင်းလား", "ခင်ဗျာ", "ရှင့်"),
        "ဟုတ်ကဲ့" to listOf("ကျေးဇူးတင်ပါတယ်", "ရပါတယ်", "အဆင်ပြေပါတယ်"),
        "ကျေးဇူးတင်ပါတယ်" to listOf("ခင်ဗျာ", "ရှင့်", "နော်"),
        "နေကောင်းလား" to listOf("နေကောင်းပါတယ်", "ဘာလုပ်နေလဲ", "အဆင်ပြေလား")
    )

    private val baseEnglishDict = listOf(
        "the", "thank", "this", "that", "there", "their", "they", "thanks", "think", "thing", "time", "today", "tomorrow",
        "hello", "hi", "how", "have", "here", "help", "home", "hope", "happy", "good", "great", "going", "get", "give",
        "what", "when", "where", "which", "who", "why", "will", "with", "would", "want", "work", "well", "wait", "way",
        "you", "your", "yes", "yeah", "yesterday", "year", "are", "about", "after", "again", "all", "also", "always",
        "can", "could", "come", "call", "check", "confirm", "code", "please", "people", "phone", "place", "problem",
        "for", "from", "find", "fine", "first", "friend", "family", "love", "like", "look", "let", "later", "life",
        "make", "more", "most", "much", "morning", "message", "meeting", "money", "need", "now", "new", "nice", "night",
        "okay", "ok", "only", "open", "order", "other", "our", "out", "over", "send", "see", "some", "sorry", "sure",
        "just", "know", "keep", "kind", "back", "been", "before", "best", "better", "busy", "buy", "very", "video"
    )

    private val nextWordMapEn = mapOf(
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

    private val defaultStartMy = listOf("မင်္ဂလာပါ", "ကျေးဇူးတင်ပါတယ်", "ဟုတ်ကဲ့")
    private val defaultStartEn = listOf("I", "The", "Hello")

    @Synchronized
    fun init(context: Context) {
        if (isInitialized) return
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_MY, Context.MODE_PRIVATE).all.forEach { (word, count) ->
            if (count is Int && word.isNotBlank()) userWordsMy[word] = count
        }
        appCtx.getSharedPreferences(PREFS_EN, Context.MODE_PRIVATE).all.forEach { (word, count) ->
            if (count is Int && word.isNotBlank()) userWordsEn[word] = count
        }
        isInitialized = true
    }

    @Synchronized
    fun getSuggestions(context: Context, ic: InputConnection?, isMyanmar: Boolean): List<String> {
        val before = ic?.getTextBeforeCursor(48, 0)?.toString().orEmpty()
        return getSuggestionsForText(context, before, isMyanmar)
    }

    /** Dictionary-only entry point for background suggestion workers; InputConnection stays on the UI thread. */
    @Synchronized
    fun getSuggestionsForText(context: Context, before: String, isMyanmar: Boolean): List<String> {
        init(context)
        if (before.isBlank()) return if (isMyanmar) defaultStartMy else defaultStartEn
        return if (isMyanmar) getMyanmarSuggestions(before) else getEnglishSuggestions(before)
    }

    private fun getMyanmarSuggestions(before: String): List<String> {
        if (before.endsWith(" ")) {
            val previous = before.dropLast(1).trim().split(Regex("\\s+")).lastOrNull().orEmpty()
            return nextWordMapMy[previous] ?: defaultStartMy
        }
        val prefix = before.takeLastWhile { !it.isWhitespace() && it != '။' && it != '၊' && it != '.' }
        if (prefix.isEmpty()) return defaultStartMy
        val userMatches = userWordsMy.entries.asSequence()
            .filter { it.key.startsWith(prefix) && it.key != prefix }
            .sortedByDescending { it.value }.map { it.key }.toList()
        val dictionaryMatches = baseMyanmarDict.filter { it.startsWith(prefix) && it != prefix }
        return (userMatches + dictionaryMatches).distinct().take(3).ifEmpty { defaultStartMy }
    }

    private fun getEnglishSuggestions(before: String): List<String> {
        if (before.endsWith(" ")) {
            val previous = before.dropLast(1).trim().split(Regex("\\s+")).lastOrNull()
                ?.lowercase(Locale.ROOT).orEmpty()
            val next = nextWordMapEn[previous] ?: listOf("the", "to", "and")
            val wasSentenceStart = before.dropLast(1).isBlank() ||
                before.dropLast(1).lastOrNull() in listOf('.', '!', '?', '\n')
            return if (wasSentenceStart) next.map { it.replaceFirstChar { ch -> ch.titlecase(Locale.ROOT) } } else next
        }
        val rawPrefix = before.takeLastWhile { it.isLetter() || it == '\'' }
        if (rawPrefix.isEmpty()) return defaultStartEn
        val lowerPrefix = rawPrefix.lowercase(Locale.ROOT)
        val allCaps = rawPrefix.length >= 2 && rawPrefix.all { it.isUpperCase() }
        val capitalized = rawPrefix.first().isUpperCase()
        val userMatches = userWordsEn.entries.asSequence()
            .filter { it.key.startsWith(lowerPrefix) && it.key != lowerPrefix }
            .sortedByDescending { it.value }.map { it.key }.toList()
        val dictionaryMatches = baseEnglishDict.filter { it.startsWith(lowerPrefix) && it != lowerPrefix }
        val combined = (userMatches + dictionaryMatches).distinct().take(3)
        val candidates = combined.ifEmpty { listOf(lowerPrefix) }
        return candidates.map { word ->
            when {
                allCaps -> word.uppercase(Locale.ROOT)
                capitalized -> word.replaceFirstChar { it.titlecase(Locale.ROOT) }
                else -> word
            }
        }
    }

    fun commitSelectedSuggestion(
        context: Context,
        ic: InputConnection?,
        selectedWord: String,
        isMyanmar: Boolean = true
    ) {
        if (ic == null) return
        if (isMyanmar) MyanmarComposer.resetState()
        val before = ic.getTextBeforeCursor(48, 0)?.toString().orEmpty()
        val prefix = if (isMyanmar) {
            before.takeLastWhile { !it.isWhitespace() && it != '။' && it != '၊' && it != '.' }
        } else {
            before.takeLastWhile { it.isLetter() || it == '\'' }
        }
        ic.beginBatchEdit()
        try {
            if (prefix.isNotEmpty() && selectedWord.startsWith(prefix, ignoreCase = !isMyanmar)) {
                ic.deleteSurroundingText(prefix.length, 0)
            }
            ic.commitText("$selectedWord ", 1)
            ic.finishComposingText()
        } finally {
            ic.endBatchEdit()
        }
        learnWord(context, selectedWord, isMyanmar)
    }

    fun learnFromSpaceCommit(context: Context, ic: InputConnection?, isMyanmar: Boolean) {
        if (ic == null) return
        val before = ic.getTextBeforeCursor(48, 0)?.toString()?.trim().orEmpty()
        val lastWord = before.split(Regex("\\s+")).lastOrNull().orEmpty()
        if (isMyanmar && lastWord.length >= 2 && lastWord.any { it in '\u1000'..'\u1021' }) {
            learnWord(context, lastWord, true)
        } else if (!isMyanmar && lastWord.length >= 2 && lastWord.all { it.isLetter() || it == '\'' }) {
            learnWord(context, lastWord, false)
        }
    }

    @Synchronized
    private fun learnWord(context: Context, word: String, isMyanmar: Boolean) {
        init(context)
        val clean = if (isMyanmar) {
            word.trim().trimEnd('။', '၊', '.')
        } else {
            word.trim().trimEnd('.', ',', '!', '?', ';', ':').lowercase(Locale.ROOT)
        }
        if (clean.length < 2) return
        val map = if (isMyanmar) userWordsMy else userWordsEn
        val prefsName = if (isMyanmar) PREFS_MY else PREFS_EN
        val count = (map[clean] ?: 0) + 1
        map[clean] = count
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .edit().putInt(clean, count).apply()
    }
}
