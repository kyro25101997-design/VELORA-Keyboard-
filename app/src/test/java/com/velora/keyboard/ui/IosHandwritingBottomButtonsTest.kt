package com.velora.keyboard.ui

import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputConnection
import com.velora.keyboard.commitHandwritingCandidateAtomically
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IosHandwritingBottomButtonsTest {

    private data class ButtonCase(val id: Int, val actionCode: Int, val suffix: String)

    private val bottomActions = listOf(
        ButtonCase(id = 1, actionCode = -106, suffix = ""),
        ButtonCase(id = 3, actionCode = 32, suffix = " "),
        ButtonCase(id = 5, actionCode = 10, suffix = "")
    )

    @Test
    fun myanmarCandidate_isCommittedOnce_forAllThreeBottomButtons() {
        bottomActions.forEach { action ->
            assertCandidateCommittedOnce("မြန်မာ", action)
        }
    }

    @Test
    fun englishCandidate_isCommittedOnce_forAllThreeBottomButtons() {
        bottomActions.forEach { action ->
            assertCandidateCommittedOnce("Hello", action)
        }
    }

    private fun assertCandidateCommittedOnce(word: String, action: ButtonCase) {
        val editor = FakeEditor()
        val view = IosHandwritingView(RuntimeEnvironment.getApplication())
        view.measure(
            View.MeasureSpec.makeMeasureSpec(420, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 420, view.measuredHeight)
        setPrivateField(view, "isModelReady", true)

        var hasActivePreview = false
        var lastPreviewText = ""
        var forwardedActions = 0
        view.onPartialPreview = { preview ->
            if (preview.isNotEmpty()) {
                hasActivePreview = editor.connection.setComposingText(preview, 1)
                lastPreviewText = if (hasActivePreview) preview else ""
            }
        }
        view.onTextCommitted = { selectedWord ->
            commitHandwritingCandidateAtomically(editor.connection, selectedWord, hasActivePreview, lastPreviewText)
            hasActivePreview = false
            lastPreviewText = ""
        }
        // Mirrors the IME service: the view only forwards the key; the service
        // finalizes the candidate once, then clears view state without an empty preview.
        view.onKeyAction = { code ->
            forwardedActions++
            assertEquals(action.actionCode, code)
            view.commitCurrentCandidateOnce()
            view.clearCanvas(notifyPreview = false)
            if (code == 32) editor.connection.commitText(" ", 1)
        }

        // Simulate the recognized result of drawing the requested word.
        setPrivateField(view, "currentComposingCandidate", word)
        view.onPartialPreview?.invoke(word)
        assertTrue("The composing preview should be active before tapping", hasActivePreview)

        val buttonRect = buttonRect(view, action.id)
        val x = buttonRect.centerX()
        val y = buttonRect.centerY()
        dispatchTouch(view, MotionEvent.ACTION_DOWN, x, y)
        dispatchTouch(view, MotionEvent.ACTION_UP, x, y)

        assertEquals("Button ${action.id} must forward exactly once", 1, forwardedActions)
        assertEquals("Candidate must be finalized exactly once for ${action.id}", 1, editor.finalizedWords)
        assertEquals(word + action.suffix, editor.text.toString())
        assertEquals(
            1,
            editor.operations.count { it == "finishComposingText" }
        )
        assertEquals(
            0,
            editor.operations.count { it == "commitText:$word" }
        )
        assertEquals(
            0,
            editor.operations.count { it == "setComposingText:" }
        )
    }

    private fun dispatchTouch(view: View, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(0L, 1L, action, x, y, 0)
        try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun buttonRect(view: IosHandwritingView, id: Int): RectF {
        val buttonsField = IosHandwritingView::class.java.getDeclaredField("bottomButtons")
        buttonsField.isAccessible = true
        val buttons = buttonsField.get(view) as List<*>
        val button = buttons.first { item ->
            val idField = item!!::class.java.getDeclaredField("id")
            idField.isAccessible = true
            idField.getInt(item) == id
        }!!
        val rectField = button::class.java.getDeclaredField("rect")
        rectField.isAccessible = true
        return rectField.get(button) as RectF
    }

    private fun setPrivateField(target: Any, name: String, value: Any) {
        val field = target::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(target, value)
    }

    private class FakeEditor {
        val text = StringBuilder()
        val operations = mutableListOf<String>()
        var finalizedWords = 0
        private var composingStart = -1
        private var composingEnd = -1

        val connection: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            when (method.name) {
                "beginBatchEdit", "endBatchEdit" -> {
                    operations += method.name
                    true
                }
                "setComposingText" -> {
                    val value = args?.get(0)?.toString().orEmpty()
                    operations += "setComposingText:$value"
                    val start = if (composingStart >= 0) composingStart else text.length
                    val end = if (composingEnd >= start) composingEnd else text.length
                    text.replace(start, end, value)
                    composingStart = if (value.isEmpty()) -1 else start
                    composingEnd = if (value.isEmpty()) -1 else start + value.length
                    true
                }
                "finishComposingText" -> {
                    operations += "finishComposingText"
                    if (composingStart >= 0 && composingEnd >= composingStart) {
                        finalizedWords++
                    }
                    composingStart = -1
                    composingEnd = -1
                    true
                }
                "commitText" -> {
                    val value = args?.get(0)?.toString().orEmpty()
                    operations += "commitText:$value"
                    if (composingStart >= 0 && composingEnd >= composingStart) {
                        text.replace(composingStart, composingEnd, value)
                        composingStart = -1
                        composingEnd = -1
                    } else {
                        text.append(value)
                    }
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
