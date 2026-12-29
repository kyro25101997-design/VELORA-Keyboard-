package com.velora.keyboard

import android.app.Application
import com.velora.keyboard.diagnostic.ErrorDiagnostic

class VeloraApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                ErrorDiagnostic.record(this, "Uncaught exception on thread: ${thread.name}", error)
            }
            previousHandler?.uncaughtException(thread, error)
        }
    }
}
