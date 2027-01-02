package com.velora.keyboard.diagnostic

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Process
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Synchronous, bounded diagnostic log. Never records typed text, clipboard contents,
 * passwords, or OTP values. Crash records are flushed before the previous handler runs.
 */
object ErrorDiagnosticLogger {
    private const val DIRECTORY = "diagnostics"
    private const val LOG_NAME = "runtime_diagnostics.log"
    private const val ROTATED_NAME = "runtime_diagnostics.log.1"
    private const val MAX_LOG_BYTES = 256 * 1024L

    @Volatile private var appContext: Context? = null
    @Volatile private var handlerInstalled = false

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        if (handlerInstalled) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                logCrash(thread, error)
            } catch (_: Throwable) {
                // Preserve the platform crash path even if storage is unavailable.
            }
            previous?.uncaughtException(thread, error)
        }
        handlerInstalled = true
    }

    fun logCrash(thread: Thread, error: Throwable) =
        record("CRASH", "Uncaught exception on thread ${thread.name}", error, forceSync = true)

    fun logUi(message: String, error: Throwable? = null) = record("UI", message, error)
    fun logLayout(message: String, error: Throwable? = null) = record("LAYOUT", message, error)
    fun logDictionary(message: String, error: Throwable? = null) = record("DICTIONARY", message, error)
    fun logCandidate(message: String, error: Throwable? = null) = record("CANDIDATE", message, error)
    fun logVoice(message: String, error: Throwable? = null) = record("VOICE", message, error)
    fun logPerformance(message: String, error: Throwable? = null) = record("PERFORMANCE", message, error)
    fun logSilent(message: String, error: Throwable? = null) = logUi(message, error)
    fun logTouch(message: String, error: Throwable? = null) = logUi("TOUCH: $message", error)

    fun logMemory(message: String, error: Throwable? = null) =
        record("MEMORY", "$message\n${memorySnapshot()}", error)

    private fun memorySnapshot(): String {
        val context = appContext ?: return "RAM: unavailable"
        return try {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            val mb = 1024L * 1024L
            val total = if (Build.VERSION.SDK_INT >= 16) info.totalMem / mb else 0L
            val available = info.availMem / mb
            val used = (total - available).coerceAtLeast(0L)
            val processMemory = Debug.MemoryInfo()
            Debug.getMemoryInfo(processMemory)
            val memoryStats = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                processMemory.memoryStats
            } else {
                emptyMap()
            }
            fun summaryPss(name: String): Int =
                memoryStats["summary.$name"]?.toIntOrNull()?.div(1024) ?: 0

            "RAM snapshot: used=${used}MB available=${available}MB total=${total}MB lowMemory=${info.lowMemory} " +
                "appPss=${processMemory.totalPss / 1024}MB " +
                "dalvikPss=${processMemory.dalvikPss / 1024}MB " +
                "nativePss=${processMemory.nativePss / 1024}MB " +
                "otherPss=${processMemory.otherPss / 1024}MB " +
                "javaHeapPss=${summaryPss("java-heap")}MB " +
                "graphicsPss=${summaryPss("graphics")}MB " +
                "codePss=${summaryPss("code")}MB " +
                "stackPss=${summaryPss("stack")}MB " +
                "systemPss=${summaryPss("system")}MB pid=${Process.myPid()}"
        } catch (error: Throwable) {
            "RAM snapshot unavailable: ${error.javaClass.simpleName}: ${error.message}"
        }
    }

    @Synchronized
    private fun record(
        category: String,
        message: String,
        error: Throwable?,
        forceSync: Boolean = false
    ) {
        try {
            val context = appContext ?: return
            val directory = File(context.filesDir, DIRECTORY)
            if (!directory.exists() && !directory.mkdirs()) return
            val file = File(directory, LOG_NAME)
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
            val trace = error?.let {
                StringWriter().also { writer -> it.printStackTrace(PrintWriter(writer)) }.toString()
            }.orEmpty()
            val block = buildString {
                append("========== $stamp [$category] ==========\n")
                append(message).append('\n')
                append(memorySnapshot()).append('\n')
                if (error != null) {
                    append("Exception: ${error.javaClass.name}\n")
                    append("Message: ${error.message ?: "(no message)"}\n")
                    append("Full stack trace:\n").append(trace)
                }
                append('\n')
            }.toByteArray(Charsets.UTF_8)

            if (file.exists() && file.length() + block.size > MAX_LOG_BYTES) {
                val rotated = File(directory, ROTATED_NAME)
                if (rotated.exists()) rotated.delete()
                if (!file.renameTo(rotated)) {
                    // If rename fails, truncate the active log safely rather than grow unbounded.
                    FileOutputStream(file, false).use { it.write("Previous log rotated at $stamp\n".toByteArray()) }
                }
            }
            FileOutputStream(file, true).use { stream ->
                stream.write(block)
                stream.flush()
                if (forceSync) stream.fd.sync()
            }
        } catch (_: Throwable) {
            // Logging must never destabilize the IME.
        }
    }

    @Synchronized
    fun getAllErrors(context: Context): List<String> {
        val directory = File((appContext ?: context.applicationContext).filesDir, DIRECTORY)
        return listOf(File(directory, LOG_NAME), File(directory, ROTATED_NAME))
            .filter { it.exists() }
            .flatMap { file -> runCatching { file.readText().split("========== ").filter(String::isNotBlank).map { "========== $it" } }.getOrDefault(emptyList()) }
            .asReversed()
    }

    @Synchronized
    fun getAllLogs(context: Context, category: String? = null): String {
        val directory = File((appContext ?: context.applicationContext).filesDir, DIRECTORY)
        val files = listOf(File(directory, ROTATED_NAME), File(directory, LOG_NAME))
        val blocks = files.filter { it.exists() }.flatMap { file ->
            runCatching {
                Regex("(?=^========== )", RegexOption.MULTILINE).split(file.readText())
                    .filter { it.isNotBlank() }
            }.getOrDefault(emptyList())
        }
        val selected = blocks.filter { category.isNullOrBlank() || it.contains("[$category]") }
        val legacy = if (category.isNullOrBlank() && ErrorDiagnostic.hasReport(context)) {
            "\n========== LEGACY DIAGNOSTIC HISTORY ==========\n" + ErrorDiagnostic.readHistory(context)
        } else ""
        return (selected.joinToString("\n") + legacy)
            .ifBlank { "No diagnostic logs recorded yet." }
    }

    @Synchronized
    fun clearAll(context: Context) {
        val directory = File((appContext ?: context.applicationContext).filesDir, DIRECTORY)
        File(directory, LOG_NAME).delete()
        File(directory, ROTATED_NAME).delete()
        ErrorDiagnostic.clear(context)
    }
}
