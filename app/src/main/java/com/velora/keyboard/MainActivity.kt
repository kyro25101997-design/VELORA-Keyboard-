package com.velora.keyboard

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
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
    private var pendingVoiceSetupAfterStorage = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

        val title = TextView(this).apply {
            text = "VELORA Keyboard"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 32)
        }

        val btnEnable = Button(this).apply {
            text = "1. Enable VELORA Keyboard"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }

        val btnSelect = Button(this).apply {
            text = "2. Select Input Method"
            setOnClickListener {
                val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                manager.showInputMethodPicker()
            }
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

        val currentScale = KeyboardPrefs.getHeightScale(this)
        val heightLabel = TextView(this).apply {
            text = "Key Height (ခလုတ်အမြင့်): $currentScale%"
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
            text = "Haptic Vibration (ခလုတ်နှိပ်ချိန် တုန်ခါမှု)"
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = KeyboardPrefs.isHapticEnabled(this@MainActivity)
            setPadding(0, 36, 0, 16)
            setOnCheckedChangeListener { _, checked ->
                KeyboardPrefs.setHapticEnabled(this@MainActivity, checked)
            }
        }

        val switchSound = Switch(this).apply {
            text = "iOS Touch Sound (ခလုတ်နှိပ်သံ)"
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = KeyboardPrefs.isSoundEnabled(this@MainActivity)
            setPadding(0, 16, 0, 36)
            setOnCheckedChangeListener { _, checked ->
                KeyboardPrefs.setSoundEnabled(this@MainActivity, checked)
            }
        }

        val testBoxBackground = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B"))
            cornerRadius = 24f
            setStroke(2, Color.parseColor("#38BDF8"))
        }

        val testInput = EditText(this).apply {
            hint = "ဒီနေရာကို နှိပ်ပြီး စမ်းရိုက်ကြည့်ပါ..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            textSize = 16f
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setPadding(36, 28, 36, 28)
            background = testBoxBackground
        }

        layout.addView(title)
        layout.addView(btnEnable)
        layout.addView(btnSelect)
        layout.addView(btnOtpAccess)
        layout.addView(btnVoiceSetup)
        layout.addView(rowVoiceStatus)
        layout.addView(heightLabel)
        layout.addView(heightSlider)
        layout.addView(switchHaptic)
        layout.addView(switchSound)
        layout.addView(testInput)

        scrollView.addView(layout)
        setContentView(scrollView)
    }

    override fun onResume() {
        super.onResume()
        if (::voiceEngine.isInitialized && ::btnVoiceSetup.isInitialized) {
            refreshAllStatuses()
            if (!voiceReceiverRegistered) {
                val filter = IntentFilter(VoiceDownloadService.ACTION_PROGRESS)
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(voiceProgressReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    registerReceiver(voiceProgressReceiver, filter)
                }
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
            hasModel && hasMic -> {
                setBadgeStyle(rowVoiceStatus, "✓ Offline Voice Ready", Color.parseColor("#4ADE80"))
                btnVoiceSetup.text = "✓ Nara SAR Voice Model အသင့်ရှိနေပါပြီ (Offline Ready)"
            }
            hasModel -> {
                setBadgeStyle(rowVoiceStatus, "Model ရှိပြီး — Mic Permission လိုအပ်သည်", iosOrange)
                btnVoiceSetup.text = "✓ Model တွေ့ရှိပြီး — Mic Permission ဖွင့်ပါ"
            }
            !hasStorage -> {
                setBadgeStyle(rowVoiceStatus, "Storage Permission လိုအပ်သည်", iosOrange)
                btnVoiceSetup.text = "3. Setup Offline Voice (Allow All Files Access)"
            }
            else -> {
                setBadgeStyle(rowVoiceStatus, VoiceDownloadService.latestStatus, Color.LTGRAY)
                btnVoiceSetup.text = "3. Setup Offline Voice (Download Model)"
            }
        }
    }

    private fun handleVoiceSetupClick() {
        if (voiceEngine.isModelCachedOnDevice()) {
            refreshAllStatuses()
            return
        }
        if (!hasStorageAccess()) {
            requestStorageAccess()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC_PERMISSION)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED &&
            !getPreferences(MODE_PRIVATE).getBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, false)
        ) {
            getPreferences(MODE_PRIVATE).edit()
                .putBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, true).apply()
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATION_PERMISSION
            )
            return
        }
        startVoiceDownloadService()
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
            REQUEST_NOTIFICATION_PERMISSION -> startVoiceDownloadService()
        }
    }

    override fun onDestroy() {
        if (::voiceEngine.isInitialized) voiceEngine.release()
        super.onDestroy()
    }

    private companion object {
        const val REQUEST_MIC_PERMISSION = 1001
        const val REQUEST_STORAGE_PERMISSION = 1002
        const val REQUEST_NOTIFICATION_PERMISSION = 1003
        const val KEY_NOTIFICATION_PERMISSION_ASKED = "notification_permission_asked"
    }
}
