package com.velora.keyboard

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.IntentFilter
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
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger
import com.velora.keyboard.i18n.AppStrings
import com.velora.keyboard.i18n.UiLang
import com.velora.keyboard.otp.VeloraNotificationListener
import com.velora.keyboard.prefs.KeyboardPrefs
import com.velora.keyboard.prediction.CustomDictionaryManager
import com.velora.keyboard.voice.NaraSarEngine
import com.velora.keyboard.voice.VoiceDownloadService

class MainActivity : ComponentActivity() {

    private lateinit var voiceEngine: NaraSarEngine
    private lateinit var btnVoiceSetup: Button
    private lateinit var btnOtpAccess: Button
    private lateinit var rowVoiceStatus: TextView
    private var voiceReceiverRegistered = false
    private var voiceMicPermissionRequestPending = false
    private val voiceProgressReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshAllStatuses()
        }
    }
    private val iosOrange = Color.parseColor("#F59E0B")
    private val primaryTextColor = Color.parseColor("#F8FAFC")
    private val secondaryTextColor = Color.parseColor("#94A3B8")
    private val isDarkTheme = true
    private lateinit var enabledBadge: TextView
    private lateinit var activeBadge: TextView
    private lateinit var voiceCardStatus: TextView
    private lateinit var otpStatusShortcut: TextView
    private var customDictionaryManager: CustomDictionaryManager? = null
    private var customWordsRefresh: (() -> Unit)? = null

    private val saveCustomWordsFile = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val manager = customDictionaryManager ?: CustomDictionaryManager(this)
            val ownsManager = customDictionaryManager == null
            try {
                val output = contentResolver.openOutputStream(uri)
                if (output == null) Toast.makeText(this, "Unable to save JSON file", Toast.LENGTH_SHORT).show()
                else {
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(manager.exportJson()) }
                    Toast.makeText(this, "Custom words saved", Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                Toast.makeText(this, "Unable to save JSON file", Toast.LENGTH_SHORT).show()
            } finally {
                if (ownsManager) manager.close()
            }
        }
    }

    private val loadCustomWordsFile = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) try {
            val json = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            if (json.isNullOrBlank()) Toast.makeText(this, "Invalid or empty JSON file", Toast.LENGTH_SHORT).show()
            else {
                val manager = customDictionaryManager ?: CustomDictionaryManager(this)
                val ownsManager = customDictionaryManager == null
                val count = manager.importJson(json)
                if (count > 0) {
                    customWordsRefresh?.invoke()
                    Toast.makeText(this, "Loaded $count custom entries", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this, "No valid custom entries found", Toast.LENGTH_SHORT).show()
                if (ownsManager) manager.close()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to load JSON file", Toast.LENGTH_SHORT).show()
        }
    }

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
        val appLogo = ImageView(this).apply {
            setImageResource(R.drawable.velora_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = AppStrings.text(this@MainActivity, "app_title")
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                marginEnd = dp(10)
            }
        }
        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        titleColumn.addView(TextView(this).apply {
            text = AppStrings.text(this@MainActivity, "app_title")
            textSize = 23f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        titleColumn.addView(TextView(this).apply {
            text = AppStrings.appSubtitle(this@MainActivity)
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
            contentDescription = AppStrings.text(this@MainActivity, "open_picker")
            setOnClickListener { showInputPicker() }
        }
        topBar.addView(appLogo)
        topBar.addView(titleColumn)
        topBar.addView(pickerButton)
        content.addView(topBar)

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
            text = AppStrings.text(this@MainActivity, "quick_control")
            textSize = 11f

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
            Triple("CUSTOM WORDS", "✎", intArrayOf(Color.parseColor("#F472B6"), Color.parseColor("#DB2777"))),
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
            { showCustomWordsDialog() },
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

        val diagnosticsCard = TextView(this).apply {
            text = AppStrings.text(this@MainActivity, "diagnostics")
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = roundedBackground("#172235", 14, "#334155")
            isClickable = true
            isFocusable = true
            setOnClickListener { showDiagnosticLogViewer() }
        }
        content.addView(diagnosticsCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(3); bottomMargin = dp(10) })

        val testTitle = TextView(this).apply {
            text = AppStrings.text(this@MainActivity, "live_test")
            textSize = 11f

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
            text = AppStrings.text(this@MainActivity, "footer")
            textSize = 10.5f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, dp(17), 0, dp(4))
        }
        content.addView(footer)

        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        handleVoiceMicPermissionIntent(intent)

        // Keep the existing service-status plumbing alive for the new voice card.
        btnVoiceSetup = Button(this).apply { visibility = View.GONE }
        rowVoiceStatus = TextView(this).apply { visibility = View.GONE }
        refreshAllStatuses()
        refreshKeyboardStatusBadges()
    }

    private fun showDiagnosticLogViewer() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            setBackgroundColor(Color.parseColor("#0B1220"))
        }
        val title = TextView(this).apply {
            text = AppStrings.text(this@MainActivity, "diagnostic_log_viewer")
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            setPadding(0, 0, 0, dp(12))
        }
        val categories = listOf("ALL", "CRASH", "UI", "LAYOUT", "DICTIONARY", "CANDIDATE", "VOICE", "MEMORY", "PERFORMANCE")
        val filter = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_item,
                categories
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        val logText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextIsSelectable(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val logScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackground(roundedBackground("#111C2D", 12, "#26364B"))
            addView(logText, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        panel.addView(title)
        panel.addView(filter, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(44)
        ).apply { bottomMargin = dp(8) })
        panel.addView(logScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        var dialog: AlertDialog? = null
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        fun actionButton(label: String, color: String, click: () -> Unit) = Button(this).apply {
            text = label
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            background = roundedBackground(color, 10, "#334155")
            setOnClickListener { click() }
        }
        val copy = actionButton(AppStrings.text(this, "copy_all_logs"), "#1E293B") {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(
                "VELORA Diagnostic Logs", ErrorDiagnosticLogger.getAllLogs(this@MainActivity)
            ))
            Toast.makeText(this, AppStrings.text(this, "logs_copied"), Toast.LENGTH_SHORT).show()
        }
        val clear = actionButton(AppStrings.text(this, "clear_logs"), "#7F1D1D") {
            AlertDialog.Builder(this)
                .setMessage(AppStrings.text(this, "clear_logs_confirm"))
                .setNegativeButton(AppStrings.text(this, "cancel"), null)
                .setPositiveButton(AppStrings.text(this, "clear_logs")) { _, _ ->
                    ErrorDiagnosticLogger.clearAll(this)
                    logText.text = ErrorDiagnosticLogger.getAllLogs(this)
                }
                .show()
        }
        val close = actionButton(AppStrings.text(this, "close"), "#1E293B") { dialog?.dismiss() }
        actions.addView(copy, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(5) })
        actions.addView(clear, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(5) })
        actions.addView(close, LinearLayout.LayoutParams(0, dp(44), 0.75f))
        panel.addView(actions)

        fun refreshLogs(category: String? = null) {
            logText.text = ErrorDiagnosticLogger.getAllLogs(this, category)
            logScroll.post { logScroll.scrollTo(0, 0) }
        }
        dialog = AlertDialog.Builder(this).setView(panel).create()
        filter.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                refreshLogs(categories.getOrNull(position)?.takeUnless { it == "ALL" })
            }
        }
        refreshLogs()
        dialog?.show()
        dialog?.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog?.window?.setLayout(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.MATCH_PARENT
        )
    }

    private fun showCustomWordsDialog() {
        val manager = CustomDictionaryManager(this)
        customDictionaryManager = manager
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(12))
        }
        fun createSpinnerAdapter(items: List<String>): ArrayAdapter<String> =
            object : ArrayAdapter<String>(this@MainActivity, android.R.layout.simple_spinner_item, items) {
                private fun styledText(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    return (convertView as? TextView ?: TextView(this@MainActivity)).apply {
                        text = items[position]
                        textSize = 14f
                        setTextColor(Color.parseColor("#F8FAFC"))
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(12), dp(8), dp(12), dp(8))
                        background = roundedBackground("#172235", 10, "#334155")
                    }
                }
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                    styledText(position, convertView, parent)
                override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                    styledText(position, convertView, parent)
            }
        val languageSpinner = Spinner(this).apply {
            adapter = createSpinnerAdapter(listOf(
                AppStrings.text(this@MainActivity, "custom_words_language_my"),
                AppStrings.text(this@MainActivity, "custom_words_language_pali"),
                AppStrings.text(this@MainActivity, "custom_words_language_en")
            ))
            background = roundedBackground("#172235", 10, "#334155")
        }
        val typeSpinner = Spinner(this).apply {
            adapter = createSpinnerAdapter(listOf(
                AppStrings.text(this@MainActivity, "custom_words_direct"),
                AppStrings.text(this@MainActivity, "custom_words_shortcut")
            ))
            background = roundedBackground("#172235", 10, "#334155")
        }
        fun addLabel(value: String): TextView {
            val label = TextView(this).apply {
                text = value
                textSize = 12f
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(0, dp(9), 0, dp(5))
            }
            content.addView(label)
            return label
        }
        fun createInput(hint: String, multiline: Boolean = false): EditText =
            EditText(this).apply {
                this.hint = hint
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#64748B"))
                textSize = 14f
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = roundedBackground("#172235", 12, "#334155")
                inputType = if (multiline) {
                    android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                } else {
                    android.text.InputType.TYPE_CLASS_TEXT
                }
                if (multiline) {
                    minLines = 2
                    maxLines = 4
                    gravity = Gravity.TOP or Gravity.START
                }
            }

        addLabel(AppStrings.text(this, "custom_words_language_label"))
        content.addView(languageSpinner, LinearLayout.LayoutParams(-1, dp(48)))
        addLabel(AppStrings.text(this, "custom_words_type_label"))
        content.addView(typeSpinner, LinearLayout.LayoutParams(-1, dp(48)))
        addLabel(AppStrings.text(this, "custom_words_key_label"))
        val keyInput = createInput(AppStrings.text(this, "custom_words_word_hint"))
        content.addView(keyInput, LinearLayout.LayoutParams(-1, -2))
        val phraseLabel = addLabel(AppStrings.text(this, "custom_words_phrase_label"))
        val phraseInput = createInput(AppStrings.text(this, "custom_words_phrase_hint"), multiline = true)
        content.addView(phraseInput, LinearLayout.LayoutParams(-1, -2))

        val entriesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun refreshEntries() {
            entriesContainer.removeAllViews()
            val entries = manager.listEntries()
            if (entries.isEmpty()) {
                entriesContainer.addView(TextView(this).apply {
                    text = AppStrings.text(this@MainActivity, "custom_words_empty")
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(8), 0, dp(8))
                })
                return
            }
            entries.forEach { entry ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(5), 0, dp(5))
                }
                val languageLabel = when (entry.language) {
                    CustomDictionaryManager.LANGUAGE_PALI -> AppStrings.text(this@MainActivity, "custom_words_language_pali")
                    CustomDictionaryManager.LANGUAGE_ENGLISH -> AppStrings.text(this@MainActivity, "custom_words_language_en")
                    else -> AppStrings.text(this@MainActivity, "custom_words_language_my")
                }
                row.addView(TextView(this).apply {
                    text = "$languageLabel · ${entry.key}  →  ${entry.phrase}"
                    textSize = 12f
                    setTextColor(Color.parseColor("#E2E8F0"))
                    maxLines = 3
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(Button(this).apply {
                    text = AppStrings.text(this@MainActivity, "custom_words_delete")
                    textSize = 9f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#F8FAFC"))
                    background = roundedBackground("#1E293B", 10, "#334155")
                    setOnClickListener {
                        manager.delete(entry.key, entry.language)
                        refreshEntries()
                    }
                }, LinearLayout.LayoutParams(-2, dp(38)))
                entriesContainer.addView(row)
                entriesContainer.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor("#26364B"))
                }, LinearLayout.LayoutParams(-1, dp(1)))
            }
        }

        val addButton = Button(this).apply {
            text = AppStrings.text(this@MainActivity, "custom_words_add")
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = roundedBackground("#2563EB", 12)
            setOnClickListener {
                val key = keyInput.text.toString()
                val language = when (languageSpinner.selectedItemPosition) {
                    1 -> CustomDictionaryManager.LANGUAGE_PALI
                    2 -> CustomDictionaryManager.LANGUAGE_ENGLISH
                    else -> CustomDictionaryManager.LANGUAGE_MYANMAR
                }
                val shortcut = typeSpinner.selectedItemPosition == 1
                val saved = if (shortcut) {
                    manager.addShortcut(key, phraseInput.text.toString(), language)
                } else {
                    manager.addCustomWord(key, language)
                }
                if (!saved) {
                    Toast.makeText(this@MainActivity, AppStrings.text(this@MainActivity, "custom_words_invalid"), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                keyInput.text.clear()
                phraseInput.text.clear()
                refreshEntries()
                Toast.makeText(this@MainActivity, AppStrings.text(this@MainActivity, "custom_words_added"), Toast.LENGTH_SHORT).show()
            }
        }
        content.addView(addButton, LinearLayout.LayoutParams(-1, dp(46)).apply {
            topMargin = dp(10)
        })

        val transferRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val exportButton = Button(this).apply {
            text = AppStrings.text(this@MainActivity, "custom_words_export")
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            background = roundedBackground("#1E293B", 10, "#334155")
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("VELORA Custom Words", manager.exportJson()))
                Toast.makeText(this@MainActivity, AppStrings.text(this@MainActivity, "custom_words_exported"), Toast.LENGTH_SHORT).show()
            }
        }
        val importButton = Button(this).apply {
            text = AppStrings.text(this@MainActivity, "custom_words_import")
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            background = roundedBackground("#1E293B", 10, "#334155")
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                val json = clipboard.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(this@MainActivity)
                    ?.toString()
                if (json.isNullOrBlank()) {
                    Toast.makeText(this@MainActivity, AppStrings.text(this@MainActivity, "custom_words_clipboard_empty"), Toast.LENGTH_SHORT).show()
                } else {
                    val count = manager.importJson(json)
                    if (count > 0) {
                        refreshEntries()
                        Toast.makeText(
                            this@MainActivity,
                            AppStrings.text(this@MainActivity, "custom_words_imported").replace("%COUNT%", count.toString()),
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(this@MainActivity, AppStrings.text(this@MainActivity, "custom_words_invalid"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        transferRow.addView(exportButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        transferRow.addView(importButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(6) })
        content.addView(transferRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        val fileTransferRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fileTransferRow.addView(Button(this).apply {
            text = "Save .json File"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            background = roundedBackground("#14532D", 10, "#166534")
            setOnClickListener { saveCustomWordsFile.launch("velora_custom_words.json") }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        fileTransferRow.addView(Button(this).apply {
            text = "Load .json File"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            background = roundedBackground("#1D4ED8", 10, "#1E40AF")
            setOnClickListener { loadCustomWordsFile.launch(arrayOf("application/json", "text/*")) }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(6) })
        content.addView(fileTransferRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        addLabel(AppStrings.text(this, "custom_words_title"))
        content.addView(entriesContainer, LinearLayout.LayoutParams(-1, -2))
        typeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                val shortcut = position == 1
                val phraseVisibility = if (shortcut) View.VISIBLE else View.GONE
                phraseLabel.visibility = phraseVisibility
                phraseInput.visibility = phraseVisibility
                keyInput.hint = AppStrings.text(
                    this@MainActivity,
                    if (shortcut) "custom_words_shortcut_hint" else "custom_words_word_hint"
                )
            }
        }

        val initialShortcut = typeSpinner.selectedItemPosition == 1
        phraseLabel.visibility = if (initialShortcut) View.VISIBLE else View.GONE
        phraseInput.visibility = if (initialShortcut) View.VISIBLE else View.GONE

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(content)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(AppStrings.text(this, "custom_words_title"))
            .setView(scroll)
            .setNegativeButton(AppStrings.text(this, "close"), null)
            .create()
        customWordsRefresh = ::refreshEntries
        dialog.setOnDismissListener {
            customWordsRefresh = null
            if (customDictionaryManager === manager) customDictionaryManager = null
            manager.close()
        }
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(roundedBackground("#121D2E", 18, "#334155"))
            dialog.findViewById<TextView>(resources.getIdentifier("alertTitle", "id", "android"))
                ?.setTextColor(Color.parseColor("#F8FAFC"))
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
                setTextColor(Color.parseColor("#38BDF8"))
                typeface = Typeface.DEFAULT_BOLD
            }
        }
        refreshEntries()
        dialog.show()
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
            contentDescription = AppStrings.text(this@MainActivity, "card_$label")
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
            text = AppStrings.text(context, "card_$label")
            textSize = 10.5f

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

    private fun isKeyboardEnabled(): Boolean {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        return imm.enabledInputMethodList.any { it.packageName == packageName }
    }

    private fun isKeyboardActive(): Boolean {
        val currentIme = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD
        ).orEmpty()
        return currentIme.startsWith("$packageName/") || currentIme.contains(packageName)
    }

    private fun showInputPicker() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
    }

    private fun refreshKeyboardStatusBadges() {
        val enabled = isKeyboardEnabled()
        val active = isKeyboardActive()

        if (::enabledBadge.isInitialized) {
            enabledBadge.text = AppStrings.text(this, if (enabled) "enabled" else "not_enabled")
            enabledBadge.setTextColor(
                if (enabled) Color.parseColor("#86EFAC") else Color.parseColor("#FBBF24")
            )
        }
        if (::activeBadge.isInitialized) {
            activeBadge.text = AppStrings.text(this, if (active) "active" else "not_active")
            activeBadge.setTextColor(
                if (active) Color.parseColor("#86EFAC") else Color.parseColor("#FBBF24")
            )
        }
        if (::otpStatusShortcut.isInitialized) {
            val listeners = Settings.Secure.getString(
                contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            val component = ComponentName(
                this,
                VeloraNotificationListener::class.java
            ).flattenToString()
            val allowed = listeners.split(':').any { it.equals(component, ignoreCase = true) }
            otpStatusShortcut.text = AppStrings.text(this, if (allowed) "otp_enabled" else "otp_enable")
        }
    }

    private fun showThemeDialog() {
        val modes = listOf(
            KeyboardPrefs.MODE_AUTO to AppStrings.text(this, "theme_auto"),
            KeyboardPrefs.MODE_IOS_LIGHT to AppStrings.text(this, "theme_light"),
            KeyboardPrefs.MODE_IOS_DARK to AppStrings.text(this, "theme_dark"),
            KeyboardPrefs.MODE_LIQUID_GLASS to AppStrings.text(this, "theme_liquid")
        )
        val current = KeyboardPrefs.getThemeMode(this)
        AlertDialog.Builder(this)
            .setTitle(AppStrings.text(this, "theme_title"))
            .setSingleChoiceItems(modes.map { it.second }.toTypedArray(), modes.indexOfFirst { it.first == current }) { dialog, which ->
                KeyboardPrefs.setThemeMode(this, modes[which].first)
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton(AppStrings.text(this, "cancel"), null)
            .show()
    }

    private fun showLanguageDialog() {
        val languages = UiLang.entries.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(AppStrings.text(this, "language_title"))
            .setSingleChoiceItems(languages.map { lang -> when (lang) { UiLang.AUTO -> AppStrings.text(this, "language_auto"); UiLang.MYANMAR -> AppStrings.text(this, "language_my"); UiLang.ENGLISH -> AppStrings.text(this, "language_en") } }.toTypedArray(), languages.indexOf(KeyboardPrefs.getUiLang(this))) { dialog, which ->
                KeyboardPrefs.setUiLang(this, languages[which])
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton(AppStrings.text(this, "cancel"), null)
            .show()
    }

    private fun showOptionsDialog() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(4))
        }
        val heightText = TextView(this).apply {
            text = "${AppStrings.text(this@MainActivity, "key_height")}: ${KeyboardPrefs.getHeightScale(this@MainActivity)}%"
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
                    heightText.text = "${AppStrings.text(this@MainActivity, "key_height")}: ${value}%"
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
        addSwitch(AppStrings.text(this, "haptic"), KeyboardPrefs.isHapticEnabled(this)) { KeyboardPrefs.setHapticEnabled(this, it) }
        addSwitch(AppStrings.text(this, "sound"), KeyboardPrefs.isSoundEnabled(this)) { KeyboardPrefs.setSoundEnabled(this, it) }
        addSwitch(AppStrings.text(this, "hints"), KeyboardPrefs.isShowHintsEnabled(this)) { KeyboardPrefs.setShowHintsEnabled(this, it) }
        AlertDialog.Builder(this).setTitle(AppStrings.text(this, "options_title")).setView(panel)
            .setPositiveButton(AppStrings.text(this, "done"), null).show()
    }

    private fun showGuideDialog() {
        val guideText = AppStrings.guide(this)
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
            .setTitle(AppStrings.text(this, "guide_title")).setView(scrollView)
            .setPositiveButton(AppStrings.text(this, "guide_ok"), null).create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#1C1C1E"))
                cornerRadius = 16f * density
            })
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#0A84FF"))
        }
        dialog.show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceMicPermissionIntent(intent)
    }

    private fun handleVoiceMicPermissionIntent(intent: Intent?) {
        if (intent?.action != ACTION_REQUEST_VOICE_MIC_PERMISSION) return
        voiceMicPermissionRequestPending = true
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            sendVoiceMicPermissionResult(true)
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_VOICE_MIC_PERMISSION)
        }
    }

    private fun sendVoiceMicPermissionResult(granted: Boolean) {
        sendBroadcast(Intent(ACTION_VOICE_MIC_PERMISSION_RESULT).setPackage(packageName)
            .putExtra(EXTRA_VOICE_MIC_GRANTED, granted))
        voiceMicPermissionRequestPending = false
        finish()
    }

    override fun onResume() {
        super.onResume()
        refreshKeyboardStatusBadges()
        if (::voiceEngine.isInitialized && ::btnVoiceSetup.isInitialized) {
            refreshAllStatuses()
            maybeCheckVoiceModelUpdate()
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
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshKeyboardStatusBadges()
    }

    override fun onPause() {
        if (voiceReceiverRegistered) {
            unregisterReceiver(voiceProgressReceiver)
            voiceReceiverRegistered = false
        }
        super.onPause()
    }

    private fun maybeCheckVoiceModelUpdate() {
        if (VoiceDownloadService.isDownloading || !hasStorageAccess() ||
            !voiceEngine.isModelCachedOnDevice() || !isWifiConnected()
        ) return
        val prefs = getSharedPreferences("velora_model_update_checks", MODE_PRIVATE)
        val lastCheck = prefs.getLong("voice_last_check", 0L)
        val now = System.currentTimeMillis()
        if (now - lastCheck < 12L * 60L * 60L * 1000L) return
        prefs.edit().putLong("voice_last_check", now).apply()
        try {
            val intent = Intent(this, VoiceDownloadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } catch (error: Exception) {
            ErrorDiagnosticLogger.logSilent("Automatic Nara SAR model update check could not start", error)
        }
    }

    private fun isWifiConnected(): Boolean {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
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
            AppStrings.text(this, "otp_access_enabled")
        } else {
            AppStrings.text(this, "otp_access_enable")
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
                setBadgeStyle(rowVoiceStatus, AppStrings.text(this, "voice_status_downloading"), iosOrange)
                btnVoiceSetup.text = AppStrings.text(this, "voice_status_downloading")
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = AppStrings.text(this, "voice_downloading_badge")

            }
            !hasStorage -> {
                setBadgeStyle(rowVoiceStatus, AppStrings.text(this, "voice_status_storage_required"), iosOrange)
                btnVoiceSetup.text = AppStrings.text(this, "voice_setup_storage")
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = AppStrings.text(this, "voice_storage_badge")
            }
            hasModel && hasMic -> {
                setBadgeStyle(rowVoiceStatus, AppStrings.text(this, "voice_status_ready"), Color.parseColor("#4ADE80"))
                btnVoiceSetup.text = AppStrings.text(this, "voice_setup_ready")
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = AppStrings.text(this, "voice_ready_badge")
            }
            hasModel -> {
                setBadgeStyle(rowVoiceStatus, AppStrings.text(this, "voice_status_mic_required"), iosOrange)
                btnVoiceSetup.text = AppStrings.text(this, "voice_setup_mic")
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = AppStrings.text(this, "voice_mic_badge")
            }
            else -> {
                setBadgeStyle(rowVoiceStatus, AppStrings.text(this, "voice_model_required"), Color.LTGRAY)
                btnVoiceSetup.text = AppStrings.text(this, "voice_setup_download")
            if (::voiceCardStatus.isInitialized) voiceCardStatus.text = AppStrings.text(this, "voice_model_size_badge")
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
            setBadgeStyle(rowVoiceStatus, AppStrings.text(this, "voice_status_model_ready"), Color.parseColor("#4ADE80"))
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
        setBadgeStyle(rowVoiceStatus, AppStrings.text(this, "voice_download_start_status"), iosOrange)
        btnVoiceSetup.text = AppStrings.text(this, "voice_status_downloading")
    }

    @Deprecated("Deprecated in Android API 23; retained for compatibility with this setup flow")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_STORAGE_PERMISSION -> refreshVoiceButtonStatus()
            REQUEST_MIC_PERMISSION -> refreshAllStatuses()
            REQUEST_VOICE_MIC_PERMISSION -> {
                refreshAllStatuses()
                if (voiceMicPermissionRequestPending) {
                    sendVoiceMicPermissionResult(
                        grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                    )
                }
            }
            REQUEST_NOTIFICATION_PERMISSION -> refreshAllStatuses()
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
        const val REQUEST_VOICE_MIC_PERMISSION = 1004
        const val ACTION_VOICE_MIC_PERMISSION_RESULT = "com.velora.keyboard.ACTION_VOICE_MIC_PERMISSION_RESULT"
        const val EXTRA_VOICE_MIC_GRANTED = "voice_mic_granted"
        const val KEY_NOTIFICATION_PERMISSION_ASKED = "notification_permission_asked"
    }
}
