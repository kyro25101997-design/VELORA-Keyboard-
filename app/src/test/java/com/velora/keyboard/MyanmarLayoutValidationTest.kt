package com.velora.keyboard

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MyanmarLayoutValidationTest {

    private fun readLayout(fileName: String): JSONObject {
        val file = File("src/main/assets/layouts/$fileName")
        return JSONObject(file.readText())
    }

    private fun allKeyObjects(layout: JSONObject): List<JSONObject> {
        val rows = layout.getJSONArray("rows")
        val keys = mutableListOf<JSONObject>()
        for (rowIndex in 0 until rows.length()) {
            val row = rows.getJSONArray(rowIndex)
            for (keyIndex in 0 until row.length()) {
                keys += row.getJSONObject(keyIndex)
            }
        }
        return keys
    }

    @Test
    fun myanmarLayout_containsAll34Consonants_withoutDuplicates() {
        val layout = readLayout("my_mm_ios.json")
        assertEquals("my_MM", layout.getString("locale"))

        val consonants = (0x1000..0x1021).map { it.toChar().toString() }.toSet()
        val keys = allKeyObjects(layout)
        val primary = keys.flatMap { key ->
            listOf(
                key.optString("commit").takeIf { it in consonants },
                key.optString("shift").takeIf { it in consonants }
            ).filterNotNull()
        }
        val duplicates = primary.groupingBy { it }.eachCount().filterValues { it > 1 }
        assertTrue("Duplicate Myanmar consonants across layers: ${duplicates.keys}", duplicates.isEmpty())
        assertEquals("Every consonant must appear exactly once", 34, primary.size)
        val missing = consonants - primary.toSet()
        assertTrue("Missing Myanmar consonants: $missing", missing.isEmpty())

        val expectedSpecial = setOf("ဋ္ဌ", "ဏ္ဍ", "၎င်း", "ဪ", "င်္")
        val visibleValues = keys.flatMap { key ->
            listOfNotNull(
                key.optString("commit").takeIf { it.isNotEmpty() },
                key.optString("shift").takeIf { it.isNotEmpty() }
            )
        }.toSet()
        assertTrue("Missing stacked/special forms", visibleValues.containsAll(expectedSpecial))
        assertTrue("No empty key labels", keys.all { it.optString("label").isNotBlank() })
    }

    @Test
    fun englishAndSymbolsLayouts_parseSuccessfully() {
        assertEquals("en_US", readLayout("en_us_ios.json").getString("locale"))
        assertEquals("und", readLayout("symbols_ios.json").getString("locale"))
    }
}
