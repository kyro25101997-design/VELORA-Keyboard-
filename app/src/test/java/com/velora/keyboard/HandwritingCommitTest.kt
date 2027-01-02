package com.velora.keyboard

import android.view.inputmethod.InputConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class HandwritingCommitTest {

    @Test
    fun candidateTap_keepsLivePreviewAndFinalizesSelectedWordOnce() =
        assertSingleFinalizedWord("candidate tap")

    @Test
    fun space_keepsLivePreviewAndFinalizesSelectedWordOnce() =
        assertSingleFinalizedWord("Space")

    @Test
    fun keyboardReturn_keepsLivePreviewAndFinalizesSelectedWordOnce() =
        assertSingleFinalizedWord("keyboard return")

    private fun assertSingleFinalizedWord(trigger: String) {
        val calls = mutableListOf<String>()
        var composingText = ""
        val finalizedText = StringBuilder()

        val connection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "setComposingText" -> {
                    composingText = args?.get(0)?.toString().orEmpty()
                    calls += "compose:$composingText"
                    true
                }
                "finishComposingText" -> {
                    finalizedText.append(composingText)
                    composingText = ""
                    calls += "finish"
                    true
                }
                "commitText" -> {
                    calls += "commit:${args?.get(0)}"
                    true
                }
                "beginBatchEdit" -> {
                    calls += "begin"
                    true
                }
                "endBatchEdit" -> {
                    calls += "end"
                    true
                }
                else -> null
            }
        } as InputConnection

        // Live ML Kit preview is visible in the host app's Text Box.
        connection.setComposingText("မြန်မာ", 1)
        assertEquals("မြန်မာ", composingText)
        assertTrue("Live preview must not be finalized before selection", finalizedText.isEmpty())

        // Candidate tap, Space, and keyboard return all converge on onTextCommitted.
        commitHandwritingCandidateAtomically(connection, "မြန်မာ", hasActiveComposingPreview = true, lastComposingPreviewText = "မြန်မာ")

        assertEquals(
            "Expected the existing preview to be finalized without reapplying it for $trigger",
            listOf("compose:မြန်မာ", "begin", "finish", "end"),
            calls
        )
        assertEquals("မြန်မာ", finalizedText.toString())
        assertEquals("", composingText)
        assertEquals("Handwriting must never use commitText for $trigger", 0,
            calls.count { it.startsWith("commit:") })
        assertEquals("မြန်မာ must appear exactly once for $trigger", 1,
            Regex("မြန်မာ").findAll(finalizedText).count())
    }
}
