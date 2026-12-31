package com.tigerworkshop.sms2telegram.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {
    @Test
    fun parsesSingleTokenAndChatAsOneDestination() {
        assertEquals(
            listOf(TelegramDestination("1111:AAA", "-100111")),
            SettingsRepository.parseDestinations("1111:AAA", "-100111")
        )
    }

    @Test
    fun pairsMultipleTokensAndChatIdsByPosition() {
        assertEquals(
            listOf(
                TelegramDestination("1111:AAA", "-100111"),
                TelegramDestination("2222:BBB", "-100222")
            ),
            SettingsRepository.parseDestinations(
                " 1111:AAA, 2222:BBB ",
                " -100111, -100222 "
            )
        )
    }

    @Test
    fun mismatchedOrEmptyListsAreNotConfigured() {
        assertTrue(SettingsRepository.parseDestinations("1111:AAA,2222:BBB", "-100111").isEmpty())
        assertTrue(SettingsRepository.parseDestinations(null, null).isEmpty())
    }
}
