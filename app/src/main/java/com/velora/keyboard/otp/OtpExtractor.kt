package com.velora.keyboard.otp

object OtpExtractor {

    private val contextKeywords = listOf(
        "otp", "one-time", "one time", "code", "verify", "verification",
        "passcode", "pin", "login", "auth", "2fa", "security", "confirm",
        "activation", "ကုဒ်", "အတည်ပြု", "လျှို့ဝှက်", "နံပါတ်"
    )

    // Accept explicit OTP labels and short provider prefixes such as G-123456,
    // but never arbitrary words (for example, "is 123456").
    private val prefixedOtpRegex =
        Regex("""\b(?:OTP|PIN|CODE|AUTH|VERIFICATION|[A-Z])[-:\s]+(\d{4,8})\b""", RegexOption.IGNORE_CASE)

    private val providerHyphenOtpRegex =
        Regex("""\b[A-Z]-(\d{4,8})\b""", RegexOption.IGNORE_CASE)

    private val hyphenOtpRegex =
        Regex("""(?<!\d)(\d{3,4}-\d{3,4})(?!\d)""")

    private val numericOtpRegex =
        Regex("""(?<!\d)(\d{4,8})(?!\d)""")

    private val alphaNumOtpRegex =
        Regex("""\b(?=[A-Za-z0-9]{5,8}\b)(?=[A-Za-z0-9]*[A-Za-z])(?=[A-Za-z0-9]*\d)[A-Za-z0-9]{5,8}\b""")

    private val standaloneCodeRegex =
        Regex("""^[A-Za-z0-9-]{4,10}$""")

    private val myanmarDigits = "၀၁၂၃၄၅၆၇၈၉"
    private val westernDigits = "0123456789"

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            val index = myanmarDigits.indexOf(ch)
            append(if (index >= 0) westernDigits[index] else ch)
        }
    }

    /**
     * Extracts a likely OTP from notification, clipboard, or other candidate text.
     * Codes embedded in longer text require an explicit OTP label/context to avoid
     * capturing balances, phone numbers, dates, and unrelated numeric values.
     */
    fun extractOtp(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val text = normalizeDigits(rawText.trim())
        if (text.isEmpty()) return null

        providerHyphenOtpRegex.find(text)?.let { return it.groupValues[1] }

        if (standaloneCodeRegex.matches(text) && text.any(Char::isDigit)) {
            val digitsOnlyHyphenCode = text.matches(Regex("""\d{3,4}-\d{3,4}"""))
            return if (digitsOnlyHyphenCode) text.replace("-", "") else text
        }

        prefixedOtpRegex.find(text)?.let { return it.groupValues[1] }

        val hasContext = contextKeywords.any { text.contains(it, ignoreCase = true) }
        if (!hasContext) return null

        hyphenOtpRegex.find(text)?.let { return it.groupValues[1].replace("-", "") }
        numericOtpRegex.find(text)?.let { return it.groupValues[1] }
        alphaNumOtpRegex.find(text)?.let { return it.value }

        return null
    }
}
