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

    private fun duplicateValues(values: List<String>): Set<String> =
        values.groupingBy { it }.eachCount().filterValues { it > 1 }.keys

    @Test
    fun myanmarLayout_containsAll34ConsonantsAndPali_withoutDuplicates() {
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
        assertTrue(
            "Duplicate Myanmar consonants across layers: ${duplicateValues(primary)}",
            duplicateValues(primary).isEmpty()
        )
        assertEquals("Every consonant must appear exactly once", 34, primary.size)
        assertEquals("Missing Myanmar consonants", emptySet<String>(), consonants - primary.toSet())

        val expectedPali = setOf(
            "်", "္", "ျ", "ြ", "ိ", "ီ", "ု", "ူ", "ေ", "ဲ", "ါ", "ာ",
            "ံ", "့", "း", "ွ", "ှ", "င်္", "ဣ", "ဤ", "ဥ", "ဦ", "ဧ",
            "ဩ", "ဪ", "၌", "၍", "၎", "၎င်း", "၏", "ဿ", "ဋ္ဌ", "ဏ္ဍ", "၊", "။"
        )
        val allPrimaryValues = keys.flatMap { key ->
            listOfNotNull(
                key.optString("commit").takeIf { it.isNotEmpty() },
                key.optString("shift").takeIf { it.isNotEmpty() }
            )
        }
        val visibleValues = allPrimaryValues.toSet()

        val expectedSmallMarks = setOf(
            "ီ", "ဲ", "ှ", "င်္", "ွ", "ွှ", "ိ",
            "်", "့", "ြ", "ံ", "ု", "ူ"
        )
        assertTrue(
            "All 13 Myanmar mark keys must remain available",
            visibleValues.containsAll(expectedSmallMarks)
        )
        val fullStopKey = keys.single { it.optString("label") == "။" }
        assertEquals("Full-stop key keeps its original width", 1.35, fullStopKey.optDouble("weight"), 0.001)
        val shiftedLiteraryKey = keys.single { it.optString("shift") == "၎င်း" }
        assertEquals("၎င်း shifted key keeps standard key width", 1.0, shiftedLiteraryKey.optDouble("weight"), 0.001)

        assertTrue("Missing Pali/literary keys", visibleValues.containsAll(expectedPali))
        assertTrue(
            "Duplicate primary values across Normal/Shifted layers: ${duplicateValues(allPrimaryValues)}",
            duplicateValues(allPrimaryValues).isEmpty()
        )
        assertTrue("No empty key labels", keys.all { it.optString("label").isNotBlank() })

        val rows = layout.getJSONArray("rows")
        val expectedNormalCounts = listOf(10, 10, 9, 9)
        // No keys in these rows are hidden on Shift in the current layout.
        val expectedShiftedCounts = listOf(10, 10, 9, 9)
        for (rowIndex in 0..3) {
            val row = rows.getJSONArray(rowIndex)
            assertEquals("Normal row $rowIndex key count", expectedNormalCounts[rowIndex], row.length())
            val shiftedCount = (0 until row.length()).count { index ->
                !row.getJSONObject(index).optBoolean("hideWhenShifted", false)
            }
            assertEquals("Shifted row $rowIndex key count", expectedShiftedCounts[rowIndex], shiftedCount)
            for (keyIndex in 0 until row.length()) {
                val key = row.getJSONObject(keyIndex)
                val expectedWeight = when {
                    key.optString("label") == "။" -> 1.35
                    key.optInt("code") == -1 || key.optInt("code") == -5 -> 1.5
                    else -> 1.0
                }
                assertEquals("Row $rowIndex key $keyIndex weight", expectedWeight, key.optDouble("weight"), 0.001)
            }
        }
    }

    @Test
    fun englishAndSymbolsLayouts_haveNoDuplicateVisibleKeysAcrossPages() {
        val english = readLayout("en_us_ios.json")
        assertEquals("en_US", english.getString("locale"))
        val englishKeys = allKeyObjects(english)
            .filter { !it.optBoolean("isSpecial", false) && it.optInt("code") != 32 }
            .map { it.optString("label") }
        assertTrue("Duplicate English keys", duplicateValues(englishKeys).isEmpty())

        val symbols = readLayout("symbols_ios.json")
        assertEquals("und", symbols.getString("locale"))
        val rows = symbols.getJSONArray("rows")
        val page1 = mutableListOf<String>()
        val page2 = mutableListOf<String>()
        for (rowIndex in 0..2) {
            val row = rows.getJSONArray(rowIndex)
            for (keyIndex in 0 until row.length()) {
                val key = row.getJSONObject(keyIndex)
                if (key.optInt("code") == -4 || key.optInt("code") == -5) continue
                page1 += key.optString("label")
                key.optString("shift").takeIf { it.isNotEmpty() }?.let(page2::add)
            }
        }
        assertTrue("Duplicate symbols on Page 1", duplicateValues(page1).isEmpty())
        assertTrue("Duplicate symbols on Page 2", duplicateValues(page2).isEmpty())
        assertTrue("Page 1 / Page 2 overlap", page1.toSet().intersect(page2.toSet()).isEmpty())
        assertTrue("No empty symbols labels", allKeyObjects(symbols).all { it.optString("label").isNotBlank() })

        val myanmar = readLayout("my_mm_ios.json")
        val myanmarValues = allKeyObjects(myanmar)
            .filter { !it.optBoolean("isSpecial", false) && it.optInt("code") != 32 }
            .flatMap { key ->
                listOfNotNull(
                    key.optString("commit").takeIf { it.isNotEmpty() },
                    key.optString("shift").takeIf { it.isNotEmpty() }
                )
            }.toSet()
        val symbolsValues = page1.toSet() + page2.toSet()
        assertTrue("Myanmar / English key overlap", myanmarValues.intersect(englishKeys.toSet()).isEmpty())
        assertTrue("Myanmar / symbols key overlap", myanmarValues.intersect(symbolsValues).isEmpty())
        assertTrue("English / symbols key overlap", englishKeys.toSet().intersect(symbolsValues).isEmpty())
    }
}
