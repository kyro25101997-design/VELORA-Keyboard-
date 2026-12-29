package com.velora.keyboard.diagnostic

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Small persistent diagnostic history for VELORA.
 * Stores error metadata and stack traces only; never stores typed text or clipboard contents.
 */
object ErrorDiagnosticLogger {
    private const val PREFS_NAME = "velora_error_diagnostics"
    private const val ENTRIES_KEY = "error_entries_json"
    private const val MAX_ENTRIES = 25

    @Volatile private var appContext: Context? = null
    @Volatile private var handlerInstalled = false
    @Volatile private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        if (handlerInstalled) return

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        previousHandler = previous
        val diagnosticHandler = Thread.UncaughtExceptionHandler { thread, throwable ->
            try {
                logCrash(thread, throwable)
            } catch (_: Throwable) {
                // Diagnostics must never prevent Android's original crash handler from running.
            } finally {
                if (previous != null && previous !== Thread.getDefaultUncaughtExceptionHandler()) {
                    previous.uncaughtException(thread, throwable)
                } else if (previous != null) {
                    previous.uncaughtException(thread, throwable)
                }
            }
        }
        Thread.setDefaultUncaughtExceptionHandler(diagnosticHandler)
        handlerInstalled = true
    }

    fun logCrash(thread: Thread, error: Throwable) =
        record("CRASH", "Uncaught exception on thread ${thread.name}", error)

    fun logSilent(message: String, error: Throwable? = null) =
        record("SILENT", message, error)

    fun logUi(message: String, error: Throwable? = null) =
        record("UI", message, error)

    fun logLayout(message: String, error: Throwable? = null) =
        record("LAYOUT", message, error)

    fun logCandidate(message: String, error: Throwable? = null) =
        record("CANDIDATE", message, error)

    fun logTouch(message: String, error: Throwable? = null) =
        record("TOUCH", message, error)

    @Synchronized
    private fun record(category: String, message: String, error: Throwable?) {
        try {
            val context = appContext ?: return
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val oldEntries = try {
                JSONArray(prefs.getString(ENTRIES_KEY, "[]") ?: "[]")
            } catch (_: Exception) {
                JSONArray()
            }

            val now = System.currentTimeMillis()
            val topFrame = error?.stackTrace?.firstOrNull()?.toString() ?: "(no stack frame)"
            val entry = JSONObject().apply {
                put("time", now)
                put("category", category)
                put("message", message.take(1000))
                put("exception", error?.javaClass?.name ?: "")
                put("detail", error?.message?.take(1500) ?: "")
                put("topFrame", topFrame.take(1000))
                put("stack", error?.stackTraceToString()?.take(12000) ?: "")
            }

            val next = JSONArray().put(entry)
            for (index in 0 until oldEntries.length()) {
                if (next.length() >= MAX_ENTRIES) break
                oldEntries.optJSONObject(index)?.let(next::put)
            }
            // commit() is intentional: a crash record must be persisted before process death.
            prefs.edit().putString(ENTRIES_KEY, next.toString()).commit()
        } catch (_: Throwable) {
            // Logging is best-effort and must not destabilize keyboard input.
        }
    }

    @Synchronized
    fun getAllErrors(context: Context): List<String> {
        val prefs = (appContext ?: context.applicationContext)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val entries = try {
            JSONArray(prefs.getString(ENTRIES_KEY, "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        return buildList {
            for (index in 0 until entries.length()) {
                val item = entries.optJSONObject(index) ?: continue
                val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                    .format(Date(item.optLong("time")))
                add(buildString {
                    append("[$timestamp] [${item.optString("category")}]\n")
                    append(item.optString("message"))
                    if (item.optString("exception").isNotEmpty()) {
                        append("\n${item.optString("exception")}: ${item.optString("detail")}")
                    }
                    append("\nTop: ${item.optString("topFrame")}")
                    if (item.optString("stack").isNotEmpty()) {
                        append("\n\n${item.optString("stack")}")
                    }
                })
            }
        }
    }

    @Synchronized
    fun clearAll(context: Context) {
        (appContext ?: context.applicationContext)
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(ENTRIES_KEY)
            .commit()
    }
}
