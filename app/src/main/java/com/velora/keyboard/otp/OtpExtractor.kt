package com.velora.keyboard.otp

object OtpExtractor {
    private val strongOtpKeywords = listOf(
        "otp", "one-time password", "one time password",
        "sms code", "verification code", "verify code", "security code",
        "authentication code", "login code", "passcode", "pin code",
        "secret code", "access code", "2fa", "confirm code", "activation code",
        "code is", "code:",
        "အတည်ပြုကုဒ်", "လျှို့ဝှက်ကုဒ်", "ကုဒ်နံပါတ်", "ကုဒ်မှာ",
        "ကုဒ်ဖြစ်ပါသည်", "တစ်ခါသုံး"
    )

    private val prefixedOtpRegex = Regex(
        """(?<![A-Za-z0-9])(?:G|FB|IG|TG|VB|WA|OTP)[-\\s:](\\d{4,8})(?!\\d)""",
        RegexOption.IGNORE_CASE
    )
    private val hyphenOtpRegex =
        Regex("""(?<!\\d)(\\d{3}-\\d{3}|\\d{4}-\\d{4})(?!\\d)""")
    private val strictNumericOtpRegex =
        Regex("""(?<![\\d.+/-])(\\d{4,8})(?![\\d.,/-])""")

    private const val MYANMAR_DIGITS = "၀၁၂၃၄၅၆၇၈၉"
    private const val WESTERN_DIGITS = "0123456789"

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            val index = MYANMAR_DIGITS.indexOf(ch)
            append(if (index >= 0) WESTERN_DIGITS[index] else ch)
        }
    }

    fun extractOtp(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val text = normalizeDigits(rawText.trim())
        if (text.isEmpty()) return null

        if (text.matches(Regex("""^\\d{4,8}$"""))) {
            return text.takeUnless { isLikelyYear(it) || isPhoneLike(it) }
        }

        prefixedOtpRegex.find(text)?.let { match ->
            return match.groupValues[1]
        }

        val hasStrongContext = strongOtpKeywords.any { text.contains(it, ignoreCase = true) }
        if (!hasStrongContext) return null

        hyphenOtpRegex.find(text)?.let { match ->
            val candidate = match.groupValues[1].replace("-", "")
            if (!isLikelyYear(candidate) && !isPhoneLike(candidate)) return candidate
        }

        for (match in strictNumericOtpRegex.findAll(text)) {
            val candidate = match.groupValues[1]
            if (isLikelyYear(candidate)) continue
            if (isPhoneLike(candidate)) continue
            return candidate
        }
        return null
    }

    private fun isLikelyYear(digits: String): Boolean {
        if (digits.length != 4) return false
        val year = digits.toIntOrNull() ?: return false
        return year in 1990..2035
    }

    private fun isPhoneLike(digits: String): Boolean =
        digits.startsWith("09") && digits.length >= 7
}
