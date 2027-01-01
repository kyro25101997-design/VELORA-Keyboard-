package com.velora.keyboard

import android.view.inputmethod.InputConnection
import com.velora.keyboard.composition.MyanmarComposer
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test

class MyanmarComposerTest {

    @Test
    fun composer_reordersEVowelAfterConsonant() {
        MyanmarComposer.resetState()
        val buffer = StringBuilder()
        var composingStart = -1
        var composingEnd = -1
        var batchBegins = 0
        var batchEnds = 0

        val fakeIc = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "beginBatchEdit" -> { batchBegins++; true }
                "endBatchEdit" -> { batchEnds++; true }
                "setComposingText" -> {
                    val replacement = args?.get(0)?.toString().orEmpty()
                    val start = if (composingStart >= 0) composingStart else buffer.length
                    val end = if (composingEnd >= start) composingEnd else buffer.length
                    buffer.replace(start, end, replacement)
                    composingStart = start
                    composingEnd = start + replacement.length
                    true
                }
                "finishComposingText" -> {
                    composingStart = -1
                    composingEnd = -1
                    true
                }
                "commitText" -> {
                    val replacement = args?.get(0)?.toString().orEmpty()
                    if (composingStart >= 0 && composingEnd >= composingStart) {
                        buffer.replace(composingStart, composingEnd, replacement)
                        composingStart = -1
                        composingEnd = -1
                    } else {
                        buffer.append(replacement)
                    }
                    true
                }
                "deleteSurroundingText" -> {
                    val beforeLength = args?.get(0) as? Int ?: 0
                    val start = (buffer.length - beforeLength).coerceAtLeast(0)
                    buffer.delete(start, buffer.length)
                    composingStart = -1
                    composingEnd = -1
                    true
                }
                "getTextBeforeCursor" -> {
                    val length = args?.get(0) as? Int ?: 0
                    buffer.takeLast(length)
                }
                "toString" -> "FakeInputConnection"
                "hashCode" -> System.identityHashCode(buffer)
                "equals" -> false
                else -> throw UnsupportedOperationException("Unexpected InputConnection call: ${method.name}")
            }
        } as InputConnection

        // ေ အရင်ရိုက်ပြီး က ရိုက်ခြင်း -> ကေ ဖြစ်ရမည်
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1031")
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1000")
        assertEquals("\u1000\u1031", buffer.toString())

        // Starting a new consonant flushes the previous syllable inside the same batch.
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1001")
        assertEquals(3, batchBegins)
        assertEquals(3, batchEnds)

        // Regression: typing the consonant first and then ေ must keep one syllable.
        MyanmarComposer.resetState()
        buffer.clear()
        composingStart = -1
        composingEnd = -1
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1000")
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1031")
        assertEquals("\u1000\u1031", buffer.toString())
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1001")
        assertEquals("\u1000\u1031\u1001", buffer.toString())

        // Modifier normalization stays canonical even when marks arrive out of order.
        MyanmarComposer.resetState()
        buffer.clear()
        composingStart = -1
        composingEnd = -1
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1000")
        MyanmarComposer.commitMyanmarText(fakeIc, "\u103E")
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1031")
        MyanmarComposer.commitMyanmarText(fakeIc, "\u102F")
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1030")
        MyanmarComposer.commitMyanmarText(fakeIc, "\u103B")
        assertEquals("\u1000\u103B\u103E\u1031\u1030", buffer.toString())

        // Common real-world Myanmar sequences must remain intact across syllable flushes.
        fun assertSequence(keys: List<String>, expected: String) {
            MyanmarComposer.resetState()
            buffer.clear()
            composingStart = -1
            composingEnd = -1
            keys.forEach { MyanmarComposer.commitMyanmarText(fakeIc, it) }
            MyanmarComposer.commitActiveSyllable(fakeIc)
            assertEquals(expected, buffer.toString())
        }

        assertSequence(
            listOf("\u1021", "\u1000", "\u102F", "\u1014", "\u103A"),
            "\u1021\u1000\u102F\u1014\u103A"
        )
        assertSequence(
            listOf("\u1019", "\u103C", "\u1014", "\u103A", "\u1019", "\u102C", "\u1005", "\u102C"),
            "\u1019\u103C\u1014\u103A\u1019\u102C\u1005\u102C"
        )
        assertSequence(
            listOf("\u1010", "\u103D", "\u1031"),
            "\u1010\u103D\u1031"
        )
        assertSequence(
            listOf("\u1011", "\u102F", "\u103A", "\u1015", "\u1031", "\u1038", "\u1015", "\u102B"),
            "\u1011\u102F\u103A\u1015\u1031\u1038\u1015\u102B"
        )
        assertSequence(
            listOf("\u1015", "\u1031", "\u102C", "\u103A", "\u101C", "\u102C", "\u1038"),
            "\u1015\u1031\u102C\u103A\u101C\u102C\u1038"
        )

        // Standalone U+1030 and U+103E must be committed, never swallowed as state.
        assertSequence(listOf("\u1030"), "\u1030")
        assertSequence(listOf("\u103E"), "\u103E")

        MyanmarComposer.resetState()
    }
}
