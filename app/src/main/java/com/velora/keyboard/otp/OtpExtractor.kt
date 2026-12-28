package com.velora.keyboard.otp

object OtpExtractor {
    private val contextKeywords = listOf(
        "otp", "one-time password", "one time password", "verification code",
        "verify code", "security code", "authentication code", "login code",
        "passcode", "2fa code", "confirm code", "activation code",
        "အတည်ပြုကုဒ်", "လျှို့ဝှက်ကုဒ်", "otp ကုဒ်", "တစ်ခါသုံး"
    )

    private val prefixedOtpRegex = Regex(
        """\\b(?:G|FB|IG|TG|VB|WA|OTP)[-:\\s]+([0-9]{4,8})\\b""",
        RegexOption.IGNORE_CASE
    )
    private val hyphenOtpRegex =
        Regex("""(?<![0-9.+/])([0-9]{3,4}-[0-9]{3,4})(?![0-9.+/])""")
    private val strictNumericOtpRegex =
        Regex("""(?<![0-9.+/\\-])([0-9]{4,8})(?![0-9.+/\\-])""")

    private const val MYANMAR_DIGITS = "၀၁၂၃၄၅၆၇၈၉"
    private const val WESTERN_DIGITS = "0123456789"

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            val index = MYANMAR_DIGITS.indexOf(ch)
            append(if (index >= 0) WESTERN_DIGITS[index] else ch)
        }
    }

    private fun isLikelyYear(value: String): Boolean {
        if (value.length != 4) return false
        val number = value.toIntOrNull() ?: return false
        return number in 1990..2035
    }

    private fun isPhoneLike(value: String): Boolean =
        value.startsWith("09") && value.length >= 7

    fun extractOtp(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val text = normalizeDigits(rawText.trim())
        if (text.isEmpty()) return null

        prefixedOtpRegex.find(text)?.let { return it.groupValues[1] }

        if (text.matches(Regex("""[0-9]{4,8}"""))) {
            return text.takeUnless { isLikelyYear(it) || isPhoneLike(it) }
        }

        val hasStrongContext = contextKeywords.any {
            text.contains(it, ignoreCase = true)
        }
        if (!hasStrongContext) return null

        hyphenOtpRegex.find(text)?.let { match ->
            val code = match.groupValues[1].replace("-", "")
            if (!isLikelyYear(code) && !isPhoneLike(code)) return code
        }
        strictNumericOtpRegex.find(text)?.let { match ->
            val code = match.groupValues[1]
            if (!isLikelyYear(code) && !isPhoneLike(code)) return code
        }
        return null
    }
}
