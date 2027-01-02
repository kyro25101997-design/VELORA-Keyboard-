package com.velora.keyboard.prediction

import android.app.ActivityManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.util.LruCache
import java.io.File
import java.io.IOException

/**
 * Read-only, disk-backed Myanmar/Pali prefix dictionary.
 * All database work must run off the IME main thread.
 */
internal class SqliteDictionaryIndex(context: Context) {
    private val appContext = context.applicationContext

    private val isLowRamDevice: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        manager.isLowRamDevice || memoryInfo.totalMem <= LOW_RAM_THRESHOLD_BYTES
    }

    private val cache by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        LruCache<String, List<String>>(if (isLowRamDevice) LOW_RAM_CACHE_ENTRIES else NORMAL_CACHE_ENTRIES)
    }

    private val databaseDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val dbFile = File(appContext.noBackupFilesDir, DATABASE_NAME)
        val prefs = appContext.getSharedPreferences("velora_dict_meta", Context.MODE_PRIVATE)
        val version = appVersionCode()

        if (!dbFile.exists() || prefs.getLong("db_ver", -1L) != version) {
            val tempFile = File(dbFile.parentFile, "$DATABASE_NAME.tmp")
            if (tempFile.exists()) tempFile.delete()
            try {
                appContext.assets.open("dict/$DATABASE_NAME").use { input ->
                    tempFile.outputStream().buffered().use { output -> input.copyTo(output) }
                }
                if (!tempFile.isFile || tempFile.length() == 0L) {
                    throw IOException("Bundled dictionary database is empty")
                }
                try {
                    // Same-directory rename atomically replaces the previous database.
                    Os.rename(tempFile.absolutePath, dbFile.absolutePath)
                } catch (error: ErrnoException) {
                    throw IOException("Unable to atomically install VELORA dictionary database", error)
                }
                // Store the version only after the new file has been installed successfully.
                check(prefs.edit().putLong("db_ver", version).commit()) {
                    "Unable to persist VELORA dictionary database version"
                }
            } catch (error: Exception) {
                tempFile.delete()
                throw error
            }
        }

        SQLiteDatabase.openDatabase(
            dbFile.absolutePath,
            null,
            SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        ).apply {
            // Connection-local settings: cap SQLite's page cache and avoid mmap growth.
            rawQuery("PRAGMA cache_size = -512", null).use { it.moveToFirst() }
            rawQuery("PRAGMA temp_store = MEMORY", null).use { it.moveToFirst() }
            rawQuery("PRAGMA mmap_size = 0", null).use { it.moveToFirst() }
        }
    }

    private fun appVersionCode(): Long {
        @Suppress("DEPRECATION")
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }

    private val database: SQLiteDatabase
        get() = databaseDelegate.value

    /** Pre-copy and open the database from Dispatchers.IO during IME startup. */
    @Synchronized
    fun warmUp() {
        check(!database.isReadOnly || database.isOpen) { "Dictionary database failed to open" }
        database.rawQuery("SELECT COUNT(*) FROM words", null).use { cursor ->
            check(cursor.moveToFirst()) { "Dictionary database has no words table" }
        }
    }

    @Synchronized
    fun findPrefix(lang: String, prefix: String, limit: Int = 12): List<String> {
        if (prefix.isEmpty() || limit <= 0) return emptyList()
        val key = "$lang:$limit:$prefix"
        cache.get(key)?.let { return it }

        val db = database
        val upperBound = prefixUpperBound(prefix)
        val results = ArrayList<String>(limit)
        val sql = if (upperBound != null) {
            "SELECT word FROM words WHERE lang = ? AND word >= ? AND word < ? ORDER BY freq DESC LIMIT ?"
        } else {
            "SELECT word FROM words WHERE lang = ? AND word >= ? ORDER BY freq DESC LIMIT ?"
        }
        val args = if (upperBound != null) {
            arrayOf(lang, prefix, upperBound, limit.toString())
        } else {
            arrayOf(lang, prefix, limit.toString())
        }
        db.rawQuery(sql, args).use { cursor ->
            while (cursor.moveToNext()) results.add(cursor.getString(0))
        }
        val immutable = results.toList()
        cache.put(key, immutable)
        return immutable
    }

    /** Lexicographic Unicode-code-point successor for a prefix range. */
    private fun prefixUpperBound(prefix: String): String? {
        var offset = prefix.length
        while (offset > 0) {
            val codePoint = prefix.codePointBefore(offset)
            val start = offset - Character.charCount(codePoint)
            if (codePoint < Character.MAX_CODE_POINT) {
                return prefix.substring(0, start) + String(Character.toChars(codePoint + 1))
            }
            offset = start
        }
        return null
    }

    @Synchronized
    fun clearCache() {
        if (cache.size() > 0) cache.evictAll()
    }

    @Synchronized
    fun close() {
        if (databaseDelegate.isInitialized()) databaseDelegate.value.close()
        if (cache.size() > 0) cache.evictAll()
    }

    private companion object {
        const val DATABASE_NAME = "velora_dict.db"
        const val LOW_RAM_THRESHOLD_BYTES = 4_500_000_000L
        const val LOW_RAM_CACHE_ENTRIES = 200
        const val NORMAL_CACHE_ENTRIES = 600
    }
}
