package com.velora.keyboard

import android.app.Application
import com.velora.keyboard.diagnostic.ErrorDiagnosticLogger

class VeloraApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ErrorDiagnosticLogger.init(this)
    }
}
