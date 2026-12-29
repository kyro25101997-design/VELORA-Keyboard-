package com.velora.keyboard.composition

object MyanmarTextSanitizer {
    fun sanitizeForPaste(rawText: String): String {
        if (rawText.isBlank() || !rawText.any { it in '\u1000'..'\u109F' }) return rawText
        var text = rawText
        if (isLikelyZawgyi(text)) text = convertBasicZawgyiToUnicode(text)
        return normalizeBrokenUnicode(text)
    }

    fun isLikelyZawgyi(text: String): Boolean {
        for (i in text.indices) {
            val c = text[i]
            if (c in '\u1060'..'\u1097' || c == '\u1033' || c == '\u1034' || c == '\u105A') return true
            if ((c == '\u1031' || c == '\u103C') &&
                i + 1 < text.length && text[i + 1] in '\u1000'..'\u1021'
            ) return true
        }
        return false
    }

    private fun convertBasicZawgyiToUnicode(input: String): String {
        val map = mapOf(
            '\u106A' to '\u1009', '\u106B' to '\u100A',
            '\u1090' to '\u101B', '\u108F' to '\u1014',
            '\u1094' to '\u1037', '\u1095' to '\u1037',
            '\u107E' to '\u103C', '\u107F' to '\u103C',
            '\u1080' to '\u103C', '\u1081' to '\u103C',
            '\u1082' to '\u103C', '\u1083' to '\u103C',
            '\u1084' to '\u103C', '\u1033' to '\u102F',
            '\u1034' to '\u1030'
        )
        val out = StringBuilder(input.length)
        input.forEach { ch ->
            when (ch) {
                '\u1039' -> out.append('\u103A')
                '\u103A' -> out.append('\u103B')
                '\u103B' -> out.append('\u103C')
                '\u103C' -> out.append('\u103D')
                '\u103D' -> out.append('\u103E')
                '\u1088' -> out.append("\u103E\u102F")
                '\u1089' -> out.append("\u103E\u1030")
                '\u108A' -> out.append("\u103D\u103E")
                '\u108B' -> out.append("\u103A\u102D")
                '\u108C' -> out.append("\u103A\u102E")
                '\u108D' -> out.append("\u103A\u1036")
                '\u108E' -> out.append("\u102D\u1036")
                else -> out.append(map[ch] ?: ch)
            }
        }
        return out.toString()
    }

    private fun normalizeBrokenUnicode(text: String): String {
        var fixed = text.replace(
            Regex("([\u1031\u103C]+)([\u1000-\u1021\u103F])([\u103B-\u103E]*)")
        ) { match ->
            val pre = match.groupValues[1]
            val consonant = match.groupValues[2]
            val medials = match.groupValues[3]
            val combined = (medials + pre.filter { it == '\u103C' }).toList().distinct().joinToString("")
            val eVowel = if (pre.contains('\u1031')) "\u1031" else ""
            consonant + combined + eVowel
        }
        fixed = fixed.replace(
            Regex("([\u1000-\u1021\u103F][\u103B-\u103E]*)([\u102B-\u1030\u1032\u1036-\u103A]+)(\u1031)")
        ) { match ->
            match.groupValues[1] + match.groupValues[3] + match.groupValues[2]
        }
        return fixed
    }
}