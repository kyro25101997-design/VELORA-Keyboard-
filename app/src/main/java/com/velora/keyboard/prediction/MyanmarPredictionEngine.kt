package com.velora.keyboard.prediction

import android.content.Context
import android.view.inputmethod.InputConnection
import com.velora.keyboard.composition.MyanmarComposer

object MyanmarPredictionEngine {
    private const val PREFS_NAME = "velora_user_words"
    private var isInitialized = false
    private val userWordFreq = LinkedHashMap<String, Int>()

    private val baseDictionary = listOf(
        "မင်္ဂလာပါ", "မင်္ဂလာနံနက်ခင်းပါ", "မင်္ဂလာညချမ်းပါ", "မင်း", "မင်းတို့", "မင်းနဲ့",
        "ကျေးဇူးတင်ပါတယ်", "ကျေးဇူးအများကြီးတင်ပါတယ်", "ကျွန်တော်", "ကျွန်မ", "ကျွန်ုပ်",
        "ဟုတ်ကဲ့", "ဟုတ်ပါတယ်", "ဟုတ်လား", "မဟုတ်ပါဘူး", "မဟုတ်ဘူး",
        "နေကောင်းလား", "နေကောင်းပါတယ်", "ဘာလုပ်နေလဲ", "ဘယ်သွားမလို့လဲ", "ဘယ်မှာလဲ", "ဘယ်အချိန်လဲ",
        "အဆင်ပြေလား", "အဆင်ပြေပါတယ်", "အရမ်းကောင်းတယ်", "အရမ်းလှတယ်", "အရမ်းချစ်တယ်",
        "ခဏလေး", "ခဏစောင့်ပါ", "အခုပဲ", "အခုလာပြီ", "လာနေပြီ", "ရောက်ပြီ", "ပြန်ရောက်ပြီ",
        "စားပြီးပြီလား", "စားပြီးပါပြီ", "ထမင်းစားပြီးပြီလား", "အိပ်တော့မယ်", "အိပ်မက်လှလှမက်ပါစေ",
        "ချစ်တယ်", "သတိရတယ်", "လွမ်းတယ်", "ဂရုစိုက်နော်", "ကျန်းမာရေးဂရုစိုက်ပါ",
        "ပြည်ထောင်စု", "မြန်မာ", "မြန်မာနိုင်ငံ", "ရန်ကုန်", "မန္တလေး", "ပြင်ဦးလွင်", "နေပြည်တော်",
        "ဖုန်းဆက်လိုက်မယ်", "စာပို့လိုက်မယ်", "ငွေလွှဲလိုက်ပြီ", "ရရှိပါပြီ", "အတည်ပြုပါတယ်",
        "ပေါ်နေခြင်း", "ဆောင်ရွက်နေပါသည်", "ခေတ္တစောင့်ဆိုင်းပေးပါ", "အောင်မြင်ပါသည်"
    )
    private val nextWordMap = mapOf(
        "မင်္ဂလာပါ" to listOf("နေကောင်းလား", "ခင်ဗျာ", "ရှင့်"),
        "ဟုတ်ကဲ့" to listOf("ကျေးဇူးတင်ပါတယ်", "ရပါတယ်", "အဆင်ပြေပါတယ်"),
        "ကျေးဇူးတင်ပါတယ်" to listOf("ခင်ဗျာ", "ရှင့်", "နော်"),
        "နေကောင်းလား" to listOf("နေကောင်းပါတယ်", "ဘာလုပ်နေလဲ", "အဆင်ပြေလား"),
        "ဘယ်သွားမလို့လဲ" to listOf("အပြင်သွားမလို့", "အလုပ်သွားမလို့", "အိမ်ပြန်မလို့"),
        "စားပြီးပြီလား" to listOf("စားပြီးပါပြီ", "မစားရသေးဘူး", "အခုစားမလို့"),
        "ကျွန်တော်" to listOf("အခု", "သွားတော့မယ်", "မသိဘူး"),
        "ကျွန်မ" to listOf("အခု", "သွားတော့မယ်", "မသိဘူး")
    )
    private val defaultStartWords = listOf("မင်္ဂလာပါ", "ကျေးဇူးတင်ပါတယ်", "ဟုတ်ကဲ့")

    @Synchronized
    fun init(context: Context) {
        if (isInitialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.all.forEach { (word, count) ->
            if (count is Int && word.isNotBlank()) userWordFreq[word] = count
        }
        isInitialized = true
    }

    @Synchronized
    fun getSuggestions(context: Context, ic: InputConnection?, isMyanmar: Boolean): List<String> {
        init(context)
        if (!isMyanmar) return listOf("I", "The", "Hello")
        if (ic == null) return defaultStartWords
        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        if (before.isBlank()) return defaultStartWords
        if (before.endsWith(" ")) {
            val previous = before.trim().split(Regex("\\s+")).lastOrNull().orEmpty()
            return nextWordMap[previous] ?: defaultStartWords
        }
        val prefix = before.takeLastWhile { !it.isWhitespace() && it != '။' && it != '၊' && it != '.' }
        if (prefix.isEmpty()) return defaultStartWords
        val learned = userWordFreq.entries.asSequence()
            .filter { it.key.startsWith(prefix) && it.key != prefix }
            .sortedByDescending { it.value }.map { it.key }.toList()
        val dictionary = baseDictionary.filter { it.startsWith(prefix) && it != prefix }
        return (learned + dictionary).distinct().take(3).ifEmpty { defaultStartWords }
    }

    fun commitSelectedSuggestion(context: Context, ic: InputConnection?, selectedWord: String) {
        if (ic == null) return
        // Clear the active composing buffer before replacing its visible prefix.
        MyanmarComposer.resetState()

        val before = ic.getTextBeforeCursor(32, 0)?.toString() ?: ""
        val currentPrefix = before.takeLastWhile {
            !it.isWhitespace() && it != '။' && it != '၊' && it != '.'
        }

        ic.beginBatchEdit()
        try {
            if (currentPrefix.isNotEmpty() && selectedWord.startsWith(currentPrefix)) {
                ic.deleteSurroundingText(currentPrefix.length, 0)
            }
            ic.commitText("$selectedWord ", 1)
            ic.finishComposingText()
        } finally {
            ic.endBatchEdit()
        }

        learnWord(context, selectedWord)
    }

    fun learnFromSpaceCommit(context: Context, ic: InputConnection?) {
        if (ic == null) return
        val before = ic.getTextBeforeCursor(32, 0)?.toString()?.trim().orEmpty()
        val word = before.split(Regex("\\s+")).lastOrNull().orEmpty()
        if (word.length >= 2 && word.any { it in '\u1000'..'\u1021' }) learnWord(context, word)
    }

    @Synchronized
    private fun learnWord(context: Context, word: String) {
        init(context)
        val clean = word.trim().trimEnd('။', '၊', '.')
        if (clean.length < 2) return
        val count = (userWordFreq[clean] ?: 0) + 1
        userWordFreq[clean] = count
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(clean, count).apply()
    }
}