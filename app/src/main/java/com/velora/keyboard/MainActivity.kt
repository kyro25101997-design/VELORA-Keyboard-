package com.velora.keyboard

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.velora.keyboard.prefs.KeyboardPrefs

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(56, 72, 56, 56)
            setBackgroundColor(Color.parseColor("#101827"))
        }

        val title = TextView(this).apply {
            text = "VELORA Keyboard"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 40)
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

        // ခလုတ်အမြင့် ချိန်ညှိရန် Slider ခေါင်းစဉ်
        val currentScale = KeyboardPrefs.getHeightScale(this)
        val heightLabel = TextView(this).apply {
            text = "Key Height (ခလုတ်အမြင့်): $currentScale%"
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, 56, 0, 16)
        }

        // Slider (SeekBar): 80% မှ 140% အထိ (max = 60 -> +80)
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

        layout.addView(title)
        layout.addView(btnEnable)
        layout.addView(btnSelect)
        layout.addView(heightLabel)
        layout.addView(heightSlider)
        setContentView(layout)
    }
}
