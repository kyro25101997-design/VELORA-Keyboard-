package com.velora.keyboard

import com.velora.keyboard.model.KeyboardLayoutModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MyanmarLayoutValidationTest {
    @Test
    fun validMyanmarLayoutIsAccepted() {
        val layout = KeyboardLayoutModel(
            id = "my_mm_ios",
            language = "my_MM",
            displayName = "မြန်မာ",
            style = "ios",
            rows = listOf(listOf("က", "ခ", "ဂ"), listOf("ဃ", "င", "စ"))
        )
        assertEquals("my_MM", layout.language)
        assertFalse(layout.rows.flatten().isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyMyanmarRowsAreRejected() {
        KeyboardLayoutModel(
            id = "my_mm_ios",
            language = "my_MM",
            displayName = "မြန်မာ",
            style = "ios",
            rows = listOf(emptyList())
        )
    }
}
