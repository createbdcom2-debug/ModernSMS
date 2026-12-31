package com.tigerworkshop.sms2telegram.data

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramForwarderTest {
    @Test
    fun retriesEveryTelegramHttpFailureUntilDeliverySucceeds() {
        listOf(400, 401, 403, 408, 429, 500, 503).forEach { statusCode ->
            assertTrue(
                "Expected HTTP $statusCode to be retried",
                TelegramForwarder.shouldRetry(TelegramApiException(statusCode, "API failure"))
            )
        }
    }

    @Test
    fun retriesNetworkAndRequestExceptions() {
        assertTrue(TelegramForwarder.shouldRetry(IOException("offline")))
        assertTrue(TelegramForwarder.shouldRetry(IllegalArgumentException("invalid request")))
    }

    @Test
    fun doesNotRetryWhenThereIsNoFailure() {
        assertFalse(TelegramForwarder.shouldRetry(null))
    }
}
