package com.velora.keyboard

import com.velora.keyboard.otp.OtpExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpExtractorTest {

    @Test
    fun extractsSupportedProviderPrefixes() {
        listOf("G", "FB", "IG", "TG", "VB", "WA", "OTP").forEach { prefix ->
            assertEquals("482910", OtpExtractor.extractOtp("$prefix-482910"))
        }
        assertEquals("482910", OtpExtractor.extractOtp("OTP: 482910"))
    }

    @Test
    fun extractsNumericCodeWithStrongContext() {
        assertEquals("482910", OtpExtractor.extractOtp("Your verification code is 482910"))
        assertEquals("849201", OtpExtractor.extractOtp("သင်၏ OTP ကုဒ်မှာ 849201 ဖြစ်ပါသည်"))
        assertEquals("849201", OtpExtractor.extractOtp("အတည်ပြုကုဒ် ၈၄၉၂၀၁"))
    }

    @Test
    fun extractsHyphenatedCodeOnlyWithStrongContext() {
        assertEquals("482910", OtpExtractor.extractOtp("Your OTP is 482-910"))
        assertNull(OtpExtractor.extractOtp("Call 482-910"))
    }

    @Test
    fun acceptsStandaloneFourToEightDigitsButRejectsYearsAndPhoneNumbers() {
        assertEquals("849201", OtpExtractor.extractOtp("849201"))
        assertNull(OtpExtractor.extractOtp("2026"))
        assertNull(OtpExtractor.extractOtp("09123456789"))
    }

    @Test
    fun rejectsUnrelatedNumbersAndAlphanumericStrings() {
        assertNull(OtpExtractor.extractOtp("Your balance is 849201 kyats"))
        assertNull(OtpExtractor.extractOtp("Your verification code is A8K92P"))
        assertNull(OtpExtractor.extractOtp("Call 09-12345678"))
        assertNull(OtpExtractor.extractOtp(null))
        assertNull(OtpExtractor.extractOtp("   "))
    }

    @Test
    fun rejectsNumbersAdjacentToOtherNumericSeparators() {
        assertNull(OtpExtractor.extractOtp("OTP 12.3456"))
        assertNull(OtpExtractor.extractOtp("OTP +482910"))
        assertNull(OtpExtractor.extractOtp("OTP 482/910"))
    }
}
