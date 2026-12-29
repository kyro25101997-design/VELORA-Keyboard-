package com.velora.keyboard.composition

import android.view.inputmethod.InputConnection
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger

object MyanmarComposer {
    private const val E_VOWEL = '\u1031'
    private const val RA_MEDIAL = '\u103C'
    private const val VIRAMA = '\u1039'
    private const val ASAT = '\u103A'
    private const val VISARGA = '\u1038'
    private const val KINZI_NGA = '\u1004'

    private val pendingPreBaseChars = StringBuilder()

    private fun isConsonant(c: Char): Boolean =
        c in '\u1000'..'\u1021' || c == '\u103F'

    private fun isDependentModifier(c: Char): Boolean = c in '\u102B'..'\u103E'

    fun resetState() {
        pendingPreBaseChars.clear()
    }

    fun commitMyanmarText(ic: InputConnection?, input: String) {
        try {
        if (ic == null || input.isEmpty()) return
        val ch = input[0]

        if ((ch == E_VOWEL || ch == RA_MEDIAL) && !canAttachToPreviousSyllable(ic)) {
            if (!pendingPreBaseChars.contains(ch)) {
                pendingPreBaseChars.append(ch)
                ic.commitText(input, 1)
            }
            return
        }

        if (pendingPreBaseChars.isNotEmpty() && isConsonant(ch)) {
            val pending = pendingPreBaseChars.toString()
            pendingPreBaseChars.clear()
            val before = ic.getTextBeforeCursor(pending.length + 1, 0)?.toString() ?: ""
            if (before.endsWith(pending)) {
                val combined = normalizeSyllable(input + pending)
                ic.beginBatchEdit()
                try {
                    ic.deleteSurroundingText(pending.length, 0)
                    ic.commitText(combined, 1)
                } finally {
                    ic.endBatchEdit()
                }
                return
            }
        }

        if (isDependentModifier(ch) || input.startsWith(VIRAMA)) {
            pendingPreBaseChars.clear()
            val before = ic.getTextBeforeCursor(16, 0)?.toString() ?: ""
            val syllableStart = findCurrentSyllableStart(before)
            if (syllableStart >= 0) {
                val rawSyllable = before.substring(syllableStart) + input
                val normalized = normalizeSyllable(rawSyllable)
                if (rawSyllable != normalized) {
                    val deleteCount = before.length - syllableStart
                    ic.beginBatchEdit()
                    try {
                        ic.deleteSurroundingText(deleteCount, 0)
                        ic.commitText(normalized, 1)
                    } finally {
                        ic.endBatchEdit()
                    }
                    return
                }
            }
        }

        pendingPreBaseChars.clear()
        ic.commitText(input, 1)
    
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logCandidate("MyanmarComposer reorder error", error)
            pendingPreBaseChars.clear()
        }
    }

    private fun canAttachToPreviousSyllable(ic: InputConnection): Boolean {
        val before = ic.getTextBeforeCursor(12, 0)?.toString() ?: return false
        if (before.isEmpty()) return false
        val trimmed = if (pendingPreBaseChars.isNotEmpty() && before.endsWith(pendingPreBaseChars.toString())) {
            before.dropLast(pendingPreBaseChars.length)
        } else before
        val start = findCurrentSyllableStart(trimmed)
        if (start < 0) return false
        val lastSyllable = trimmed.substring(start)
        return !lastSyllable.contains(ASAT) &&
            !lastSyllable.contains(VISARGA) &&
            !lastSyllable.contains(E_VOWEL)
    }

    private fun findCurrentSyllableStart(text: String): Int {
        if (text.isEmpty()) return -1
        var idx = text.length - 1
        while (idx >= 0 && isDependentModifier(text[idx])) idx--
        if (idx < 0 || !isConsonant(text[idx])) return -1
        var start = idx
        while (start >= 2 && text[start - 1] == VIRAMA && isConsonant(text[start - 2])) {
            start -= 2
        }
        if (start >= 3 && text[start - 1] == VIRAMA &&
            text[start - 2] == ASAT && text[start - 3] == KINZI_NGA
        ) start -= 3
        return start
    }

    private fun normalizeSyllable(syllable: String): String {
        val basePart = StringBuilder()
        val rawModifiers = mutableListOf<Char>()
        var i = 0
        if (syllable.length >= 3 && syllable[0] == KINZI_NGA &&
            syllable[1] == ASAT && syllable[2] == VIRAMA
        ) {
            basePart.append(syllable.substring(0, 3))
            i = 3
        }
        if (i < syllable.length && isConsonant(syllable[i])) {
            basePart.append(syllable[i++])
            while (i + 1 < syllable.length && syllable[i] == VIRAMA &&
                isConsonant(syllable[i + 1])
            ) {
                basePart.append(syllable[i]).append(syllable[i + 1])
                i += 2
            }
        }
        while (i < syllable.length) rawModifiers.add(syllable[i++])

        val slotMap = LinkedHashMap<Int, Char>()
        for (mod in rawModifiers) slotMap[modifierSlotGroup(mod)] = mod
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
        pendingPreBaseChars.clear()
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
            return
        }
        val before = ic.getTextBeforeCursor(6, 0)?.toString() ?: ""
        if (before.isEmpty()) {
            ic.deleteSurroundingText(1, 0)
            return
        }
        val len = before.length
        if (len >= 2 && Character.isLowSurrogate(before[len - 1]) &&
            Character.isHighSurrogate(before[len - 2])
        ) {
            ic.deleteSurroundingText(2, 0)
            return
        }
        if (len >= 3 && before[len - 1] == VIRAMA &&
            before[len - 2] == ASAT && before[len - 3] == KINZI_NGA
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
