package com.tigerworkshop.sms2telegram.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PendingMessageOutboxTest {
    @Test
    fun markDeliveredPersistsDestinationWithoutRemovingMessage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.getSharedPreferences("sms_forwarder_outbox", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        val outbox = PendingMessageOutbox(context)
        val message = outbox.enqueue("+8801700000000", "hello", deliveryKey = "test-key")

        assertTrue(outbox.markDelivered(message.id, "0:-100111"))
        assertEquals(1, outbox.pendingCount())
        assertEquals(setOf("0:-100111"), outbox.findById(message.id)?.deliveredDestinations)
        assertTrue(outbox.findById(message.id) != null)
        assertTrue(outbox.remove(message.id))
        assertEquals(0, outbox.pendingCount())
        outbox.clear()
    }
}
