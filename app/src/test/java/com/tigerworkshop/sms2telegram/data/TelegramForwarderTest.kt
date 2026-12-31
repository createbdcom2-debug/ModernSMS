package com.tigerworkshop.sms2telegram.data

import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramForwarderTest {
    @Test
    fun retriesTransientTelegramHttpFailures() {
        listOf(408, 429, 500, 503).forEach { statusCode ->
            assertTrue(
                "Expected HTTP $statusCode to be retried",
                TelegramForwarder.shouldRetry(TelegramApiException(statusCode, "API failure"))
            )
        }
    }

    @Test
    fun doesNotRetryPermanentTelegramHttpFailures() {
        listOf(400, 401, 403).forEach { statusCode ->
            assertFalse(
                "Expected HTTP $statusCode to be paused",
                TelegramForwarder.shouldRetry(TelegramApiException(statusCode, "API failure"))
            )
        }
    }

    @Test
    fun retriesNetworkExceptionsButPausesInvalidRequests() {
        assertTrue(TelegramForwarder.shouldRetry(IOException("offline")))
        assertFalse(TelegramForwarder.shouldRetry(IllegalArgumentException("invalid request")))
    }

    @Test
    fun doesNotRetryWhenThereIsNoFailure() {
        assertFalse(TelegramForwarder.shouldRetry(null))
    }
}
