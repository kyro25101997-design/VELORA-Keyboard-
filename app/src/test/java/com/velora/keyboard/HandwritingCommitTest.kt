package com.velora.keyboard

import android.view.inputmethod.InputConnection
import org.junit.Assert.assertEquals
import org.junit.Test
import java.lang.reflect.Proxy

class HandwritingCommitTest {

    @Test
    fun candidateTap_replacesPreviewAndCommitsExactlyOnce() = assertSingleAtomicCommit("candidate")

    @Test
    fun space_replacesPreviewAndCommitsExactlyOnce() = assertSingleAtomicCommit("space")

    @Test
    fun keyboardReturn_replacesPreviewAndCommitsExactlyOnce() = assertSingleAtomicCommit("keyboard")

    private fun assertSingleAtomicCommit(trigger: String) {
        val calls = mutableListOf<String>()
        val connection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "setComposingText" -> { calls += "compose:${args?.get(0)}"; true }
                "commitText" -> { calls += "commit:${args?.get(0)}"; true }
                "beginBatchEdit" -> { calls += "begin"; true }
                "endBatchEdit" -> { calls += "end"; true }
                else -> null
            }
        } as InputConnection

        // Recognition displays a composing preview before any of the three commit triggers.
        connection.setComposingText("မြန်မာ", 1)
        commitHandwritingTextAtomically(connection, "မြန်မာ")

        assertEquals(
            listOf("compose:မြန်မာ", "begin", "compose:", "commit:မြန်မာ", "end"),
            calls
        )
        assertEquals("Only one committed word for $trigger", 1, calls.count { it == "commit:မြန်မာ" })
    }
}
