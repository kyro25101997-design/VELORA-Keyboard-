package com.velora.keyboard.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.velora.keyboard.otp.OtpExtractor
import com.velora.keyboard.otp.OtpRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.util.concurrent.atomic.AtomicLong

class ClipboardHistoryManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("velora_clipboard_prefs", Context.MODE_PRIVATE)
    private val clipboardManager =
        appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val history = mutableListOf<String>()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val readGeneration = AtomicLong(0L)

    private var quickPasteText: String? = null
    private var quickPasteTimestamp: Long = 0L

    companion object {
        private const val QUICK_PASTE_TIMEOUT_MS = 30_000L
        private const val MAX_HISTORY = 25
        private const val CLIPBOARD_READ_DEBOUNCE_MS = 35L
    }

    var onQuickPasteChanged: ((String?) -> Unit)? = null
    var onNewClipAvailable: ((String) -> Unit)? = null

    val activeBarClip: String?
        get() = getValidQuickPaste()

    // Clipboard callbacks can arrive on the main thread. They only enqueue work;
    // Binder access, text coercion, OTP parsing and history persistence run on IO.
    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        onClipboardUpdated()
    }

    init {
        loadFromPrefs()
        clipboardManager?.addPrimaryClipChangedListener(listener)
    }

    /** Schedule a fresh read after the IME becomes active or a clip-change event arrives. */
    fun captureCurrentClip() = scheduleClipboardRead()

    fun onClipboardUpdated() = scheduleClipboardRead()

    private fun scheduleClipboardRead() {
        val generation = readGeneration.incrementAndGet()
        ioScope.launch {
            delay(CLIPBOARD_READ_DEBOUNCE_MS)
            if (generation != readGeneration.get()) return@launch

            val currentText = try {
                clipboardManager?.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(appContext)
                    ?.toString()
                    ?.trim()
            } catch (_: SecurityException) {
                null
            } catch (_: Exception) {
                null
            }

            if (generation != readGeneration.get()) return@launch
            if (currentText.isNullOrEmpty()) return@launch
            processClipboardText(currentText)
        }
    }

    private fun processClipboardText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        // Regex and normalization are deliberately outside the IME/UI thread.
        OtpExtractor.extractOtp(clean)?.let(OtpRepository::setOtp)

        val accepted = synchronized(this) {
            // Re-opening the keyboard or receiving a duplicate event must not
            // restart the 30-second quick-paste timer for the same clip.
            if (clean == quickPasteText) return
            history.remove(clean)
            history.add(0, clean)
            while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
            saveToPrefs()
            quickPasteText = clean
            quickPasteTimestamp = System.currentTimeMillis()
            true
        }

        if (accepted) {
            mainHandler.post {
                onQuickPasteChanged?.invoke(clean)
                onNewClipAvailable?.invoke(clean)
            }
        }
    }

    @Synchronized
    fun addItem(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        OtpExtractor.extractOtp(clean)?.let(OtpRepository::setOtp)
        history.remove(clean)
        history.add(0, clean)
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        saveToPrefs()
        quickPasteText = clean
        quickPasteTimestamp = System.currentTimeMillis()
        mainHandler.post {
            onQuickPasteChanged?.invoke(clean)
            onNewClipAvailable?.invoke(clean)
        }
    }

    @Synchronized
    fun getValidQuickPaste(): String? {
        val current = quickPasteText ?: return null
        if (System.currentTimeMillis() - quickPasteTimestamp >= QUICK_PASTE_TIMEOUT_MS) {
            quickPasteText = null
            quickPasteTimestamp = 0L
            mainHandler.post { onQuickPasteChanged?.invoke(null) }
            return null
        }
        return current
    }

    /** Hides only the Top Bar chip; the item remains in clipboard history. */
    @Synchronized
    fun dismissQuickPaste() {
        if (quickPasteText != null) {
            quickPasteText = null
            quickPasteTimestamp = 0L
            mainHandler.post { onQuickPasteChanged?.invoke(null) }
        }
    }

    /** Consumes the quick-paste chip and clears Android's system clipboard. */
    @Synchronized
    fun consumeQuickPasteAndClearSystem(): String? {
        val text = getValidQuickPaste() ?: return null
        dismissQuickPaste()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboardManager?.clearPrimaryClip()
            } else {
                clipboardManager?.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        } catch (_: Exception) {
            // Keep the captured text available to the caller even if system clearing fails.
        }
        return text
    }

    @Synchronized
    fun consumeActiveBarClip(): String? = consumeQuickPasteAndClearSystem()

    @Synchronized
    fun getItems(): List<String> = history.toList()

    @Synchronized
    fun clearAll() {
        quickPasteText = null
        quickPasteTimestamp = 0L
        history.clear()
        saveToPrefs()
        mainHandler.post { onQuickPasteChanged?.invoke(null) }
    }

    private fun loadFromPrefs() {
        val raw = prefs.getString("clip_items", null) ?: return
        try {
            val arr = JSONArray(raw)
            history.clear()
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty() && item !in history) history.add(item)
                if (history.size >= MAX_HISTORY) break
            }
        } catch (_: Exception) {
            history.clear()
        }
    }

    @Synchronized
    private fun saveToPrefs() {
        val arr = JSONArray()
        history.forEach { arr.put(it) }
        prefs.edit().putString("clip_items", arr.toString()).apply()
    }

    fun release() {
        readGeneration.incrementAndGet()
        clipboardManager?.removePrimaryClipChangedListener(listener)
        ioScope.cancel()
        onQuickPasteChanged = null
        onNewClipAvailable = null
    }
}
