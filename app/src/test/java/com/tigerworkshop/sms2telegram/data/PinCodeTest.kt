package com.tigerworkshop.sms2telegram.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinCodeTest {
    @Test
    fun acceptsExactlySixAsciiDigits() {
        assertTrue(PinCode.isValid("000000"))
        assertTrue(PinCode.isValid("123456"))
    }

    @Test
    fun rejectsIncorrectLengthAndNonDigits() {
        assertFalse(PinCode.isValid("12345"))
        assertFalse(PinCode.isValid("1234567"))
        assertFalse(PinCode.isValid("12a456"))
        assertFalse(PinCode.isValid("۱۲۳۴۵۶"))
    }
}
