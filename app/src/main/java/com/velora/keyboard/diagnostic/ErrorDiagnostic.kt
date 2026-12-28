package com.velora.keyboard.diagnostic

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * On-device crash diagnostics. Never records editor text, clipboard contents, or OTP values.
 */
object ErrorDiagnostic {
    private const val DIRECTORY = "diagnostics"
    private const val LATEST_FILE = "latest_error.txt"
    private const val MAX_REPORT_BYTES = 512 * 1024

    @Synchronized
    fun record(context: Context, source: String, error: Throwable) {
        runCatching {
            val report = buildString {
                appendLine("VELORA Keyboard Error Report")
                appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ssZ", Locale.US).format(Date())}")
                appendLine("Source: $source")
                appendLine("Package: ${context.packageName}")
                appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine()
                appendLine("Exception:")
                error.printStackTrace(java.io.PrintWriter(java.io.StringWriter()).also { writer ->
                    // Stack trace is appended below from the throwable itself.
                })
                appendLine(error.stackTraceToString())
            }
            val directory = File(context.filesDir, DIRECTORY).apply { mkdirs() }
            val file = File(directory, LATEST_FILE)
            file.writeText(report.takeLast(MAX_REPORT_BYTES))
        }
    }

    fun readLatest(context: Context): String {
        val file = File(File(context.filesDir, DIRECTORY), LATEST_FILE)
        return if (file.exists()) file.readText() else
            "Error မတွေ့ရသေးပါ။ Crash ဖြစ်ပြီးနောက် ဒီနေရာမှာ ပြန်စစ်နိုင်ပါတယ်။"
    }

    fun hasReport(context: Context): Boolean =
        File(File(context.filesDir, DIRECTORY), LATEST_FILE).exists()

    fun clear(context: Context) {
        File(File(context.filesDir, DIRECTORY), LATEST_FILE).delete()
    }
}
