package com.velora.keyboard.voice

/**
 * Reference-based ASR evaluation. Only whitespace is standardized; punctuation
 * and the transcript's actual characters are intentionally preserved.
 */
data class VoiceAccuracyResult(
    val cerPercent: Double,
    val werPercent: Double,
    val characterErrors: Int,
    val wordErrors: Int,
    val referenceCharacters: Int,
    val referenceWords: Int
)

object VoiceAccuracyMetrics {
    fun calculate(reference: String, hypothesis: String): VoiceAccuracyResult {
        val ref = normalizeWhitespace(reference)
        val hyp = normalizeWhitespace(hypothesis)
        require(ref.isNotEmpty()) { "Reference transcript is empty" }
        require(hyp.isNotEmpty()) { "Nara SAR transcript is empty" }

        val refChars = ref.codePoints().toArray()
        val hypChars = hyp.codePoints().toArray()
        val refWords = ref.split(' ').filter { it.isNotEmpty() }
        val hypWords = hyp.split(' ').filter { it.isNotEmpty() }
        val charErrors = editDistance(refChars, hypChars)
        val wordErrors = editDistance(refWords.toTypedArray(), hypWords.toTypedArray())

        return VoiceAccuracyResult(
            cerPercent = charErrors * 100.0 / refChars.size,
            werPercent = wordErrors * 100.0 / refWords.size,
            characterErrors = charErrors,
            wordErrors = wordErrors,
            referenceCharacters = refChars.size,
            referenceWords = refWords.size
        )
    }

    private fun normalizeWhitespace(value: String): String =
        value.trim().replace(Regex("\\s+"), " ")

    private fun editDistance(reference: IntArray, hypothesis: IntArray): Int {
        var previous = IntArray(hypothesis.size + 1) { it }
        var current = IntArray(hypothesis.size + 1)
        for (i in reference.indices) {
            current[0] = i + 1
            for (j in hypothesis.indices) {
                val substitution = previous[j] + if (reference[i] == hypothesis[j]) 0 else 1
                current[j + 1] = minOf(
                    previous[j + 1] + 1,
                    current[j] + 1,
                    substitution
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[hypothesis.size]
    }

    private fun editDistance(reference: Array<String>, hypothesis: Array<String>): Int {
        var previous = IntArray(hypothesis.size + 1) { it }
        var current = IntArray(hypothesis.size + 1)
        for (i in reference.indices) {
            current[0] = i + 1
            for (j in hypothesis.indices) {
                val substitution = previous[j] + if (reference[i] == hypothesis[j]) 0 else 1
                current[j + 1] = minOf(
                    previous[j + 1] + 1,
                    current[j] + 1,
                    substitution
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[hypothesis.size]
    }
}
