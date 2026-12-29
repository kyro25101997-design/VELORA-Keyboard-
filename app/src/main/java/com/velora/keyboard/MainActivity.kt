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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ErrorDiagnosticLogger.init(this)
        voiceEngine = NaraSarEngine(this)

        val scrollView = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#101827"))
            isFillViewport = true
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(56, 64, 56, 64)
        }

        // iOS Large Header with Squircle App Logo
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(20))
        }
        val appLogoView = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply {
                marginEnd = dp(14)
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(13).toFloat())
                }
            }
            clipToOutline = true
        }
        val headerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val headerTitle = TextView(this).apply {
            text = "VELORA Keyboard"
            textSize = 26f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(primaryTextColor)
        }
        val headerSub = TextView(this).apply {
            text = AppStrings.appSubtitle(this@MainActivity)
            textSize = 13.5f
            setTextColor(secondaryTextColor)
            setPadding(0, dp(2), 0, 0)
        }
        headerTextCol.addView(headerTitle)
        headerTextCol.addView(headerSub)
        headerRow.addView(appLogoView)
        headerRow.addView(headerTextCol)

        val btnEnable = Button(this).apply {
            text = AppStrings.btnEnableIme(this@MainActivity)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }

        val btnSelect = Button(this).apply {
            text = AppStrings.btnSelectIme(this@MainActivity)
            setOnClickListener {
                val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                manager.showInputMethodPicker()
            }
        }

        val btnAppInfo = Button(this).apply {
            text = "Step A — Open VELORA App Info"
            setOnClickListener { openAppInfoForRestrictedUnblock() }
        }

        btnOtpAccess = Button(this).apply {
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                    text = "Notification Access Settings မဖွင့်နိုင်ပါ"
                }
            }
        }
        refreshOtpAccessButtonStatus()

        btnVoiceSetup = Button(this).apply {
            setOnClickListener { handleVoiceSetupClick() }
        }
        rowVoiceStatus = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(20, 12, 20, 12)
            setBackgroundColor(Color.parseColor("#263449"))
        }
        refreshAllStatuses()

        val langRow = Button(this).apply {
            text = "${AppStrings.lblUiLanguage(this@MainActivity)}: ${KeyboardPrefs.getUiLang(this@MainActivity).label}"
            setOnClickListener {
                val nextLang = KeyboardPrefs.getUiLang(this@MainActivity).next()
                KeyboardPrefs.setUiLang(this@MainActivity, nextLang)
                recreate()
            }
        }

        val currentScale = KeyboardPrefs.getHeightScale(this)
        val heightLabel = TextView(this).apply {
            text = "${AppStrings.lblKeyHeight(this@MainActivity)}: $currentScale%"
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 40, 0, 12)
        }

        val heightSlider = SeekBar(this).apply {
            max = 60
            progress = (currentScale - 80).coerceIn(0, 60)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    val newScale = progress + 80
                    heightLabel.text = "Key Height (ခလုတ်အမြင့်): $newScale%"
                    KeyboardPrefs.setHeightScale(this@MainActivity, newScale)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }

        val switchHaptic = Switch(this).apply {
            text = AppStrings.lblHaptic(this@MainActivity)
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = KeyboardPrefs.isHapticEnabled(this@MainActivity)
            setPadding(0, 36, 0, 16)
            setOnCheckedChangeListener { _, checked ->
                KeyboardPrefs.setHapticEnabled(this@MainActivity, checked)
            }
        }

        val switchSound = Switch(this).apply {
            text = AppStrings.lblSound(this@MainActivity)
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = KeyboardPrefs.isSoundEnabled(this@MainActivity)
            setPadding(0, 16, 0, 36)
            setOnCheckedChangeListener { _, checked ->
                KeyboardPrefs.setSoundEnabled(this@MainActivity, checked)
            }
        }

        val keyHintsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        val keyHintsTextColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val keyHintsTitle = TextView(this).apply {
            text = AppStrings.lblHints(this@MainActivity)
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        val keyHintsSubtitle = TextView(this).apply {
            text = "ခလုတ်အပေါ်ထောင့်တွင် ပါဠိဆင့်/ဂဏန်း အရိပ်အမြွက်ပြရန်"
            textSize = 12f
            setTextColor(secondaryTextColor)
            setPadding(0, dp(3), 0, 0)
        }
        keyHintsTextColumn.addView(keyHintsTitle)
        keyHintsTextColumn.addView(keyHintsSubtitle)
        val switchKeyHints = Switch(this).apply {
            isChecked = KeyboardPrefs.isShowHintsEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                KeyboardPrefs.setShowHintsEnabled(this@MainActivity, checked)
            }
        }
        keyHintsRow.addView(keyHintsTextColumn)
        keyHintsRow.addView(switchKeyHints)

        val testBoxBackground = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B"))
            cornerRadius = 24f
            setStroke(2, Color.parseColor("#38BDF8"))
        }

        val testInput = EditText(this).apply {
            hint = AppStrings.hintTestBox(this@MainActivity)
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            textSize = 16f
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setPadding(36, 28, 36, 28)
            background = testBoxBackground
        }

        layout.addView(headerRow)
        layout.addView(langRow)
        layout.addView(btnEnable)
        layout.addView(btnSelect)
        layout.addView(btnAppInfo)
        layout.addView(btnOtpAccess)
        layout.addView(createDivider())
        layout.addView(createInfoNote(
            "💡 ခလုတ်မှိန်နေပြီး ဖွင့်မရပါက လုပ်ဆောင်ရန်-\n" +
                "၁။ Step B ကို အရင်နှိပ်ပြီး VELORA OTP Auto-Catcher ကို တစ်ချက်ဖွင့်ကြည့်ပါ (Restricted setting စာတန်းပေါ်လာပါမည်)။\n" +
                "၂။ ဤနေရာသို့ ပြန်လာပြီး Step A (App Info) ကို နှိပ်ပါ။\n" +
                "၃။ စာမျက်နှာ အောက်ဆုံး (သို့မဟုတ် ညာဘက်အပေါ် ⋮) မှ 'Allow restricted settings' ကို ဖွင့်ပေးပြီး Step B ကို ပြန်ဖွင့်ပါ။"
        ))
        layout.addView(btnVoiceSetup)
        layout.addView(rowVoiceStatus)
        layout.addView(createDivider())
        layout.addView(createInfoNote(
            "💡 အသံဖြင့် စာရိုက်စနစ် အသုံးပြုပုံ-\n" +
                "• ခလုတ်ကို နှိပ်ပြီး Microphone နှင့် Storage ခွင့်ပြုချက် ပေးပါ။\n" +
                "• Model (366 MB) ကို Background မှ ဒေါင်းလုဒ်ဆွဲပေးမည်ဖြစ်၍ App ပိတ်ထားလည်း ဆက်ဒေါင်းနေပါမည်။\n" +
                "• Download/VELORA/models ထဲတွင် သိမ်းထားသောကြောင့် App ဖျက်ပြီး ပြန်သွင်းလျှင်ပင် ထပ်ဒေါင်းရန် မလိုပါ။"
        ))
        layout.addView(heightLabel)
        layout.addView(heightSlider)
        layout.addView(switchHaptic)
        layout.addView(switchSound)
        layout.addView(createDivider())
        layout.addView(keyHintsRow)
        layout.addView(testInput)

        val diagnosticButton = Button(this).apply {
            text = "Error & UI Health Diagnostic — နောက်ဆုံး 25 ခု ကြည့်ရန်"
            setOnClickListener { showErrorDiagnosticDialog() }
        }
        layout.addView(createDivider())
        layout.addView(diagnosticButton)

        scrollView.addView(layout)
        setContentView(scrollView)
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
            }
            !hasStorage -> {
                setBadgeStyle(rowVoiceStatus, "Storage Permission လိုအပ်သည်", iosOrange)
                btnVoiceSetup.text = "3. Setup Offline Voice (Allow All Files Access)"
            }
            hasModel && hasMic -> {
                setBadgeStyle(rowVoiceStatus, "✓ Offline Voice Ready", Color.parseColor("#4ADE80"))
                btnVoiceSetup.text = "✓ Nara SAR Voice Model အသင့်ရှိနေပါပြီ (Offline Ready)"
            }
            hasModel -> {
                setBadgeStyle(rowVoiceStatus, "Model ရှိပြီး — Mic Permission လိုအပ်သည်", iosOrange)
                btnVoiceSetup.text = "✓ Model တွေ့ရှိပြီး — Mic Permission ဖွင့်ပါ"
            }
            else -> {
                setBadgeStyle(rowVoiceStatus, VoiceDownloadService.latestStatus, Color.LTGRAY)
                btnVoiceSetup.text = "3. Setup Offline Voice (Download Model)"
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
