package com.tigerworkshop.sms2telegram.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SmsMessageIdentityTest {
    @Test
    fun sameSmsPayloadCreatesSameDeliveryKey() {
        val first = SmsMessageIdentity.create("+8801700000000", "Your code is 123456", 1700000000000)
        val duplicate = SmsMessageIdentity.create("+8801700000000", "Your code is 123456", 1700000000000)

        assertEquals(first, duplicate)
    }

    @Test
    fun changedSmsPayloadCreatesDifferentDeliveryKey() {
        val first = SmsMessageIdentity.create("+8801700000000", "Your code is 123456", 1700000000000)
        val changed = SmsMessageIdentity.create("+8801700000000", "Your code is 654321", 1700000000000)

        assertNotEquals(first, changed)
    }
}
