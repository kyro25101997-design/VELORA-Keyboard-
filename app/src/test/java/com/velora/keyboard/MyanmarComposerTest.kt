package com.velora.keyboard

import android.view.View
import android.view.inputmethod.BaseInputConnection
import com.velora.keyboard.composition.MyanmarComposer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MyanmarComposerTest {

    @Test
    fun composer_reordersEVowelAfterConsonant() {
        val buffer = StringBuilder()
        val context = RuntimeEnvironment.getApplication()
        val fakeIc = object : BaseInputConnection(View(context), false) {
            private var composingStart = -1
            private var composingEnd = -1

            override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence {
                return buffer.takeLast(n)
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val replacement = text?.toString().orEmpty()
                val start = if (composingStart >= 0) composingStart else buffer.length
                val end = if (composingEnd >= start) composingEnd else buffer.length
                buffer.replace(start, end, replacement)
                composingStart = start
                composingEnd = start + replacement.length
                return true
            }

            override fun finishComposingText(): Boolean {
                composingStart = -1
                composingEnd = -1
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                val start = (buffer.length - beforeLength).coerceAtLeast(0)
                buffer.delete(start, buffer.length)
                composingStart = -1
                composingEnd = -1
                return true
            }

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val replacement = text?.toString().orEmpty()
                if (composingStart >= 0 && composingEnd >= composingStart) {
                    buffer.replace(composingStart, composingEnd, replacement)
                    composingStart = -1
                    composingEnd = -1
                } else {
                    buffer.append(replacement)
                }
                return true
            }
        }

        // ေ အရင်ရိုက်ပြီး က ရိုက်ခြင်း -> ကေ ဖြစ်ရမည်
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1031")
        MyanmarComposer.commitMyanmarText(fakeIc, "\u1000")
        assertEquals("\u1000\u1031", buffer.toString())
    }
}
