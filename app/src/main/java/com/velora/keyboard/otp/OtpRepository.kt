package com.velora.keyboard.otp

object OtpRepository {
    private var latestOtp: String? = null
    private var timestamp: Long = 0L
    private const val OTP_EXPIRY_MS = 2 * 60 * 1000L

    var onOtpChanged: ((String?) -> Unit)? = null

    @Synchronized
    fun setOtp(code: String?) {
        val cleaned = code?.trim()?.takeIf { it.isNotEmpty() && it != "123456" }
        latestOtp = cleaned
        timestamp = if (cleaned != null) System.currentTimeMillis() else 0L
        onOtpChanged?.invoke(latestOtp)
    }

    @Synchronized
    fun submitCandidateText(rawText: String?) {
        val extracted = OtpExtractor.extractOtp(rawText) ?: return
        setOtp(extracted)
    }

    @Synchronized
    fun getValidOtp(): String? {
        val current = latestOtp ?: return null
        if (System.currentTimeMillis() - timestamp >= OTP_EXPIRY_MS) {
            clearOtp()
            return null
        }
        return current
    }

    @Synchronized
    fun getActiveOtp(): String? = getValidOtp()

    @Synchronized
    fun consumeOtp() = clearOtp()

    @Synchronized
    fun clearOtp() {
        if (latestOtp != null) {
            latestOtp = null
            timestamp = 0L
            onOtpChanged?.invoke(null)
        }
    }
}