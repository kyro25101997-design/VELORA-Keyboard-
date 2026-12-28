package com.velora.keyboard

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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
import com.velora.keyboard.prefs.KeyboardPrefs

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showInputMethodPicker()
            }
        }

        val currentScale = KeyboardPrefs.getHeightScale(this)
        val heightLabel = TextView(this).apply {
            text = "Key Height (ခလုတ်အမြင့်): $currentScale%"
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 40, 0, 12)
        }

        val heightSlider = SeekBar(this).apply {
            max = 60
            progress = currentScale - 80
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val newScale = progress + 80
                    heightLabel.text = "Key Height (ခလုတ်အမြင့်): $newScale%"
                    KeyboardPrefs.setHeightScale(this@MainActivity, newScale)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val switchHaptic = Switch(this).apply {
            text = "Haptic Vibration (ခလုတ်နှိပ်ချိန် တုန်ခါမှု)"
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = KeyboardPrefs.isHapticEnabled(this@MainActivity)
            setPadding(0, 36, 0, 16)
            setOnCheckedChangeListener { _, isChecked ->
                KeyboardPrefs.setHapticEnabled(this@MainActivity, isChecked)
            }
        }

        val switchSound = Switch(this).apply {
            text = "iOS Touch Sound (ခလုတ်နှိပ်သံ)"
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            isChecked = KeyboardPrefs.isSoundEnabled(this@MainActivity)
            setPadding(0, 16, 0, 36)
            setOnCheckedChangeListener { _, isChecked ->
                KeyboardPrefs.setSoundEnabled(this@MainActivity, isChecked)
            }
        }

        val testBoxBg = GradientDrawable().apply {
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
            background = testBoxBg
        }

        layout.addView(title)
        layout.addView(btnEnable)
        layout.addView(btnSelect)
        layout.addView(heightLabel)
        layout.addView(heightSlider)
        layout.addView(switchHaptic)
        layout.addView(switchSound)
        layout.addView(testInput)

        scrollView.addView(layout)
        setContentView(scrollView)
    }
}
