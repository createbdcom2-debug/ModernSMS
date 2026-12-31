package com.tigerworkshop.sms2telegram.data

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramDestinationDeliveryTest {
    private val destinations = listOf(
        TelegramDestination("1111:AAA", "-100111"),
        TelegramDestination("2222:BBB", "-100222")
    )

    @Test
    fun retryOnlyResendsTheDestinationThatFailedPreviously() = runBlocking {
        val attempts = mutableListOf<String>()
        val delivered = mutableSetOf<String>()
        var message = pendingMessage()

        val firstAttempt = deliverToDestinations(
            message = message,
            destinations = destinations,
            timeoutMillis = null,
            send = { token, _, _, _ ->
                attempts.add(token)
                if (token == "1111:AAA") Result.success(Unit)
                else Result.failure(IOException("offline"))
            },
            markDelivered = { _, id -> delivered.add(id) }
        )

        assertEquals(DestinationDeliveryResult.RETRY, firstAttempt)
        assertEquals(listOf("1111:AAA", "2222:BBB"), attempts)
        message = message.copy(deliveredDestinations = delivered.toSet())

        val secondAttempt = deliverToDestinations(
            message = message,
            destinations = destinations,
            timeoutMillis = null,
            send = { token, _, _, _ ->
                attempts.add(token)
                Result.success(Unit)
            },
            markDelivered = { _, id -> delivered.add(id) }
        )

        assertEquals(DestinationDeliveryResult.DELIVERED, secondAttempt)
        assertEquals(listOf("1111:AAA", "2222:BBB", "2222:BBB"), attempts)
        assertEquals(2, delivered.size)
    }

    @Test
    fun permanentFailureKeepsPartialDeliveryPausedWithoutResendingSuccess() = runBlocking {
        val attempts = mutableListOf<String>()
        val delivered = mutableSetOf<String>()

        val result = deliverToDestinations(
            message = pendingMessage(),
            destinations = destinations,
            timeoutMillis = null,
            send = { token, _, _, _ ->
                attempts.add(token)
                if (token == "1111:AAA") Result.success(Unit)
                else Result.failure(TelegramApiException(401, "Unauthorized"))
            },
            markDelivered = { _, id -> delivered.add(id) }
        )

        assertEquals(DestinationDeliveryResult.PAUSED, result)
        assertEquals(listOf("1111:AAA", "2222:BBB"), attempts)
        assertTrue(delivered.contains(destinationId(0, destinations[0])))
    }

    private fun pendingMessage() = PendingMessage(
        id = "sms-1",
        sender = "+8801700000000",
        message = "verification code",
        queuedAtMillis = 1L
    )
}
