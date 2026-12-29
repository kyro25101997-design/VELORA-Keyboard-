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
    fun myanmarLayout_containsAll33Consonants_withoutDuplicates() {
        val layout = readLayout("my_mm_ios.json")
        assertEquals("my_MM", layout.getString("locale"))

        val consonants = (0x1000..0x1020).map { it.toChar().toString() }.toSet()
        val keys = allKeyObjects(layout)
        val committed = keys.mapNotNull { key ->
            key.optString("commit").takeIf { it in consonants }
        }
        val duplicates = committed.groupingBy { it }.eachCount().filterValues { it > 1 }
        assertTrue("Duplicate Myanmar consonants: ${duplicates.keys}", duplicates.isEmpty())

        val available = (committed +
            keys.mapNotNull { key -> key.optString("shift").takeIf { it in consonants } } +
            keys.flatMap { key ->
                val popup = key.optJSONArray("popup") ?: return@flatMap emptyList()
                (0 until popup.length()).mapNotNull { index ->
                    popup.optString(index).takeIf { it in consonants }
                }
            }).toSet()
        val missing = consonants - available
        assertTrue("Missing Myanmar consonants: $missing", missing.isEmpty())
    }

    @Test
    fun englishAndSymbolsLayouts_parseSuccessfully() {
        assertEquals("en_US", readLayout("en_us_ios.json").getString("locale"))
        assertEquals("und", readLayout("symbols_ios.json").getString("locale"))
    }
}
