package com.velora.keyboard.composition

import android.view.inputmethod.InputConnection

object MyanmarComposer {

    private const val E_VOWEL = '\u1031'      // ေ (သဝေထိုး)
    private const val VIRAMA = '\u1039'       // ္ (ပါဠိဆင့်)
    private const val ASAT = '\u103A'         // ် (အသတ်)
    private const val DOT_BELOW = '\u1037'    // ့ (အောက်မြစ်)
    private const val VISARGA = '\u1038'      // း (ဝစ္စပေါက်)
    private const val I_VOWEL = '\u102D'      // ိ
    private const val U_VOWEL = '\u102F'      // ု

    private fun isConsonant(ch: Char): Boolean = ch in '\u1000'..'\u1021'
    private fun isMedial(ch: Char): Boolean = ch in '\u103B'..'\u103E' // ျ ြ ွ ှ

    /**
     * စာလုံးအသစ် ရိုက်သွင်းလိုက်တိုင်း လက်ရှိစာသားရှေ့ပိုင်းကို စစ်ဆေးပြီး Unicode အစီအစဉ်တကျ ပြင်ဆင်ပေးသည်။
     */
    fun commitMyanmarText(ic: InputConnection, text: String) {
        if (text.isEmpty()) return

        // ၁။ သဝေထိုး (ေ) ကို ရှေ့ကရိုက်ထားပြီး ယခု ဗျည်း (သို့) ပင့်ရစ်ဆွဲထိုး ရိုက်လိုက်လျှင်
        val before = ic.getTextBeforeCursor(6, 0)?.toString().orEmpty()
        if (text.length == 1) {
            val ch = text[0]

            // Case A: ေ + ဗျည်း -> ဗျည်း + ေ
            if (isConsonant(ch) && before.endsWith(E_VOWEL)) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText("$ch$E_VOWEL", 1)
                return
            }

            // Case B: ဗျည်း + ေ + ပင့်ရစ်ဆွဲထိုး (ျ ြ ွ ှ) -> ဗျည်း + ပင့်ရစ်ဆွဲထိုး + ေ
            if (isMedial(ch) && before.length >= 2 && before.last() == E_VOWEL) {
                val base = before[before.length - 2]
                if (isConsonant(base)) {
                    ic.deleteSurroundingText(2, 0)
                    ic.commitText("$base$ch$E_VOWEL", 1)
                    return
                }
            }

            // Case C: ု ပြီးမှ ိ ရိုက်လျှင် -> ိ + ု (ို)
            if (ch == I_VOWEL && before.endsWith(U_VOWEL)) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText("$I_VOWEL$U_VOWEL", 1)
                return
            }

            // Case D: ် ပြီးမှ ့ ရိုက်လျှင် -> ့ + ် (ဥပမာ- ခန့်)
            if (ch == DOT_BELOW && before.endsWith(ASAT)) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText("$DOT_BELOW$ASAT", 1)
                return
            }

            // Case E: း ပြီးမှ ့ (သို့) ် ရိုက်မိလျှင် အစီအစဉ်ညှိခြင်း
            if ((ch == DOT_BELOW || ch == ASAT) && before.endsWith(VISARGA)) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText("$ch$VISARGA", 1)
                return
            }
        }

        // ၂။ ပါဠိဆင့် (ဥပမာ- က္က) ရိုက်လိုက်ချိန်တွင် ရှေ့၌ သဝေထိုး (ေ) ရှိနေပါက အနောက်သို့ ပို့ပေးခြင်း
        if (text.contains(VIRAMA) && before.endsWith(E_VOWEL)) {
            ic.deleteSurroundingText(1, 0)
            ic.commitText("$text$E_VOWEL", 1)
            return
        }

        // ပုံမှန်စာလုံးအတိုင်း ရိုက်သွင်းခြင်း
        ic.commitText(text, 1)
    }
    fun smartDelete(ic: InputConnection) {
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
            return
        }
        val before = ic.getTextBeforeCursor(8, 0)?.toString().orEmpty()
        if (before.isEmpty()) return
        val last = before.last()
        if (before.endsWith("င်္")) {
            ic.deleteSurroundingText(3, 0)
            return
        }
        if (before.length >= 2) {
            val previous = before[before.length - 2]
            if (previous == VIRAMA && isConsonant(last)) {
                ic.deleteSurroundingText(2, 0)
                return
            }
            if (Character.isLowSurrogate(last) && Character.isHighSurrogate(previous)) {
                ic.deleteSurroundingText(2, 0)
                return
            }
        }
        ic.deleteSurroundingText(1, 0)
    }
}
