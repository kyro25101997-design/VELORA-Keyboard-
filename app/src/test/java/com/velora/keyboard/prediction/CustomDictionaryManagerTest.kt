package com.velora.keyboard.prediction

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArraySet

class CustomDictionaryManagerTest {
    private val preferences = MemorySharedPreferences()
    private val manager = CustomDictionaryManager(preferences)

    @After
    fun tearDown() {
        manager.close()
    }

    @Test
    fun matchesMyanmarCustomWordByPrefix() {
        assertTrue(manager.addCustomWord("ကျော်ဇေယျာ", "my"))
        assertEquals(
            listOf("ကျော်ဇေယျာ"),
            manager.match("ကျော်", isMyanmar = true).map { it.phrase }
        )
    }

    @Test
    fun matchesPaliEntriesInMyanmarLayoutOnly() {
        assertTrue(manager.addCustomWord("ဓမ္မ", "pi"))
        assertEquals(listOf("ဓမ္မ"), manager.match("ဓ", true).map { it.phrase })
        assertTrue(manager.match("ဓ", false).isEmpty())
    }

    @Test
    fun matchesEnglishCustomWordsCaseInsensitively() {
        assertTrue(manager.addCustomWord("VELORA", "en"))
        assertEquals(listOf("VELORA"), manager.match("ve", false).map { it.phrase })
    }

    @Test
    fun shortcutRequiresExactKeyAndExpandsToPhrase() {
        assertTrue(manager.addShortcut("gm", "Good morning", "en"))
        assertEquals(listOf("Good morning"), manager.match("gm", false).map { it.phrase })
        assertTrue(manager.match("g", false).isEmpty())
        assertTrue(manager.isCustomCandidate("gm", "Good morning", false))
    }

    @Test
    fun normalizesNfcAndRemovesZeroWidthSpace() {
        assertTrue(manager.addCustomWord("\u200Bé", "en"))
        assertEquals(listOf("é"), manager.match("e\u0301", false).map { it.phrase })
    }

    @Test
    fun exportsAndImportsEntriesWithoutLosingLanguageOrShortcutType() {
        manager.addCustomWord("ကျော်ဇေယျာ", "my")
        manager.addShortcut("gm", "Good morning", "en")
        val second = CustomDictionaryManager(MemorySharedPreferences())
        try {
            assertEquals(2, second.importJson(manager.exportJson()))
            assertEquals("Good morning", second.match("gm", false).single().phrase)
            assertEquals("ကျော်ဇေယျာ", second.match("ကျော်", true).single().phrase)
        } finally {
            second.close()
        }
    }

    @Test
    fun legacyJsonMapIsImported() {
        assertEquals(2, manager.importJson("""{"gm":"Good morning","VELORA":"VELORA"}"""))
        assertEquals("Good morning", manager.match("gm", false).single().phrase)
        assertEquals("VELORA", manager.match("ve", false).single().phrase)
    }
}

private class MemorySharedPreferences : SharedPreferences {
    private val values = LinkedHashMap<String, Any?>()
    private val listeners = CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): MutableMap<String, *> = synchronized(values) { values.toMutableMap() }
    override fun getString(key: String, defValue: String?): String? =
        synchronized(values) { values[key] as? String ?: defValue }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        synchronized(values) { (values[key] as? Set<String>)?.toMutableSet() ?: defValues?.toMutableSet() }
    override fun getInt(key: String, defValue: Int): Int =
        synchronized(values) { values[key] as? Int ?: defValue }
    override fun getLong(key: String, defValue: Long): Long =
        synchronized(values) { values[key] as? Long ?: defValue }
    override fun getFloat(key: String, defValue: Float): Float =
        synchronized(values) { values[key] as? Float ?: defValue }
    override fun getBoolean(key: String, defValue: Boolean): Boolean =
        synchronized(values) { values[key] as? Boolean ?: defValue }
    override fun contains(key: String): Boolean = synchronized(values) { values.containsKey(key) }
    override fun edit(): SharedPreferences.Editor = MemoryEditor()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.add(listener)
    }
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        listeners.remove(listener)
    }

    private inner class MemoryEditor : SharedPreferences.Editor {
        private val updates = LinkedHashMap<String, Any?>()
        private val removals = LinkedHashSet<String>()
        private var clearRequested = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = put(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
            put(key, values?.toMutableSet())
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = put(key, value)
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = put(key, value)
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = put(key, value)
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = put(key, value)
        override fun remove(key: String): SharedPreferences.Editor {
            updates.remove(key)
            removals.add(key)
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            clearRequested = true
            updates.clear()
            removals.clear()
            return this
        }
        override fun commit(): Boolean {
            val changed = LinkedHashSet<String>()
            synchronized(values) {
                if (clearRequested) {
                    changed.addAll(values.keys)
                    values.clear()
                }
                removals.forEach { if (values.remove(it) != null) changed.add(it) }
                updates.forEach { (key, value) ->
                    values[key] = value
                    changed.add(key)
                }
            }
            changed.forEach { key -> listeners.forEach { it.onSharedPreferenceChanged(this@MemorySharedPreferences, key) } }
            return true
        }
        override fun apply() {
            commit()
        }
        private fun put(key: String, value: Any?): SharedPreferences.Editor {
            removals.remove(key)
            updates[key] = value
            return this
        }
    }
}
