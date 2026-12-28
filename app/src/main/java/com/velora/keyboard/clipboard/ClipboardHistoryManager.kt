package com.velora.keyboard.clipboard

import android.content.ClipboardManager
import android.content.Context
import org.json.JSONArray
import com.velora.keyboard.otp.OtpExtractor
import com.velora.keyboard.otp.OtpRepository

class ClipboardHistoryManager(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("velora_clipboard_prefs", Context.MODE_PRIVATE)
    private val clipboardManager = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    private val history = mutableListOf<String>()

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
            if (text.isNotEmpty()) addItem(text)
        }
    }

    @Synchronized
    fun addItem(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        // Keep OTPs ephemeral: offer the code to the OTP repository, but do not
        // persist OTP-bearing clipboard contents in the ordinary clipboard history.
        val otp = OtpExtractor.extractOtp(clean)
        if (otp != null) {
            OtpRepository.submitCandidateText(clean)
            return
        }

        history.remove(clean)
        history.add(0, clean)
        while (history.size > 25) history.removeAt(history.lastIndex)
        saveToPrefs()
    }

    @Synchronized
    fun getItems(): List<String> = history.toList()

    @Synchronized
    fun clearAll() {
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
    }
}
