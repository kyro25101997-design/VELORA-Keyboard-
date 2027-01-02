package com.velora.keyboard.prediction

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.system.Os
import android.system.ErrnoException
import android.util.LruCache
import java.io.File
import java.io.IOException

/**
 * Read-only, disk-backed Myanmar/Pali prefix dictionary.
 * Queries are expected to run on the prediction dispatcher, never on the IME main thread.
 */
internal class SqliteDictionaryIndex(context: Context) {
    private val appContext = context.applicationContext
    private val cache = LruCache<String, List<String>>(600)

    private val databaseDelegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val dbFile = File(appContext.noBackupFilesDir, "velora_dict.db")
        val prefs = appContext.getSharedPreferences("velora_dict_meta", Context.MODE_PRIVATE)
        val version = appVersionCode()

        if (!dbFile.exists() || prefs.getLong("db_ver", -1L) != version) {
            val tempFile = File(dbFile.parentFile, "${dbFile.name}.tmp")
            if (tempFile.exists()) tempFile.delete()
            appContext.assets.open("dict/velora_dict.db").use { input ->
                tempFile.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            try {
                // Same-directory rename atomically replaces the previous database.
                Os.rename(tempFile.absolutePath, dbFile.absolutePath)
            } catch (error: ErrnoException) {
                tempFile.delete()
                throw IOException("Unable to atomically install VELORA dictionary database", error)
            }
            prefs.edit().putLong("db_ver", version).commit()
        }

        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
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

    private fun prefixUpperBound(prefix: String): String? {
        if (prefix.isEmpty()) return null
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
    fun close() {
        if (databaseDelegate.isInitialized()) databaseDelegate.value.close()
        cache.evictAll()
    }
}
