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
            if (bufferHasConsonant()) {
                commitActiveSyllableInternal(ic)
            }
            if (!activeBuffer.contains(E_VOWEL)) {
                activeBuffer.append(E_VOWEL)
                ic.setComposingText(activeBuffer.toString(), 1)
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

    private fun normalizeSyllable(syllable: String): String {
        val basePart = StringBuilder()
        val rawModifiers = mutableListOf<Char>()

        var i = 0
        if (syllable.length >= 3 &&
            syllable[0] == KINZI_NGA &&
            syllable[1] == ASAT &&
            syllable[2] == VIRAMA
        ) {
            basePart.append(syllable.substring(0, 3))
            i = 3
        }

        while (i < syllable.length) {
            val c = syllable[i]
            if (isConsonant(c) || c == VIRAMA) {
                basePart.append(c)
            } else {
                rawModifiers.add(c)
            }
            i++
        }

        val slotMap = LinkedHashMap<Int, Char>()
        for (mod in rawModifiers) {
            slotMap[modifierSlotGroup(mod)] = mod
        }

        val sortedModifiers = slotMap.values.sortedBy { modifierPriority(it) }
        return basePart.toString() + sortedModifiers.joinToString("")
    }

    private fun modifierSlotGroup(c: Char): Int = when (c) {
        '\u103B', '\u103C' -> 1
        '\u103D' -> 2
        '\u103E' -> 3
        '\u1031' -> 4
        '\u102D', '\u102E', '\u1032' -> 5
        '\u102F', '\u1030' -> 6
        '\u102C', '\u102B' -> 7
        '\u1036' -> 8
        '\u103A' -> 9
        '\u1037' -> 10
        '\u1038' -> 11
        else -> c.code
    }

    private fun modifierPriority(c: Char): Int = when (c) {
        '\u103B' -> 10
        '\u103C' -> 11
        '\u103D' -> 12
        '\u103E' -> 13
        '\u1031' -> 20
        '\u102D' -> 30
        '\u102E' -> 31
        '\u1032' -> 32
        '\u102F' -> 40
        '\u1030' -> 41
        '\u102C' -> 50
        '\u102B' -> 51
        '\u1036' -> 60
        '\u103A' -> 70
        '\u1037' -> 80
        '\u1038' -> 90
        else -> 100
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