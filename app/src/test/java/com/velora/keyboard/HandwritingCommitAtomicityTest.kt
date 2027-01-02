package com.velora.keyboard

import android.view.inputmethod.InputConnection
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class HandwritingCommitAtomicityTest {

    private enum class Trigger { CANDIDATE_TAP, SPACE, KEYBOARD_RETURN }

    @Test
    fun emptyPreview_isClearedInBatchWithoutFinishingComposingText() {
        val editor = FakeEditor()
        editor.inputConnection.setComposingText("မြန်မာ", 1)

        clearHandwritingPreviewAtomically(editor.inputConnection)

        assertEquals("", editor.text.toString())
        assertEquals(1, editor.batchBegins)
        assertEquals(1, editor.batchEnds)
        assertEquals(
            listOf("setComposingText:မြန်မာ", "beginBatchEdit", "setComposingText:", "endBatchEdit"),
            editor.operations
        )
        assertFalse(editor.finishedComposing)
    }

    @Test
    fun candidateTap_finalizesMatchingPreviewWithoutReapplyingIt() {
        assertHandwritingCandidateCommittedOnce(Trigger.CANDIDATE_TAP, "မြန်မာ")
    }

    @Test
    fun space_finalizesMatchingPreviewExactlyOnceBeforeSpace() {
        assertHandwritingCandidateCommittedOnce(Trigger.SPACE, "မြန်မာ ")
    }

    @Test
    fun keyboardReturn_finalizesMatchingPreviewExactlyOnce() {
        assertHandwritingCandidateCommittedOnce(Trigger.KEYBOARD_RETURN, "မြန်မာ")
    }

    @Test
    fun punctuationWithoutPreview_usesCommitTextAndPreservesExistingText() {
        val editor = FakeEditor()
        editor.text.append("ရှိပြီးသားစာ")
        
        val finalizedAsComposing = commitHandwritingCandidateAtomically(
            editor.inputConnection,
            "။",
            hasActiveComposingPreview = false,
            lastComposingPreviewText = ""
        )

        assertFalse(finalizedAsComposing)
        assertEquals("ရှိပြီးသားစာ။", editor.text.toString())
        assertEquals(0, editor.finalizedCandidates)
        assertFalse(editor.finishedComposing)
        assertEquals(
            listOf("beginBatchEdit", "commitText:။", "endBatchEdit"),
            editor.operations
        )
    }

    @Test
    fun editorRejectingPreview_fallsBackToCommitTextAndPreservesExistingText() {
        val editor = FakeEditor()
        editor.text.append("ရှိပြီးသားစာ")
        editor.acceptComposingText = false

        // Mirrors onPartialPreview: a rejected composing update must not mark a preview active.
        val hasActiveComposingPreview =
            editor.inputConnection.setComposingText("preview", 1)

        val finalizedAsComposing = commitHandwritingCandidateAtomically(
            editor.inputConnection,
            "၊",
            hasActiveComposingPreview,
            lastComposingPreviewText = ""
        )

        assertFalse(finalizedAsComposing)
        assertEquals("ရှိပြီးသားစာ၊", editor.text.toString())
        assertEquals(0, editor.finalizedCandidates)
        assertFalse(editor.finishedComposing)
        assertEquals(
            listOf("setComposingText:preview", "beginBatchEdit", "commitText:၊", "endBatchEdit"),
            editor.operations
        )
    }

    @Test
    fun rejectedCandidateReplacement_fallsBackToCommitText() {
        val editor = FakeEditor()
        val ic = editor.inputConnection
        assertTrue(ic.setComposingText("preview", 1))
        editor.acceptComposingText = false

        val finalizedAsComposing = commitHandwritingCandidateAtomically(
            ic,
            "မြန်မာ",
            hasActiveComposingPreview = true,
            lastComposingPreviewText = "preview"
        )

        assertFalse(finalizedAsComposing)
        assertEquals("မြန်မာ", editor.text.toString())
        assertEquals(0, editor.finalizedCandidates)
        assertFalse(editor.finishedComposing)
        assertTrue(editor.operations.contains("commitText:မြန်မာ"))
    }

    private fun assertHandwritingCandidateCommittedOnce(trigger: Trigger, expectedText: String) {
        val editor = FakeEditor()
        val ic = editor.inputConnection

        // Simulates onPartialPreview("မြန်မာ") after handwriting recognition.
        val hasActiveComposingPreview = ic.setComposingText("မြန်မာ", 1)
        assertTrue(hasActiveComposingPreview)
        var pendingCandidate = "မြန်မာ"
        var candidateCommitCallbacks = 0

        // Same one-shot guard used by IosHandwritingView: clear local state before callback.
        fun commitCurrentCandidateOnce() {
            val candidate = pendingCandidate
            if (candidate.isEmpty()) return
            pendingCandidate = ""
            candidateCommitCallbacks++
            commitHandwritingCandidateAtomically(ic, candidate, hasActiveComposingPreview, "မြန်မာ")
        }

        when (trigger) {
            Trigger.CANDIDATE_TAP -> commitCurrentCandidateOnce()
            Trigger.SPACE -> {
                commitCurrentCandidateOnce()
                ic.commitText(" ", 1)
            }
            Trigger.KEYBOARD_RETURN -> {
                // The view commits before forwarding -106; switchPanel then sees no candidate.
                commitCurrentCandidateOnce()
                commitCurrentCandidateOnce()
            }
        }

        assertEquals(expectedText, editor.text.toString())
        assertEquals("မြန်မာ must be finalized exactly once", 1, editor.finalizedCandidates)
        assertEquals("the view callback must run exactly once", 1, candidateCommitCallbacks)
        assertEquals(1, editor.batchBegins)
        assertEquals(1, editor.batchEnds)
        assertEquals(
            listOf(
                "setComposingText:မြန်မာ",
                "beginBatchEdit",
                "finishComposingText",
                "endBatchEdit"
            ) + if (trigger == Trigger.SPACE) listOf("commitText: ") else emptyList(),
            editor.operations
        )
        assertTrue("handwriting candidate must be finalized via finishComposingText", editor.finishedComposing)
        assertFalse("handwriting candidate must not use commitText when preview is active", editor.candidateUsedCommitText)
    }

    private class FakeEditor {
        val text = StringBuilder()
        val operations = mutableListOf<String>()
        var batchBegins = 0
        var batchEnds = 0
        var finalizedCandidates = 0
        var finishedComposing = false
        var candidateUsedCommitText = false
        var acceptComposingText = true
        private var composingStart = -1
        private var composingEnd = -1

        val inputConnection: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "beginBatchEdit" -> {
                    batchBegins++
                    operations += "beginBatchEdit"
                    true
                }
                "endBatchEdit" -> {
                    batchEnds++
                    operations += "endBatchEdit"
                    true
                }
                "setComposingText" -> {
                    val value = args?.get(0)?.toString().orEmpty()
                    operations += "setComposingText:$value"
                    if (!acceptComposingText) {
                        false
                    } else {
                        val start = if (composingStart >= 0) composingStart else text.length
                        val end = if (composingEnd >= start) composingEnd else text.length
                        text.replace(start, end, value)
                        composingStart = if (value.isEmpty()) -1 else start
                        composingEnd = if (value.isEmpty()) -1 else start + value.length
                        true
                    }
                }
                "commitText" -> {
                    val value = args?.get(0)?.toString().orEmpty()
                    operations += "commitText:$value"
                    if (value == "မြန်မာ") candidateUsedCommitText = true
                    if (composingStart >= 0 && composingEnd >= composingStart) {
                        text.replace(composingStart, composingEnd, value)
                        composingStart = -1
                        composingEnd = -1
                    } else {
                        text.append(value)
                    }
                    true
                }
                "finishComposingText" -> {
                    finishedComposing = true
                    operations += "finishComposingText"
                    if (composingStart >= 0 && composingEnd >= composingStart &&
                        text.substring(composingStart, composingEnd) == "မြန်မာ"
                    ) {
                        finalizedCandidates++
                    }
                    composingStart = -1
                    composingEnd = -1
                    true
                }
                "toString" -> "FakeHandwritingInputConnection"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> throw UnsupportedOperationException("Unexpected InputConnection call: ${method.name}")
            }
        } as InputConnection
    }
}
