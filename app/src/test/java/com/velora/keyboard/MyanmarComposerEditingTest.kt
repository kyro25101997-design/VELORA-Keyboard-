package com.velora.keyboard

import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import com.velora.keyboard.composition.MyanmarComposer
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MyanmarComposerEditingTest {

    @Test
    fun smartDelete_removesComposingModifierThenBase() {
        MyanmarComposer.resetState()
        val editor = FakeEditor()

        MyanmarComposer.commitMyanmarText(editor.connection, "\u1000")
        MyanmarComposer.commitMyanmarText(editor.connection, "\u1031")
        assertEquals("\u1000\u1031", editor.text.toString())

        MyanmarComposer.smartDelete(editor.connection)
        assertEquals("\u1000", editor.text.toString())
        assertTrue(MyanmarComposer.hasActiveSyllable())

        MyanmarComposer.smartDelete(editor.connection)
        assertEquals("", editor.text.toString())
        assertFalse(MyanmarComposer.hasActiveSyllable())
    }

    @Test
    fun resetComposing_afterExternalCursorMovePreventsStaleEdits() {
        MyanmarComposer.resetState()
        val editor = FakeEditor()

        MyanmarComposer.commitMyanmarText(editor.connection, "\u1000")
        editor.setSelection(0, 0)
        MyanmarComposer.resetComposing(editor.connection)

        assertFalse(MyanmarComposer.hasActiveSyllable())
        assertFalse(editor.isComposing)

        MyanmarComposer.commitMyanmarText(editor.connection, "\u1001")
        assertEquals("\u1001\u1000", editor.text.toString())
        MyanmarComposer.resetComposing(editor.connection)
    }

    @Test
    fun smartDelete_removesSelectedTextBeforeComposingBuffer() {
        MyanmarComposer.resetState()
        val editor = FakeEditor()

        MyanmarComposer.commitMyanmarText(editor.connection, "\u1000")
        editor.setSelection(0, 1)
        MyanmarComposer.smartDelete(editor.connection)

        assertEquals("", editor.text.toString())
        assertFalse(MyanmarComposer.hasActiveSyllable())
    }

    @Test
    fun smartDelete_removesStackedConsonantAsOneUnit() {
        MyanmarComposer.resetState()
        val editor = FakeEditor()

        MyanmarComposer.commitMyanmarText(editor.connection, "\u1000")
        MyanmarComposer.commitMyanmarText(editor.connection, "\u1039")
        MyanmarComposer.commitMyanmarText(editor.connection, "\u1000")
        assertEquals("\u1000\u1039\u1000", editor.text.toString())

        MyanmarComposer.smartDelete(editor.connection)
        assertEquals("\u1000", editor.text.toString())

        MyanmarComposer.smartDelete(editor.connection)
        assertEquals("", editor.text.toString())
    }

    @Test
    fun rapidMyanmarInput_doesNotDropCharactersAcrossSyllableFlushes() {
        MyanmarComposer.resetState()
        val editor = FakeEditor()
        val expected = buildString {
            repeat(250) {
                append("\u1000\u102F\u1001\u1030")
            }
        }

        repeat(250) {
            MyanmarComposer.commitMyanmarText(editor.connection, "\u1000")
            MyanmarComposer.commitMyanmarText(editor.connection, "\u102F")
            MyanmarComposer.commitMyanmarText(editor.connection, "\u1001")
            MyanmarComposer.commitMyanmarText(editor.connection, "\u1030")
        }
        MyanmarComposer.commitActiveSyllable(editor.connection)

        assertEquals(expected, editor.text.toString())
        MyanmarComposer.resetState()
    }

    private class FakeEditor {
        val text = StringBuilder()
        var cursor = 0
            private set
        private var selectionStart = 0
        private var selectionEnd = 0
        private var composingStart = -1
        private var composingEnd = -1
        val isComposing: Boolean get() = composingStart >= 0

        val connection: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "beginBatchEdit", "endBatchEdit" -> true
                "setComposingText" -> {
                    replaceSelectionOrComposing(args?.get(0)?.toString().orEmpty(), keepComposing = true)
                    true
                }
                "commitText" -> {
                    replaceSelectionOrComposing(args?.get(0)?.toString().orEmpty(), keepComposing = false)
                    true
                }
                "finishComposingText" -> {
                    composingStart = -1
                    composingEnd = -1
                    true
                }
                "getTextBeforeCursor" -> {
                    val length = (args?.get(0) as? Int ?: 0).coerceAtLeast(0)
                    text.substring((cursor - length).coerceAtLeast(0), cursor)
                }
                "getSelectedText" -> {
                    if (selectionStart == selectionEnd) null
                    else text.substring(
                        minOf(selectionStart, selectionEnd),
                        maxOf(selectionStart, selectionEnd)
                    )
                }
                "deleteSurroundingText" -> {
                    val before = (args?.get(0) as? Int ?: 0).coerceAtLeast(0)
                    val after = (args?.get(1) as? Int ?: 0).coerceAtLeast(0)
                    val start = (cursor - before).coerceAtLeast(0)
                    val end = (cursor + after).coerceAtMost(text.length)
                    text.delete(start, end)
                    cursor = start
                    selectionStart = cursor
                    selectionEnd = cursor
                    composingStart = -1
                    composingEnd = -1
                    true
                }
                "setSelection" -> {
                    setSelection(args?.get(0) as Int, args[1] as Int)
                    true
                }
                "sendKeyEvent" -> {
                    val event = args?.get(0) as? KeyEvent
                    if (event?.action == KeyEvent.ACTION_DOWN) {
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> setSelection((cursor - 1).coerceAtLeast(0), (cursor - 1).coerceAtLeast(0))
                            KeyEvent.KEYCODE_DPAD_RIGHT -> setSelection((cursor + 1).coerceAtMost(text.length), (cursor + 1).coerceAtMost(text.length))
                        }
                    }
                    true
                }
                "toString" -> "FakeEditorInputConnection"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.get(0)
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    java.lang.Float.TYPE -> 0f
                    java.lang.Double.TYPE -> 0.0
                    else -> null
                }
            }
        } as InputConnection

        fun setSelection(start: Int, end: Int) {
            selectionStart = start.coerceIn(0, text.length)
            selectionEnd = end.coerceIn(0, text.length)
            cursor = selectionEnd
            composingStart = -1
            composingEnd = -1
        }

        private fun replaceSelectionOrComposing(replacement: String, keepComposing: Boolean) {
            val start = if (composingStart >= 0) composingStart else minOf(selectionStart, selectionEnd)
            val end = if (composingEnd >= 0) composingEnd else maxOf(selectionStart, selectionEnd)
            text.replace(start, end, replacement)
            cursor = start + replacement.length
            selectionStart = cursor
            selectionEnd = cursor
            if (keepComposing) {
                composingStart = start
                composingEnd = cursor
            } else {
                composingStart = -1
                composingEnd = -1
            }
        }
    }
}
