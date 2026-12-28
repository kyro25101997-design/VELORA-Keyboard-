package com.velora.keyboard

import com.velora.keyboard.otp.OtpExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpExtractorTest {

    @Test
    fun extractsPrefixedNumericCode() {
        assertEquals("482910", OtpExtractor.extractOtp("G-482910"))
        assertEquals("482910", OtpExtractor.extractOtp("OTP: 482910"))
        assertEquals("482910", OtpExtractor.extractOtp("Your OTP is 482910"))
    }

    @Test
    fun extractsHyphenatedCodeOnlyWithOtpContext() {
        assertEquals("482910", OtpExtractor.extractOtp("Your OTP is 482-910"))
        assertNull(OtpExtractor.extractOtp("Call 482-910"))
    }

    @Test
    fun extractsNumericCodeFromMyanmarText() {
        assertEquals("849201", OtpExtractor.extractOtp("သင်၏ OTP ကုဒ်မှာ 849201 ဖြစ်ပါသည်"))
    }

    @Test
    fun extractsAlphanumericCodeFromContext() {
        assertEquals("A8K92P", OtpExtractor.extractOtp("Your verification code is A8K92P"))
    }

    @Test
    fun normalizesMyanmarDigits() {
        assertEquals("849201", OtpExtractor.extractOtp("OTP ကုဒ် ၈၄၉၂၀၁"))
    }

    @Test
    fun doesNotTreatUnrelatedLongTextAsOtp() {
        assertNull(OtpExtractor.extractOtp("Your balance is 849201 kyats"))
        assertNull(OtpExtractor.extractOtp(null))
        assertNull(OtpExtractor.extractOtp("   "))
    }
}
