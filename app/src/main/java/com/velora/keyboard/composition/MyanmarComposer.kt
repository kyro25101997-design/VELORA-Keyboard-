package com.velora.keyboard.composition

import android.view.inputmethod.InputConnection

object MyanmarComposer {

    private const val E_VOWEL = '\u1031'
    private const val RA_MEDIAL = '\u103C'
    private const val VIRAMA = '\u1039'
    private const val ASAT = '\u103A'
    private const val KINZI_NGA = '\u1004'

    private val activeBuffer = StringBuilder()
    private var expectingStackedConsonant = false

    private fun isConsonant(c: Char): Boolean {
        return c in '\u1000'..'\u1021' || c == '\u103F'
    }

    private fun isMedial(c: Char): Boolean {
        return c in '\u103B'..'\u103E'
    }

    private fun isVowelOrTone(c: Char): Boolean {
        return c in '\u102B'..'\u103A' && c != E_VOWEL && c != VIRAMA
    }

    private fun bufferHasConsonant(): Boolean {
        for (i in 0 until activeBuffer.length) {
            if (isConsonant(activeBuffer[i])) return true
        }
        return false
    }

    fun commitActiveSyllable(ic: InputConnection?) {
        if (activeBuffer.isEmpty()) {
            expectingStackedConsonant = false
            return
        }
        if (ic != null) ic.beginBatchEdit()
        try {
            commitActiveSyllableInternal(ic)
        } finally {
            if (ic != null) ic.endBatchEdit()
        }
    }

    // The caller already owns a batch edit while processing a single key.
    private fun commitActiveSyllableInternal(ic: InputConnection?) {
        if (activeBuffer.isNotEmpty()) {
            ic?.finishComposingText()
            activeBuffer.clear()
        }
        expectingStackedConsonant = false
    }

    fun reset() {
        activeBuffer.clear()
        expectingStackedConsonant = false
    }

    /** Ends the editor composing span and clears the in-memory syllable. */
    fun resetComposing(ic: InputConnection?) {
        if (activeBuffer.isNotEmpty()) runCatching { ic?.finishComposingText() }
        reset()
    }

    fun hasActiveSyllable(): Boolean = activeBuffer.isNotEmpty()

    // Keep the existing API for callers outside the cursor-move path.
    fun resetState() = reset()

    fun commitMyanmarText(ic: InputConnection?, input: String) {
        if (ic == null || input.isEmpty()) return
        ic.beginBatchEdit()
        try {
            commitMyanmarTextInternal(ic, input)
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun commitMyanmarTextInternal(ic: InputConnection, input: String) {

        if (input == "\u1004\u103A\u1039") {
            commitActiveSyllableInternal(ic)
            activeBuffer.append(input)
            expectingStackedConsonant = true
            ic.setComposingText(activeBuffer.toString(), 1)
            return
        }
        if (input.length > 1) {
            commitActiveSyllableInternal(ic)
            ic.commitText(input, 1)
            return
        }

        val ch = input[0]

        if (ch == VIRAMA) {
            if (bufferHasConsonant()) {
                activeBuffer.append(VIRAMA)
                expectingStackedConsonant = true
                ic.setComposingText(activeBuffer.toString(), 1)
            } else {
                commitActiveSyllableInternal(ic)
                ic.commitText(input, 1)
            }
            return
        }

        if (ch == E_VOWEL) {
            // Keep the E vowel in the current syllable. It is visually placed
            // before the consonant in Myanmar, but Unicode order is normalized
            // by normalizeSyllable() after every composing update.
            if (!activeBuffer.contains(E_VOWEL)) {
                activeBuffer.append(E_VOWEL)
                val normalized = normalizeSyllable(activeBuffer.toString())
                activeBuffer.clear()
                activeBuffer.append(normalized)
                ic.setComposingText(normalized, 1)
            }
            return
        }

        if (isConsonant(ch)) {
            if (expectingStackedConsonant) {
                expectingStackedConsonant = false
                activeBuffer.append(ch)
                val normalized = normalizeSyllable(activeBuffer.toString())
                activeBuffer.clear()
                activeBuffer.append(normalized)
                ic.setComposingText(normalized, 1)
            } else if (!bufferHasConsonant() && activeBuffer.isNotEmpty()) {
                activeBuffer.append(ch)
                val normalized = normalizeSyllable(activeBuffer.toString())
                activeBuffer.clear()
                activeBuffer.append(normalized)
                ic.setComposingText(normalized, 1)
            } else {
                commitActiveSyllableInternal(ic)
                activeBuffer.append(ch)
                ic.setComposingText(activeBuffer.toString(), 1)
            }
            return
        }

        if (isMedial(ch) || isVowelOrTone(ch)) {
            expectingStackedConsonant = false
            if (activeBuffer.isNotEmpty()) {
                activeBuffer.append(ch)
                val normalized = normalizeSyllable(activeBuffer.toString())
                activeBuffer.clear()
                activeBuffer.append(normalized)
                ic.setComposingText(normalized, 1)
            } else if (ch == RA_MEDIAL) {
                activeBuffer.append(RA_MEDIAL)
                ic.setComposingText(activeBuffer.toString(), 1)
            } else {
                ic.commitText(input, 1)
            }
            return
        }

        commitActiveSyllableInternal(ic)
        ic.commitText(input, 1)
    }

    /**
     * Normalize modifier order without building temporary lists/maps or sorting on
     * every keystroke. Each modifier group keeps the last typed member, matching
     * the previous slot-map behavior.
     */
    private fun normalizeSyllable(syllable: String): String {
        val result = StringBuilder(syllable.length)
        val modifierSlots = CharArray(11)
        val unknownModifiers = StringBuilder()

        var i = 0
        if (syllable.length >= 3 &&
            syllable[0] == KINZI_NGA &&
            syllable[1] == ASAT &&
            syllable[2] == VIRAMA
        ) {
            result.append(KINZI_NGA).append(ASAT).append(VIRAMA)
            i = 3
        }

        while (i < syllable.length) {
            val c = syllable[i]
            if (isConsonant(c) || c == VIRAMA) {
                result.append(c)
            } else {
                when (c) {
                    '\u103B', '\u103C' -> modifierSlots[0] = c
                    '\u103D' -> modifierSlots[1] = c
                    '\u103E' -> modifierSlots[2] = c
                    '\u1031' -> modifierSlots[3] = c
                    '\u102D', '\u102E', '\u1032' -> modifierSlots[4] = c
                    '\u102F', '\u1030' -> modifierSlots[5] = c
                    '\u102C', '\u102B' -> modifierSlots[6] = c
                    '\u1036' -> modifierSlots[7] = c
                    '\u103A' -> modifierSlots[8] = c
                    '\u1037' -> modifierSlots[9] = c
                    '\u1038' -> modifierSlots[10] = c
                    else -> if (unknownModifiers.indexOf(c) < 0) unknownModifiers.append(c)
                }
            }
            i++
        }

        for (modifier in modifierSlots) {
            if (modifier != '\u0000') result.append(modifier)
        }
        result.append(unknownModifiers)
        return result.toString()
    }

    fun smartDelete(ic: InputConnection?) {
        if (ic == null) return
        ic.beginBatchEdit()
        try {
            smartDeleteInternal(ic)
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun smartDeleteInternal(ic: InputConnection) {
        expectingStackedConsonant = false

        // Delete selected text before touching the composing buffer.
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            activeBuffer.clear()
            ic.commitText("", 1)
            return
        }

        if (activeBuffer.isNotEmpty()) {
            // The editor text at the current cursor is authoritative. Never
            // delete from a stale in-memory syllable after cursor movement.
            val composingText = activeBuffer.toString()
            val actualBefore = ic.getTextBeforeCursor(composingText.length, 0)?.toString()
            if (actualBefore == composingText) {
                val len = activeBuffer.length
                if (len >= 3 &&
                    activeBuffer[len - 1] == VIRAMA &&
                    activeBuffer[len - 2] == ASAT &&
                    activeBuffer[len - 3] == KINZI_NGA
                ) {
                    activeBuffer.delete(len - 3, len)
                } else if (len >= 2 &&
                    activeBuffer[len - 2] == VIRAMA &&
                    isConsonant(activeBuffer[len - 1])
                ) {
                    activeBuffer.delete(len - 2, len)
                } else {
                    activeBuffer.deleteCharAt(len - 1)
                }

                if (activeBuffer.isEmpty()) {
                    ic.setComposingText("", 1)
                    ic.finishComposingText()
                } else {
                    ic.setComposingText(activeBuffer.toString(), 1)
                }
                return
            }

            // Cursor no longer sits after this composing text.
            resetComposing(ic)
        }

        val before = ic.getTextBeforeCursor(6, 0)?.toString() ?: ""
        if (before.isEmpty()) {
            // Fallback for fields such as WebView and search boxes.
            ic.sendKeyEvent(android.view.KeyEvent(
                android.view.KeyEvent.ACTION_DOWN,
                android.view.KeyEvent.KEYCODE_DEL
            ))
            ic.sendKeyEvent(android.view.KeyEvent(
                android.view.KeyEvent.ACTION_UP,
                android.view.KeyEvent.KEYCODE_DEL
            ))
            return
        }

        val len = before.length
        if (len >= 2 &&
            Character.isLowSurrogate(before[len - 1]) &&
            Character.isHighSurrogate(before[len - 2])
        ) {
            ic.deleteSurroundingText(2, 0)
            return
        }
        if (len >= 3 &&
            before[len - 1] == VIRAMA &&
            before[len - 2] == ASAT &&
            before[len - 3] == KINZI_NGA
        ) {
            ic.deleteSurroundingText(3, 0)
            return
        }
        if (len >= 2 && before[len - 2] == VIRAMA && isConsonant(before[len - 1])) {
            ic.deleteSurroundingText(2, 0)
            return
        }
        ic.deleteSurroundingText(1, 0)
    }
}