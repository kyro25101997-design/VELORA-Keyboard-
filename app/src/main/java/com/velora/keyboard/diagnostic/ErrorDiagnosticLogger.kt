package com.velora.keyboard.diagnostic

import android.content.Context

/**
 * Backward-compatible facade for categorized diagnostics.
 * ErrorDiagnostic owns the single persistent history and trace store.
 */
object ErrorDiagnosticLogger {
    @Volatile private var appContext: Context? = null

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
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

    private fun record(category: String, message: String, error: Throwable?) {
        val context = appContext ?: return
        ErrorDiagnostic.record(
            context,
            "$category: ${message.take(1000)}",
            error ?: IllegalStateException(message.take(1000))
        )
    }

    fun getAllErrors(context: Context): List<String> =
        if (ErrorDiagnostic.hasReport(context)) listOf(ErrorDiagnostic.readHistory(context))
        else emptyList()

    fun clearAll(context: Context) {
        ErrorDiagnostic.clear(context)
    }
}
