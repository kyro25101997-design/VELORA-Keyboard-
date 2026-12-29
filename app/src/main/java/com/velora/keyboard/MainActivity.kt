package com.velora.keyboard

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.IntentFilter
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.i18n.UiLang
import com.velora.keyboard.otp.VeloraNotificationListener
import com.velora.keyboard.prefs.KeyboardPrefs
import com.velora.keyboard.voice.NaraSarEngine
import com.velora.keyboard.voice.VoiceDownloadService

class MainActivity : Activity() {

    private lateinit var voiceEngine: NaraSarEngine
    private lateinit var btnVoiceSetup: Button
    private lateinit var btnOtpAccess: Button
    private lateinit var rowVoiceStatus: TextView
    private var voiceReceiverRegistered = false
    private val voiceProgressReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshAllStatuses()
        }
    }
    private val iosOrange = Color.parseColor("#F59E0B")
    private val primaryTextColor = Color.parseColor("#F8FAFC")
    private val secondaryTextColor = Color.parseColor("#94A3B8")
    private val isDarkTheme = true
    private var pendingVoiceSetupAfterStorage = false
    private lateinit var homeStatusBanner: TextView
    private lateinit var enabledBadge: TextView
    private lateinit var activeBadge: TextView
    private lateinit var voiceCardStatus: TextView
    private lateinit var otpStatusShortcut: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ErrorDiagnosticLogger.init(this)
        voiceEngine = NaraSarEngine(this)

        window.statusBarColor = Color.parseColor("#0B1220")
        window.navigationBarColor = Color.parseColor("#0B1220")
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1220"))
            setPadding(dp(18), dp(10), dp(18), dp(12))
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(12))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(16))
        }
        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        titleColumn.addView(TextView(this).apply {
            text = "VELORA Keyboard"
            textSize = 23f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        titleColumn.addView(TextView(this).apply {
            text = "Myanmar · English · iOS-inspired"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(2), 0, 0)
        })
        val pickerButton = TextView(this).apply {
            text = "⌨"
            textSize = 23f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = roundedBackground("#1E293B", 18)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(44)).apply { marginEnd = dp(8) }
            contentDescription = "Open keyboard picker"
            setOnClickListener { showInputPicker() }
        }
        val languageButton = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = roundedBackground("#334155", 14)
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(-2, dp(40))
            contentDescription = "Switch app language"
            setOnClickListener { toggleQuickLanguage() }
        }
        topBar.addView(titleColumn)
        topBar.addView(pickerButton)
        topBar.addView(languageButton)
        content.addView(topBar)

        homeStatusBanner = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = roundedBackground("#16352D", 16)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (isImeEnabled()) showInputPicker()
                else startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }
        content.addView(homeStatusBanner, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        })

        val otpShortcut = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(4), dp(4), dp(4), dp(14))
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                    openAppInfoForRestrictedUnblock()
                }
            }
        }
        btnOtpAccess = Button(this).apply {
            textSize = 12f
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                    openAppInfoForRestrictedUnblock()
                }
            }
        }
        content.addView(otpShortcut)
        otpStatusShortcut = otpShortcut

        val section = TextView(this).apply {
            text = "QUICK CONTROL"
            textSize = 11f
            letterSpacing = 1.4f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#64748B"))
            setPadding(dp(2), dp(5), 0, dp(10))
        }
        content.addView(section)

        val gridItems = listOf(
            Triple("ENABLE", "⚡", intArrayOf(Color.parseColor("#FBBF24"), Color.parseColor("#D97706"))),
            Triple("SELECT", "⌨", intArrayOf(Color.parseColor("#34D399"), Color.parseColor("#059669"))),
            Triple("THEME", "◐", intArrayOf(Color.parseColor("#A3E635"), Color.parseColor("#65A30D"))),
            Triple("LANGUAGE", "文", intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#2563EB"))),
            Triple("OPTIONS", "⚙", intArrayOf(Color.parseColor("#C084FC"), Color.parseColor("#7C3AED"))),
            Triple("VOICE MODEL", "🎙", intArrayOf(Color.parseColor("#FB923C"), Color.parseColor("#EA580C"))),
            Triple("USER GUIDE", "ⓘ", intArrayOf(Color.parseColor("#818CF8"), Color.parseColor("#4F46E5"))),
            Triple("DIAGNOSTICS", "⌁", intArrayOf(Color.parseColor("#F472B6"), Color.parseColor("#DB2777"))),
            Triple("APP INFO", "◉", intArrayOf(Color.parseColor("#FDA4AF"), Color.parseColor("#E11D48")))
        )
        val actions: List<() -> Unit> = listOf(
            { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
            { showInputPicker() },
            { showThemeDialog() },
            { showLanguageDialog() },
            { showOptionsDialog() },
            { handleVoiceSetupClick() },
            { showGuideDialog() },
            { showErrorDiagnosticDialog() },
            { openAppInfoForRestrictedUnblock() }
        )
        for (rowIndex in 0 until 3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
            }
            for (column in 0 until 3) {
                val index = rowIndex * 3 + column
                val item = gridItems[index]
                val card = createGridCard(item.first, item.second, item.third, actions[index])
                row.addView(card, LinearLayout.LayoutParams(0, dp(126), 1f).apply {
                    marginEnd = if (column < 2) dp(8) else 0
                    bottomMargin = dp(9)
                })
            }
            content.addView(row)
        }

        val voiceHint = TextView(this).apply {
            text = "Offline Nara SAR · Model download and status"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(3), dp(1), 0, dp(8))
        }
        content.addView(voiceHint)

        val testTitle = TextView(this).apply {
            text = "LIVE TEST INPUT"
            textSize = 11f
            letterSpacing = 1.3f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#64748B"))
            setPadding(dp(2), dp(10), 0, dp(8))
        }
        content.addView(testTitle)
        val testBox = EditText(this).apply {
            hint = AppStrings.hintTestBox(this@MainActivity)
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 16f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(15), dp(14), dp(15), dp(14))
            background = roundedBackground("#172235", 16, "#334155")
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        content.addView(testBox, LinearLayout.LayoutParams(-1, -2))

        val footer = TextView(this).apply {
            text = "VELORA Keyboard  ·  Built for Myanmar & English"
            textSize = 10.5f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, dp(17), 0, dp(4))
        }
        content.addView(footer)

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        // Keep the existing service-status plumbing alive for the new voice card.
        btnVoiceSetup = Button(this).apply { visibility = View.GONE }
        rowVoiceStatus = TextView(this).apply { visibility = View.GONE }
        refreshAllStatuses()
        refreshHomeStatus()
    }

    private fun roundedBackground(color: String, radiusDp: Int, stroke: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(color))
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) setStroke(dp(1), Color.parseColor(stroke))
        }
    }

    private fun createGridCard(
        label: String,
        glyph: String,
        gradientColors: IntArray,
        action: () -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(8), dp(5), dp(7))
            background = roundedBackground("#121D2E", 18, "#26364B")
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
            contentDescription = label
        }
        val icon = TextView(this).apply {
            text = glyph
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                gradientColors
            ).apply { shape = GradientDrawable.OVAL }
            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60)).apply {
                bottomMargin = dp(8)
            }
        }
        val title = TextView(this).apply {
            text = label
            textSize = 10.5f
            letterSpacing = 0.35f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        val badge = TextView(this).apply {
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#86EFAC"))
            visibility = if (label == "ENABLE" || label == "SELECT" || label == "VOICE MODEL") View.VISIBLE else View.GONE
            setPadding(0, dp(2), 0, 0)
        }
        when (label) {
            "ENABLE" -> enabledBadge = badge
            "SELECT" -> activeBadge = badge
            "VOICE MODEL" -> voiceCardStatus = badge
        }
        card.addView(icon)
        card.addView(title)
        card.addView(badge)
        return card
    }

    private fun isImeEnabled(): Boolean {
        val component = ComponentName(this, VeloraImeService::class.java).flattenToString()
        return (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .enabledInputMethodList.any { it.id.equals(component, ignoreCase = true) }
    }

    private fun isImeSelected(): Boolean {
        val selected = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val component = ComponentName(this, VeloraImeService::class.java).flattenToString()
        return selected.equals(component, ignoreCase = true)
    }

    private fun showInputPicker() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    private fun refreshHomeStatus() {
        if (!::homeStatusBanner.isInitialized) return
        val enabled = isImeEnabled()
        val selected = isImeSelected()
        homeStatusBanner.text = when {
            !enabled -> "⚠  Keyboard is not enabled  ·  Tap to open Input Method Settings"
            selected -> "●  Your phone is using VELORA UNICODE  ·  Ready"
            else -> "✓  VELORA is enabled  ·  Select it as your active keyboard"
        }
        homeStatusBanner.background = roundedBackground(
            if (enabled && selected) "#16352D" else "#49321B", 16
        )
        if (::enabledBadge.isInitialized) {
            enabledBadge.text = if (enabled) "ENABLED ✓" else "NOT ENABLED"
            enabledBadge.setTextColor(if (enabled) Color.parseColor("#86EFAC") else Color.parseColor("#FBBF24"))
        }
        if (::activeBadge.isInitialized) {
            activeBadge.text = if (selected) "ACTIVE ✓" else "NOT ACTIVE"
            activeBadge.setTextColor(if (selected) Color.parseColor("#86EFAC") else Color.parseColor("#FBBF24"))
        }
        if (::otpStatusShortcut.isInitialized) {
            val listeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
            val component = ComponentName(this, VeloraNotificationListener::class.java).flattenToString()
            val allowed = listeners.split(':').any { it.equals(component, ignoreCase = true) }
            otpStatusShortcut.text = if (allowed) "✓ OTP Auto-Catcher access enabled" else "＋ Enable OTP Auto-Catcher notification access"
        }
    }

    private fun toggleQuickLanguage() {
        val current = KeyboardPrefs.getUiLang(this)
        val next = if (current == UiLang.MYANMAR) UiLang.ENGLISH else UiLang.MYANMAR
        KeyboardPrefs.setUiLang(this, next)
        recreate()
    }

    private fun showThemeDialog() {
        val modes = listOf(
            KeyboardPrefs.MODE_AUTO to "Auto (System)",
            KeyboardPrefs.MODE_IOS_LIGHT to "iOS Light",
            KeyboardPrefs.MODE_IOS_DARK to "iOS Dark",
            KeyboardPrefs.MODE_LIQUID_GLASS to "Liquid Glass"
        )
        val current = KeyboardPrefs.getThemeMode(this)
        AlertDialog.Builder(this)
            .setTitle("Choose Keyboard Theme")
            .setSingleChoiceItems(modes.map { it.second }.toTypedArray(), modes.indexOfFirst { it.first == current }) { dialog, which ->
                KeyboardPrefs.setThemeMode(this, modes[which].first)
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun showLanguageDialog() {
        val languages = UiLang.entries.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("App Language")
            .setSingleChoiceItems(languages.map { it.label }.toTypedArray(), languages.indexOf(KeyboardPrefs.getUiLang(this))) { dialog, which ->
                KeyboardPrefs.setUiLang(this, languages[which])
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton("CANCEL", null)
            .show()
    }

    private fun showOptionsDialog() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        val heightText = TextView(this).apply {
            text = "Key height: ${KeyboardPrefs.getHeightScale(this@MainActivity)}%"
            textSize = 14f
            setTextColor(Color.DKGRAY)
        }
        panel.addView(heightText)
        val height = SeekBar(this).apply {
            max = 60
            progress = KeyboardPrefs.getHeightScale(this@MainActivity) - 80
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = progress + 80
                    heightText.text = "Key height: ${value}%"
                    KeyboardPrefs.setHeightScale(this@MainActivity, value)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        panel.addView(height)
        fun addSwitch(label: String, checked: Boolean, save: (Boolean) -> Unit) {
            panel.addView(Switch(this).apply {
                text = label
                textSize = 14f
                isChecked = checked
                setOnCheckedChangeListener { _, value -> save(value) }
                setPadding(0, dp(7), 0, dp(7))
            })
        }
        addSwitch("Haptic feedback", KeyboardPrefs.isHapticEnabled(this)) { KeyboardPrefs.setHapticEnabled(this, it) }
        addSwitch("iOS touch sound", KeyboardPrefs.isSoundEnabled(this)) { KeyboardPrefs.setSoundEnabled(this, it) }
        addSwitch("Show key hints", KeyboardPrefs.isShowHintsEnabled(this)) { KeyboardPrefs.setShowHintsEnabled(this, it) }
        AlertDialog.Builder(this).setTitle("Keyboard Options").setView(panel)
            .setPositiveButton("DONE", null).show()
    }

    private fun showGuideDialog() {
        val guideText = """
            ၁။ ကီးဘုတ် စတင်ဖွင့်နည်း (Setup)
            • Enable Keyboard ကို နှိပ်ပြီး VELORA Keyboard ကို ဖွင့်ပါ။
            • Select Keyboard ကို နှိပ်ပြီး VELORA Keyboard ကို ရွေးချယ်ပါ။
            • HyperOS / Android 13+ တွင် ခွင့်ပြုချက် ပိတ်နေပါက App Info > ညာဘက်အပေါ် အစက် ၃ စက် > Allow restricted settings ကို နှိပ်ပါ။

            ၂။ မြန်မာစာ ရိုက်နည်း (33 Consonants)
            • ဗျည်း ၃၃ လုံး အပြည့်အစုံ ပါဝင်ပြီး အသုံးများသော ဗျည်းများကို အလွယ်တကူ ရိုက်နိုင်ရန် စီစဉ်ထားပါသည်။
            • သဝေထိုး (ေ) ကို ရှေ့မှ ရိုက်ရုံဖြင့် ကေ၊ ကျေ၊ ကြေ စသဖြင့် အလိုအလျောက် နေရာချပေးပါသည်။
            • ပါဠိဆင့်စာလုံးများ ရိုက်ရန် Shift (⬆) ကို နှိပ်ပါ။

            ၃။ Spacebar Trackpad & Smart Backspace
            • Spacebar ကို ဖိပြီး ဘယ်/ညာ ဆွဲပါက Cursor (◀ trackpad ▶) ကို စာလုံးတစ်လုံးချင်း ရွှေ့နိုင်ပါသည်။
            • ဖျက်သည့်ခလုတ် (⌫) ကို ဖိထားပါက စာလုံးအတွဲလိုက် မြန်ဆန်စွာ ဖျက်ပေးပါသည်။

            ၄။ အပေါ်ဘား (Top Bar) လုပ်ဆောင်ချက်များ
            • 📋 Clipboard: ကူးယူထားသော စာသားများကို တစ်ချက်နှိပ်ရုံဖြင့် ထည့်သွင်းနိုင်ပြီး ပြန်လည်ရှင်းလင်းပေးပါသည်။
            • ✍️ Handwriting: လက်ရေးဖြင့် မြန်မာ/အင်္ဂလိပ် စာလုံးများ ရေးသားနိုင်ပါသည်။
            • 🎙️ Voice (Nara SAR): အင်တာနက် မလိုဘဲ (Offline) မြန်မာ/အင်္ဂလိပ် အသံဖြင့် စာရိုက်နိုင်ပါသည်။
            • 🎨 Theme: Auto (System) -> iOS Light -> iOS Dark -> Liquid Glass ဒီဇိုင်း ၄ မျိုး ပြောင်းနိုင်ပါသည်။

            ၅။ အလိုအလျောက် OTP ဖမ်းယူခြင်း
            • SMS သို့မဟုတ် Notification မှ ဝင်လာသော OTP ကုဒ်များကို ကီးဘုတ်အပေါ်ဘားတွင် 🔑 123456 ပုံစံဖြင့် အလိုအလျောက် ပြသပေးပါသည်။
        """.trimIndent()
        val density = resources.displayMetrics.density
        val scrollView = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#1C1C1E")) }
        val messageView = TextView(this).apply {
            text = guideText
            setTextColor(Color.parseColor("#F2F2F7"))
            textSize = 14.5f
            setLineSpacing(6f * density, 1f)
            setPadding((20 * density).toInt(), (16 * density).toInt(), (20 * density).toInt(), (16 * density).toInt())
            setTextIsSelectable(true)
        }
        scrollView.addView(messageView)
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("VELORA User Guide").setView(scrollView)
            .setPositiveButton("နားလည်ပါပြီ", null).create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#1C1C1E"))
                cornerRadius = 16f * density
            })
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#0A84FF"))
        }
        dialog.show()
    }

    private fun showErrorDiagnosticDialog() {
        val errors = ErrorDiagnosticLogger.getAllErrors(this)
        val density = resources.displayMetrics.density

        val headerInfo = if (errors.isEmpty()) {
            "Error မတွေ့ရသေးပါ။ (Crash, Silent, UI, Layout, Candidate, Touch အားလုံး စောင့်ကြည့်နေပါသည်)"
        } else {
            errors.joinToString("\n\n────────────────────\n\n")
        }

        val scrollView = android.widget.ScrollView(this).apply {
            setPadding((16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt(), (8 * density).toInt())
        }

        val logTextView = android.widget.TextView(this).apply {
            text = headerInfo
            setTextColor(0xFF1C1C1E.toInt())
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        scrollView.addView(logTextView)

        android.app.AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("VELORA Error History (${errors.size}/25)")
            .setView(scrollView)
            .setPositiveButton("COPY ALL") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("VELORA Errors", headerInfo))
            }
            .setNeutralButton("CLEAR") { _, _ ->
                ErrorDiagnosticLogger.clearAll(this)
            }
            .setNegativeButton("CLOSE", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (::voiceEngine.isInitialized && ::btnVoiceSetup.isInitialized) {
            refreshAllStatuses()
            if (!voiceReceiverRegistered) {
                val filter = IntentFilter(VoiceDownloadService.ACTION_PROGRESS)
                ContextCompat.registerReceiver(
                    this,
                    voiceProgressReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                voiceReceiverRegistered = true
            }
        }
        if (::btnOtpAccess.isInitialized) refreshOtpAccessButtonStatus()
        if (::homeStatusBanner.isInitialized) refreshHomeStatus()
        if (pendingVoiceSetupAfterStorage && hasStorageAccess()) {
            pendingVoiceSetupAfterStorage = false
            handleVoiceSetupClick()
        }
    }

    override fun onPause() {
        if (voiceReceiverRegistered) {
            unregisterReceiver(voiceProgressReceiver)
            voiceReceiverRegistered = false
        }
        super.onPause()
    }

    private fun refreshAllStatuses() {
        if (::voiceEngine.isInitialized && ::btnVoiceSetup.isInitialized) {
            refreshVoiceButtonStatus()
        }
        if (::btnOtpAccess.isInitialized) refreshOtpAccessButtonStatus()
    }

    private fun setBadgeStyle(view: TextView, status: String, color: Int) {
        view.text = status
        view.setTextColor(color)
    }

    private fun refreshOtpAccessButtonStatus() {
        val enabledListeners = Settings.Secure.getString(
            contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val component = ComponentName(this, VeloraNotificationListener::class.java)
            .flattenToString()
        val enabled = enabledListeners.split(':').any { it.equals(component, ignoreCase = true) }
        btnOtpAccess.text = if (enabled) {
            "✓ OTP Notification Access ဖွင့်ထားသည်"
        } else {
            "4. Enable OTP Notification Access"
        }
    }

    private fun hasStorageAccess(): Boolean {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                Environment.isExternalStorageManager()
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q ->
                true // Android 10 uses scoped app storage for compatibility.
            else -> checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStorageAccess() {
        pendingVoiceSetupAfterStorage = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_STORAGE_PERMISSION
            )
        }
    }

    private fun refreshVoiceButtonStatus() {
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val hasModel = voiceEngine.isModelCachedOnDevice()
        val hasStorage = hasStorageAccess()

        when {
            VoiceDownloadService.isDownloading -> {
                setBadgeStyle(rowVoiceStatus, VoiceDownloadService.latestStatus, iosOrange)
                btnVoiceSetup.text = "Nara SAR Model ဒေါင်းလုဒ်လုပ်နေသည်…"
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = "DOWNLOADING…"
        if (::voiceCardStatus.isInitialized) voiceCardStatus.text = "DOWNLOADING…"
            }
            !hasStorage -> {
                setBadgeStyle(rowVoiceStatus, "Storage Permission လိုအပ်သည်", iosOrange)
                btnVoiceSetup.text = "3. Setup Offline Voice (Allow All Files Access)"
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = "STORAGE NEEDED"
            }
            hasModel && hasMic -> {
                setBadgeStyle(rowVoiceStatus, "✓ Offline Voice Ready", Color.parseColor("#4ADE80"))
                btnVoiceSetup.text = "✓ Nara SAR Voice Model အသင့်ရှိနေပါပြီ (Offline Ready)"
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = "READY ✓"
            }
            hasModel -> {
                setBadgeStyle(rowVoiceStatus, "Model ရှိပြီး — Mic Permission လိုအပ်သည်", iosOrange)
                btnVoiceSetup.text = "✓ Model တွေ့ရှိပြီး — Mic Permission ဖွင့်ပါ"
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = "MIC NEEDED"
            }
            else -> {
                setBadgeStyle(rowVoiceStatus, VoiceDownloadService.latestStatus, Color.LTGRAY)
                btnVoiceSetup.text = "3. Setup Offline Voice (Download Model)"
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = "≈366 MB"
            }
        }
    }

    private fun handleVoiceSetupClick() {
        // ၁။ Microphone Permission ကို အရင်ဆုံး တောင်းမည်
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            val prefs = getSharedPreferences("velora_perm_prefs", MODE_PRIVATE)
            val askedBefore = prefs.getBoolean("asked_mic", false)
            if (askedBefore &&
                !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            ) {
                openAppInfoForRestrictedUnblock()
            } else {
                prefs.edit().putBoolean("asked_mic", true).apply()
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC_PERMISSION)
            }
            return
        }

        // ၂။ Notification Permission (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, false)
        ) {
            getPreferences(MODE_PRIVATE).edit()
                .putBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, true).apply()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATION_PERMISSION)
            return
        }

        // ၃။ Storage Access (All Files Access)
        if (!hasStorageAccess()) {
            requestStorageAccess()
            return
        }

        if (voiceEngine.isModelCachedOnDevice()) {
            setBadgeStyle(rowVoiceStatus, "✓ Ready", Color.parseColor("#4ADE80"))
            refreshAllStatuses()
            return
        }

        // ၄။ Background Download စတင်ခြင်း
        startVoiceDownloadService()
    }

    private fun openAppInfoForRestrictedUnblock() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        )
        try {
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_SETTINGS))
        }
    }

    private fun startVoiceDownloadService() {
        val intent = Intent(this, VoiceDownloadService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        setBadgeStyle(rowVoiceStatus, "Nara SAR Model ဒေါင်းလုဒ် စတင်နေသည်…", iosOrange)
        btnVoiceSetup.text = "Nara SAR Model ဒေါင်းလုဒ်လုပ်နေသည်…"
    }

    @Deprecated("Deprecated in Android API 23; retained for compatibility with this setup flow")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_STORAGE_PERMISSION -> {
                pendingVoiceSetupAfterStorage = false
                if (grantResults.isNotEmpty() &&
                    grantResults.all { it == PackageManager.PERMISSION_GRANTED }
                ) {
                    handleVoiceSetupClick()
                } else {
                    refreshVoiceButtonStatus()
                }
            }
            REQUEST_MIC_PERMISSION -> {
                if (grantResults.isNotEmpty() &&
                    grantResults.all { it == PackageManager.PERMISSION_GRANTED }
                ) {
                    handleVoiceSetupClick()
                } else {
                    refreshAllStatuses()
                }
            }
            REQUEST_NOTIFICATION_PERMISSION -> {
                if (grantResults.isNotEmpty() &&
                    grantResults.all { it == PackageManager.PERMISSION_GRANTED }
                ) {
                    handleVoiceSetupClick()
                } else {
                    refreshAllStatuses()
                }
            }
        }
    }

    private fun createInfoNote(message: String): TextView {
        return TextView(this).apply {
            text = message
            textSize = 12.5f
            setLineSpacing(dp(3).toFloat(), 1.0f)
            setTextColor(secondaryTextColor)
            setBackgroundColor(
                if (isDarkTheme) Color.parseColor("#252528") else Color.parseColor("#F8F9FA")
            )
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
    }

    private fun createDivider(): View {
        return View(this).apply {
            setBackgroundColor(Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply {
                topMargin = dp(12)
                bottomMargin = dp(12)
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        if (::voiceEngine.isInitialized) voiceEngine.release()
        super.onDestroy()
    }

    private companion object {
        const val REQUEST_MIC_PERMISSION = 1001
        const val REQUEST_NOTIFICATION_PERMISSION = 1002
        const val REQUEST_STORAGE_PERMISSION = 1003
        const val KEY_NOTIFICATION_PERMISSION_ASKED = "notification_permission_asked"
    }
}
