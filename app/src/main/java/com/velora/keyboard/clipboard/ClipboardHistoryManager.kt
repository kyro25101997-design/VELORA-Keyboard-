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

    var activeBarClip: String? = null
        private set

    var onNewClipAvailable: ((String) -> Unit)? = null

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        captureCurrentClip()
    }

    init {
        loadFromPrefs()
        clipboardManager?.addPrimaryClipChangedListener(listener)
        captureCurrentClip()
    }

    fun captureCurrentClip() {
        val clip = try {
            clipboardManager?.primaryClip
        } catch (_: SecurityException) {
            null
        } ?: return

        if (clip.itemCount > 0) {
            val text = try {
                clip.getItemAt(0).coerceToText(appContext)?.toString()?.trim().orEmpty()
            } catch (_: Exception) {
                ""
            }
            if (text.isNotEmpty() && text != activeBarClip) addItem(text)
        }
    }

    @Synchronized
    fun addItem(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || clean == activeBarClip) return

        OtpRepository.submitCandidateText(clean)
        activeBarClip = clean
        history.remove(clean)
        history.add(0, clean)
        while (history.size > 25) history.removeAt(history.lastIndex)
        saveToPrefs()
        onNewClipAvailable?.invoke(clean)
    }

    @Synchronized
    fun consumeActiveBarClip(): String? {
        val text = activeBarClip ?: return null
        activeBarClip = null
        history.remove(text)
        saveToPrefs()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboardManager?.clearPrimaryClip()
            } else {
                clipboardManager?.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        } catch (_: Exception) {
            // The app's active candidate is still consumed if system clipboard access is denied.
        }
        return text
    }

    @Synchronized
    fun getItems(): List<String> = history.toList()

    @Synchronized
    fun clearAll() {
        activeBarClip = null
        history.clear()
        saveToPrefs()
    }

    private fun loadFromPrefs() {
        val raw = prefs.getString("clip_items", null) ?: return
        try {
            val arr = JSONArray(raw)
            history.clear()
            for (i in 0 until arr.length()) {
                val item = arr.optString(i).trim()
                if (item.isNotEmpty() && item !in history) history.add(item)
                if (history.size >= 25) break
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
        onNewClipAvailable = null
    }
}
