package com.velora.keyboard.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import com.velora.keyboard.otp.OtpRepository
import org.json.JSONArray

class ClipboardHistoryManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("velora_clipboard_prefs", Context.MODE_PRIVATE)
    private val clipboardManager =
        appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val history = mutableListOf<String>()

    private var quickPasteText: String? = null
    private var quickPasteTimestamp: Long = 0L

    companion object {
        private const val QUICK_PASTE_TIMEOUT_MS = 30_000L
        private const val MAX_HISTORY = 25
    }

    var onQuickPasteChanged: ((String?) -> Unit)? = null
    var onNewClipAvailable: ((String) -> Unit)? = null

    val activeBarClip: String?
        get() = getValidQuickPaste()

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        onClipboardUpdated()
    }

    init {
        loadFromPrefs()
        clipboardManager?.addPrimaryClipChangedListener(listener)
        onClipboardUpdated()
    }

    fun captureCurrentClip() {
        val currentText = try {
            clipboardManager?.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(appContext)
                ?.toString()
                ?.trim()
        } catch (_: Exception) {
            null
        }
        // Opening the keyboard must not restart the 30-second timer for the same clip.
        if (currentText.isNullOrEmpty() || currentText == quickPasteText) return
        onClipboardUpdated()
    }

    @Synchronized
    fun onClipboardUpdated() {
        val clip = try {
            clipboardManager?.primaryClip
        } catch (_: SecurityException) {
            null
        } ?: return
        if (clip.itemCount == 0) return
        val text = try {
            clip.getItemAt(0).coerceToText(appContext)?.toString()?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (text.isEmpty()) return

        OtpRepository.submitCandidateText(text)
        history.remove(text)
        history.add(0, text)
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        saveToPrefs()

        quickPasteText = text
        quickPasteTimestamp = System.currentTimeMillis()
        onQuickPasteChanged?.invoke(text)
        onNewClipAvailable?.invoke(text)
    }

    @Synchronized
    fun addItem(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        OtpRepository.submitCandidateText(clean)
        history.remove(clean)
        history.add(0, clean)
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        saveToPrefs()
        quickPasteText = clean
        quickPasteTimestamp = System.currentTimeMillis()
        onQuickPasteChanged?.invoke(clean)
        onNewClipAvailable?.invoke(clean)
    }

    @Synchronized
    fun getValidQuickPaste(): String? {
        val current = quickPasteText ?: return null
        if (System.currentTimeMillis() - quickPasteTimestamp >= QUICK_PASTE_TIMEOUT_MS) {
            dismissQuickPaste()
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
            onQuickPasteChanged?.invoke(null)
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
        onQuickPasteChanged?.invoke(null)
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
        clipboardManager?.removePrimaryClipChangedListener(listener)
        onQuickPasteChanged = null
        onNewClipAvailable = null
    }
}