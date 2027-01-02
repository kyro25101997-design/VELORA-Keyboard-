package com.velora.keyboard.prediction

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class CustomDictionaryEntry(
    val key: String,
    val phrase: String,
    val language: String,
    val isShortcut: Boolean
)

/**
 * User-owned words and text shortcuts.
 *
 * Preferences are read only when the manager is created or changed. Typing-time
 * lookups use the in-memory ConcurrentHashMap and never perform disk I/O.
 */
class CustomDictionaryManager internal constructor(
    private val preferences: SharedPreferences,
    private val appContext: Context? = null
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE),
        context.applicationContext
    )

    private val entries = ConcurrentHashMap<String, CustomDictionaryEntry>()
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ENTRIES_KEY) reloadFromPreferences()
    }

    init {
        restoreLocalBackupIfPreferencesEmpty()
        reloadFromPreferences()
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
    }

    fun addCustomWord(word: String, language: String = inferLanguage(word)): Boolean {
        val clean = normalize(word)
        if (clean.isEmpty()) return false
        putEntry(CustomDictionaryEntry(clean, clean, normalizeLanguage(language), false))
        persist()
        return true
    }

    fun addShortcut(shortcut: String, phrase: String, language: String = inferLanguage(shortcut)): Boolean {
        val cleanKey = normalize(shortcut)
        val cleanPhrase = normalize(phrase)
        if (cleanKey.isEmpty() || cleanPhrase.isEmpty()) return false
        putEntry(CustomDictionaryEntry(cleanKey, cleanPhrase, normalizeLanguage(language), true))
        persist()
        return true
    }

    fun delete(key: String, language: String): Boolean {
        val cleanKey = normalize(key)
        val lang = normalizeLanguage(language)
        val removed = entries.remove(storageKey(cleanKey, lang)) != null
        if (removed) persist()
        return removed
    }

    fun listEntries(): List<CustomDictionaryEntry> =
        entries.values.sortedWith(compareBy<CustomDictionaryEntry>({ it.language }, { it.key.lowercase(Locale.ROOT) }))

    /**
     * Shortcuts are offered only on an exact shortcut match. Standalone custom
     * words are prefix matched. Myanmar mode includes both Myanmar and Pali.
     */
    fun match(prefix: String, isMyanmar: Boolean, limit: Int = 3): List<CustomDictionaryEntry> {
        if (limit <= 0) return emptyList()
        val cleanPrefix = normalize(prefix)
        if (cleanPrefix.isEmpty()) return emptyList()
        return entries.values.asSequence()
            .filter { if (isMyanmar) it.language != LANGUAGE_ENGLISH else it.language == LANGUAGE_ENGLISH }
            .filter { entry ->
                val ignoreCase = entry.language == LANGUAGE_ENGLISH
                if (entry.isShortcut) {
                    entry.key.equals(cleanPrefix, ignoreCase = ignoreCase)
                } else {
                    entry.key.startsWith(cleanPrefix, ignoreCase = ignoreCase)
                }
            }
            .sortedWith(
                compareBy<CustomDictionaryEntry> { if (it.isShortcut) 0 else 1 }
                    .thenBy { it.key.length }
                    .thenBy { it.key.lowercase(Locale.ROOT) }
            )
            .take(limit)
            .toList()
    }

    fun isCustomCandidate(prefix: String, candidate: String, isMyanmar: Boolean): Boolean {
        val cleanCandidate = normalize(candidate)
        if (cleanCandidate.isEmpty()) return false
        return match(prefix, isMyanmar, entries.size.coerceAtLeast(1)).any { entry ->
            if (entry.language == LANGUAGE_ENGLISH) {
                entry.phrase.equals(cleanCandidate, ignoreCase = true)
            } else {
                entry.phrase == cleanCandidate
            }
        }
    }

    fun exportJson(): String {
        val array = JSONArray()
        listEntries().forEach { entry ->
            array.put(
                JSONObject()
                    .put("key", entry.key)
                    .put("phrase", entry.phrase)
                    .put("language", entry.language)
                    .put("shortcut", entry.isShortcut)
            )
        }
        return JSONObject().put("version", 1).put("entries", array).toString()
    }

    /** Imports the current versioned format and legacy shortcut -> phrase JSON maps. */
    @Synchronized
    fun importJson(json: String): Int {
        val source = json.trim()
        if (source.isEmpty()) return 0
        var imported = 0
        try {
            if (source.startsWith("[")) {
                val array = JSONArray(source)
                for (index in 0 until array.length()) {
                    val entry = parseEntry(array.optJSONObject(index)) ?: continue
                    putEntry(entry)
                    imported++
                }
            } else {
                val root = JSONObject(source)
                val array = root.optJSONArray("entries")
                if (array != null) {
                    for (index in 0 until array.length()) {
                        val entry = parseEntry(array.optJSONObject(index)) ?: continue
                        putEntry(entry)
                        imported++
                    }
                } else {
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key == "version") continue
                        val phrase = root.optString(key, "")
                        val cleanKey = normalize(key)
                        val cleanPhrase = normalize(phrase)
                        if (cleanKey.isEmpty() || cleanPhrase.isEmpty()) continue
                        val language = inferLanguage(cleanKey)
                        putEntry(
                            CustomDictionaryEntry(
                                cleanKey,
                                cleanPhrase,
                                language,
                                !cleanKey.equals(cleanPhrase, ignoreCase = language == LANGUAGE_ENGLISH)
                            )
                        )
                        imported++
                    }
                }
            }
        } catch (_: Exception) {
            return 0
        }
        if (imported > 0) persist()
        return imported
    }

    fun close() {
        preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
    }

    private fun parseEntry(value: JSONObject?): CustomDictionaryEntry? {
        value ?: return null
        val key = normalize(value.optString("key"))
        val phrase = normalize(value.optString("phrase", key))
        if (key.isEmpty() || phrase.isEmpty()) return null
        val language = normalizeLanguage(value.optString("language", inferLanguage(key)))
        val shortcut = value.optBoolean(
            "shortcut",
            !key.equals(phrase, ignoreCase = language == LANGUAGE_ENGLISH)
        )
        return CustomDictionaryEntry(key, phrase, language, shortcut)
    }

    private fun putEntry(entry: CustomDictionaryEntry) {
        entries[storageKey(entry.key, entry.language)] = entry
    }

    private fun reloadFromPreferences() {
        val raw = preferences.getString(ENTRIES_KEY, null)
        val loaded = ConcurrentHashMap<String, CustomDictionaryEntry>()
        if (!raw.isNullOrBlank()) {
            try {
                val root = JSONObject(raw)
                val array = root.optJSONArray("entries")
                if (array != null) {
                    for (index in 0 until array.length()) {
                        val entry = parseEntry(array.optJSONObject(index)) ?: continue
                        loaded[storageKey(entry.key, entry.language)] = entry
                    }
                } else {
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (key == "version") continue
                        val phrase = normalize(root.optString(key, ""))
                        val cleanKey = normalize(key)
                        if (cleanKey.isEmpty() || phrase.isEmpty()) continue
                        val language = inferLanguage(cleanKey)
                        val entry = CustomDictionaryEntry(
                            cleanKey,
                            phrase,
                            language,
                            !cleanKey.equals(phrase, ignoreCase = language == LANGUAGE_ENGLISH)
                        )
                        loaded[storageKey(entry.key, entry.language)] = entry
                    }
                }
            } catch (_: Exception) {
                loaded.clear()
            }
        }
        entries.clear()
        entries.putAll(loaded)
    }

    private fun persist() {
        val array = JSONArray()
        listEntries().forEach { entry ->
            array.put(
                JSONObject()
                    .put("key", entry.key)
                    .put("phrase", entry.phrase)
                    .put("language", entry.language)
                    .put("shortcut", entry.isShortcut)
            )
        }
        val json = JSONObject().put("version", 1).put("entries", array).toString()
        preferences.edit().putString(ENTRIES_KEY, json).apply()
        val context = appContext ?: return
        backupExecutor.execute {
            try {
                writeLocalBackup(context, json)
            } catch (_: Exception) {
                // External backup is best-effort; SharedPreferences remains authoritative.
            }
        }
    }

    private fun restoreLocalBackupIfPreferencesEmpty() {
        if (appContext == null || preferences.all.isNotEmpty()) return
        val json = try { readLocalBackup(appContext) } catch (_: Exception) { null } ?: return
        importJson(json)
    }

    private fun readLocalBackup(context: Context): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?"
            return context.contentResolver.query(
                collection, arrayOf(MediaStore.MediaColumns._ID), selection,
                arrayOf(BACKUP_FILE_NAME, BACKUP_RELATIVE_PATH), null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) null else {
                    val uri = Uri.withAppendedPath(collection, cursor.getLong(0).toString())
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }
            }
        }
        @Suppress("DEPRECATION")
        val file = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            BACKUP_DIRECTORY_NAME + File.separator + BACKUP_FILE_NAME
        )
        return if (file.isFile) file.readText(Charsets.UTF_8) else null
    }

    private fun writeLocalBackup(context: Context, json: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?"
            val existing = resolver.query(
                collection, arrayOf(MediaStore.MediaColumns._ID), selection,
                arrayOf(BACKUP_FILE_NAME, BACKUP_RELATIVE_PATH), null
            )?.use { cursor ->
                if (cursor.moveToFirst()) Uri.withAppendedPath(collection, cursor.getLong(0).toString()) else null
            }
            val uri = existing ?: resolver.insert(collection, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_FILE_NAME)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, BACKUP_RELATIVE_PATH)
            }) ?: return
            resolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
        } else {
            @Suppress("DEPRECATION")
            val directory = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                BACKUP_DIRECTORY_NAME
            )
            if (!directory.exists() && !directory.mkdirs()) return
            File(directory, BACKUP_FILE_NAME).writeText(json, Charsets.UTF_8)
        }
    }

    private fun storageKey(key: String, language: String): String {
        val normalizedKey = if (language == LANGUAGE_ENGLISH) key.lowercase(Locale.ROOT) else key
        return "$language\u0000$normalizedKey"
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.replace("\u200B", "").trim(), Normalizer.Form.NFC)

    private fun normalizeLanguage(value: String): String = when (value.trim().lowercase(Locale.ROOT)) {
        "pi", "pali" -> LANGUAGE_PALI
        "en", "english" -> LANGUAGE_ENGLISH
        else -> LANGUAGE_MYANMAR
    }

    private fun inferLanguage(value: String): String =
        if (value.any { it in '\u1000'..'\u109F' || it in '\uA9E0'..'\uA9FF' || it in '\uAA60'..'\uAA7F' }) {
            LANGUAGE_MYANMAR
        } else {
            LANGUAGE_ENGLISH
        }

    companion object {
        const val PREFERENCES_NAME = "velora_custom_words"
        private const val ENTRIES_KEY = "entries_json"
        const val LANGUAGE_MYANMAR = "my"
        const val LANGUAGE_PALI = "pi"
        const val LANGUAGE_ENGLISH = "en"
        private const val BACKUP_DIRECTORY_NAME = "VELORA_Backup"
        private const val BACKUP_FILE_NAME = "velora_custom_words.json"
        private const val BACKUP_RELATIVE_PATH = "Download/VELORA_Backup/"
        private val backupExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "VeloraCustomWordsBackup").apply { isDaemon = true }
        }
    }
}
