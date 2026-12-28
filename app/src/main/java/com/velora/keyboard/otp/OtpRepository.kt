package com.velora.keyboard.otp

object OtpRepository {
    private const val OTP_TTL_MS = 3 * 60 * 1000L

    @Volatile
    private var latestOtp: String? = null

    @Volatile
    private var capturedAtMillis: Long = 0L

    @Volatile
    var onOtpReceived: ((String) -> Unit)? = null

    @Synchronized
    fun submitCandidateText(rawText: String?) {
        val code = OtpExtractor.extractOtp(rawText) ?: return
        latestOtp = code
        capturedAtMillis = System.currentTimeMillis()
        onOtpReceived?.invoke(code)
    }

    @Synchronized
    fun getActiveOtp(): String? {
        val code = latestOtp ?: return null
        if (System.currentTimeMillis() - capturedAtMillis >= OTP_TTL_MS) {
            clearLocked()
            return null
        }
        return code
    }

    @Synchronized
    fun consumeOtp() {
        clearLocked()
    }

    @Synchronized
    private fun clearLocked() {
        latestOtp = null
        capturedAtMillis = 0L
    }
}
