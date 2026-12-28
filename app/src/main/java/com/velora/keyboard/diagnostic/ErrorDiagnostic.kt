package com.velora.keyboard.diagnostic

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Persistent on-device diagnostics. Keeps the newest 25 failures.
 * Never records typed text, clipboard contents, passwords, or OTP values.
 */
object ErrorDiagnostic {
    private const val DIRECTORY = "diagnostics"
    private const val HISTORY_FILE = "error_history.json"
    private const val LATEST_FILE = "latest_error.txt"
    private const val TRACE_FILE = "interaction_trace.txt"
    private const val MAX_ERRORS = 25
    private const val MAX_TRACE_LINES = 200
    private const val MAX_REPORT_CHARS = 64 * 1024
    private val traceExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "VELORA-Diagnostic-Trace").apply { isDaemon = true }
    }

    @Synchronized
    fun record(context: Context, source: String, error: Throwable) {
        runCatching {
            val entry = JSONObject().apply {
                put("time", System.currentTimeMillis())
                put("source", source.take(180))
                put("type", error.javaClass.name)
                put("message", (error.message ?: "(no message)").take(2000))
                put("stack", error.stackTraceToString().takeLast(MAX_REPORT_CHARS))
                put("android", Build.VERSION.RELEASE ?: "unknown")
                put("sdk", Build.VERSION.SDK_INT)
                put("device", "${Build.MANUFACTURER} ${Build.MODEL}".take(160))
            }
            val directory = File(context.filesDir, DIRECTORY).apply { mkdirs() }
            val historyFile = File(directory, HISTORY_FILE)
            val old = runCatching {
                if (historyFile.exists()) JSONArray(historyFile.readText()) else JSONArray()
            }.getOrDefault(JSONArray())
            val next = JSONArray()
            next.put(entry)
            for (i in 0 until old.length()) {
                if (next.length() >= MAX_ERRORS) break
                val item = old.optJSONObject(i) ?: continue
                next.put(item)
            }
            val serialized = next.toString()
            val temp = File(directory, "$HISTORY_FILE.tmp")
            temp.writeText(serialized)
            if (!temp.renameTo(historyFile)) {
                historyFile.writeText(serialized)
                temp.delete()
            }
            File(directory, LATEST_FILE).writeText(formatEntry(entry))
        }
    }

    private val reportedHealthIssues = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun recordUiHealth(context: Context, source: String, details: String) {
        val signature = "$source|$details"
        if (!reportedHealthIssues.add(signature)) return
        recordEvent(context, "UI_HEALTH_FAIL $source $details")
        record(context, "UI_HEALTH/$source", IllegalStateException(details.take(2000)))
    }

    fun recordUiHealthy(context: Context, source: String, details: String) {
        recordEvent(context, "UI_HEALTH_OK $source $details")
    }
    fun recordEvent(context: Context, source: String) {
        // Keep disk I/O off the keyboard's UI/touch thread.
        runCatching {
            traceExecutor.execute {
                runCatching {
                    val directory = File(context.filesDir, DIRECTORY).apply { mkdirs() }
                    val file = File(directory, TRACE_FILE)
                    val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
                    val oldLines = if (file.exists()) {
                        file.readLines().takeLast(MAX_TRACE_LINES - 1)
                    } else {
                        emptyList()
                    }
                    file.writeText(
                        (oldLines + "$stamp | ${source.take(180)}")
                            .joinToString("\n", postfix = "\n")
                    )
                }
            }
        }
    }

    @Synchronized
    fun readHistory(context: Context): String {
        val directory = File(context.filesDir, DIRECTORY)
        val historyFile = File(directory, HISTORY_FILE)
        val entries = runCatching {
            if (historyFile.exists()) JSONArray(historyFile.readText()) else JSONArray()
        }.getOrDefault(JSONArray())
        val traceFile = File(directory, TRACE_FILE)
        return buildString {
            appendLine("VELORA Keyboard — Error History (${entries.length()}/$MAX_ERRORS)")
            appendLine("Error အသစ်ဆုံးမှ အဟောင်းဆုံးသို့")
            appendLine("Typed text / Clipboard / Password / OTP values မသိမ်းပါ။")
            appendLine()
            if (entries.length() == 0) {
                appendLine("Error မတွေ့ရသေးပါ။")
                val legacy = File(directory, LATEST_FILE)
                if (legacy.exists()) {
                    appendLine()
                    appendLine(legacy.readText())
                }
            } else {
                for (i in 0 until entries.length()) {
                    val item = entries.optJSONObject(i) ?: continue
                    appendLine("========== ERROR ${i + 1} ==========")
                    appendLine(formatEntry(item))
                    appendLine()
                }
            }
            if (traceFile.exists()) {
                appendLine("========== RECENT KEY / LAYOUT TRACE ==========")
                append(traceFile.readText())
            } else {
                appendLine("Key / Layout Trace မရှိသေးပါ။ Keyboard ကို စမ်းသုံးပြီး ပြန်ဖွင့်ပါ။")
            }
        }
    }

    fun readLatest(context: Context): String {
        val file = File(File(context.filesDir, DIRECTORY), LATEST_FILE)
        return if (file.exists()) file.readText() else readHistory(context)
    }

    fun errorCount(context: Context): Int {
        val file = File(File(context.filesDir, DIRECTORY), HISTORY_FILE)
        return runCatching {
            if (file.exists()) JSONArray(file.readText()).length() else 0
        }.getOrDefault(0)
    }

    fun hasReport(context: Context): Boolean = errorCount(context) > 0 ||
        File(File(context.filesDir, DIRECTORY), LATEST_FILE).exists()

    @Synchronized
    fun clear(context: Context) {
        val directory = File(context.filesDir, DIRECTORY)
        File(directory, HISTORY_FILE).delete()
        File(directory, LATEST_FILE).delete()
        File(directory, "$HISTORY_FILE.tmp").delete()
        File(directory, TRACE_FILE).delete()
        reportedHealthIssues.clear()
    }

    private fun formatEntry(item: JSONObject): String {
        val time = runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSSZ", Locale.US)
                .format(Date(item.optLong("time")))
        }.getOrDefault("unknown")
        return buildString {
            appendLine("Time: $time")
            appendLine("Source: ${item.optString("source", "unknown")}")
            appendLine("Error: ${item.optString("type", "unknown")}")
            appendLine("Message: ${item.optString("message", "(no message)")}")
            appendLine("Device: ${item.optString("device", "unknown")}")
            appendLine("Android: ${item.optString("android", "unknown")} (SDK ${item.optInt("sdk")})")
            appendLine("Stack Trace:")
            append(item.optString("stack", "(stack trace unavailable)"))
        }
    }
}
