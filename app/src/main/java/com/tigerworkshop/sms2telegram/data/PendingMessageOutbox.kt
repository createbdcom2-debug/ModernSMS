package com.tigerworkshop.sms2telegram.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class PendingMessageOutbox(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun enqueue(
        sender: String,
        message: String,
        queuedAtMillis: Long = System.currentTimeMillis(),
        deliveryKey: String = ""
    ): PendingMessage {
        synchronized(lock) {
            val queue = loadQueueLocked()
            if (deliveryKey.isNotBlank()) {
                for (index in 0 until queue.length()) {
                    val item = queue.optJSONObject(index) ?: continue
                    if (item.optString(KEY_DELIVERY_KEY) == deliveryKey) {
                        return item.toPendingMessage()
                    }
                }
                if (loadSeenDeliveryKeysLocked().contains(deliveryKey)) {
                    return PendingMessage(
                        id = "already-delivered",
                        sender = sender,
                        message = message,
                        queuedAtMillis = queuedAtMillis,
                        deliveryKey = deliveryKey
                    )
                }
            }

            val pendingMessage = PendingMessage(
                id = UUID.randomUUID().toString(),
                sender = sender,
                message = message,
                queuedAtMillis = queuedAtMillis,
                deliveryKey = deliveryKey
            )

            queue.put(pendingMessage.toJson())
            saveQueueLocked(queue)
            return pendingMessage
        }
    }

    fun peekOldest(): PendingMessage? = synchronized(lock) {
        val queue = loadQueueLocked()
        for (index in 0 until queue.length()) {
            val item = queue.optJSONObject(index) ?: continue
            return@synchronized item.toPendingMessage()
        }
        null
    }

    fun findById(messageId: String): PendingMessage? = synchronized(lock) {
        val queue = loadQueueLocked()
        for (index in 0 until queue.length()) {
            val item = queue.optJSONObject(index) ?: continue
            if (item.optString(KEY_ID) == messageId) {
                return@synchronized item.toPendingMessage()
            }
        }
        null
    }

    fun markDelivered(messageId: String, destinationId: String): Boolean = synchronized(lock) {
        val queue = loadQueueLocked()
        for (index in 0 until queue.length()) {
            val item = queue.optJSONObject(index) ?: continue
            if (item.optString(KEY_ID) == messageId) {
                val delivered = item.optJSONArray(KEY_DELIVERED_DESTINATIONS).toStringSet()
                delivered.add(destinationId)
                item.put(KEY_DELIVERED_DESTINATIONS, JSONArray(delivered))
                saveQueueLocked(queue)
                return@synchronized true
            }
        }
        false
    }

    fun remove(messageId: String): Boolean = synchronized(lock) {
        val queue = loadQueueLocked()
        val updatedQueue = JSONArray()
        var removed = false

        for (index in 0 until queue.length()) {
            val item = queue.optJSONObject(index) ?: continue
            if (!removed && item.optString(KEY_ID) == messageId) {
                removed = true
                val deliveryKey = item.optString(KEY_DELIVERY_KEY)
                if (deliveryKey.isNotBlank()) {
                    markDeliveryKeySeenLocked(deliveryKey)
                }
                continue
            }
            updatedQueue.put(item)
        }

        if (removed) {
            saveQueueLocked(updatedQueue)
        }
        removed
    }

    fun pendingCount(): Int = synchronized(lock) {
        loadQueueLocked().length()
    }

    fun listAll(): List<PendingMessage> = synchronized(lock) {
        val queue = loadQueueLocked()
        buildList {
            for (index in 0 until queue.length()) {
                val item = queue.optJSONObject(index) ?: continue
                add(item.toPendingMessage())
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            check(
                prefs.edit()
                    .putString(KEY_PENDING_MESSAGES, JSONArray().toString())
                    .remove(KEY_SEEN_DELIVERY_KEYS)
                    .commit()
            ) { "Unable to clear pending SMS queue" }
        }
    }

    private fun loadQueueLocked(): JSONArray {
        val raw = prefs.getString(KEY_PENDING_MESSAGES, null).orEmpty()
        if (raw.isBlank()) {
            return JSONArray()
        }

        return try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun saveQueueLocked(queue: JSONArray) {
        check(prefs.edit().putString(KEY_PENDING_MESSAGES, queue.toString()).commit()) {
            "Unable to persist pending SMS queue"
        }
    }

    private fun loadSeenDeliveryKeysLocked(): MutableSet<String> {
        return prefs.getStringSet(KEY_SEEN_DELIVERY_KEYS, emptySet())
            ?.toMutableSet()
            ?: mutableSetOf()
    }

    private fun markDeliveryKeySeenLocked(deliveryKey: String) {
        val seenKeys = loadSeenDeliveryKeysLocked()
        seenKeys.add(deliveryKey)
        if (seenKeys.size > MAX_SEEN_DELIVERY_KEYS) {
            val keysToRemove = seenKeys.take(seenKeys.size - MAX_SEEN_DELIVERY_KEYS)
            seenKeys.removeAll(keysToRemove)
        }
        prefs.edit(commit = true) {
            putStringSet(KEY_SEEN_DELIVERY_KEYS, seenKeys)
        }
    }

    private fun PendingMessage.toJson(): JSONObject {
        return JSONObject()
            .put(KEY_ID, id)
            .put(KEY_SENDER, sender)
            .put(KEY_MESSAGE, message)
            .put(KEY_QUEUED_AT, queuedAtMillis)
            .put(KEY_DELIVERY_KEY, deliveryKey)
            .put(KEY_DELIVERED_DESTINATIONS, JSONArray(deliveredDestinations.toList()))
    }

    private fun JSONObject.toPendingMessage(): PendingMessage {
        return PendingMessage(
            id = optString(KEY_ID),
            sender = optString(KEY_SENDER, "Unknown"),
            message = optString(KEY_MESSAGE),
            queuedAtMillis = optLong(KEY_QUEUED_AT),
            deliveryKey = optString(KEY_DELIVERY_KEY),
            deliveredDestinations = optJSONArray(KEY_DELIVERED_DESTINATIONS).toStringSet()
        )
    }

    private fun JSONArray?.toStringSet(): MutableSet<String> {
        if (this == null) return mutableSetOf()
        val values = mutableSetOf<String>()
        for (index in 0 until length()) {
            val value = optString(index)
            if (value.isNotBlank()) values.add(value)
        }
        return values
    }

    companion object {
        private const val PREFS_NAME = "sms_forwarder_outbox"
        private const val KEY_PENDING_MESSAGES = "pending_messages"
        private const val KEY_SEEN_DELIVERY_KEYS = "seen_delivery_keys"
        private const val KEY_ID = "id"
        private const val KEY_SENDER = "sender"
        private const val KEY_MESSAGE = "message"
        private const val KEY_QUEUED_AT = "queued_at"
        private const val KEY_DELIVERY_KEY = "delivery_key"
        private const val KEY_DELIVERED_DESTINATIONS = "delivered_destinations"
        private const val MAX_SEEN_DELIVERY_KEYS = 1000

        private val lock = Any()
    }
}

data class PendingMessage(
    val id: String,
    val sender: String,
    val message: String,
    val queuedAtMillis: Long,
    val deliveryKey: String = "",
    val deliveredDestinations: Set<String> = emptySet()
)
