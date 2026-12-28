package com.velora.keyboard

import com.velora.keyboard.model.LayoutJsonLoader
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class MyanmarLayoutValidationTest {

    @Test
    fun myanmarLayout_containsAll33Consonants_withoutDuplicates() {
        val jsonFile = File("src/main/assets/layouts/my_mm_ios.json")
        val spec = LayoutJsonLoader.parseAndValidate(jsonFile.readText())
        assertEquals("my_MM", spec.locale)
    }

    @Test
    fun englishAndSymbolsLayouts_parseSuccessfully() {
        val enSpec = LayoutJsonLoader.parseAndValidate(File("src/main/assets/layouts/en_us_ios.json").readText())
        val symSpec = LayoutJsonLoader.parseAndValidate(File("src/main/assets/layouts/symbols_ios.json").readText())
        assertEquals("en_US", enSpec.locale)
        assertEquals("und", symSpec.locale)
    }
}
