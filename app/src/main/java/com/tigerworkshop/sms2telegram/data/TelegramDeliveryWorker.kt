package com.tigerworkshop.sms2telegram.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class TelegramDeliveryWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = deliveryMutex.withLock {
        deliverQueue(applicationContext, immediateMessageId = null)
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "telegram_delivery"
        private const val IMMEDIATE_TIMEOUT_MILLIS = 6_000L
        private val deliveryMutex = Mutex()

        suspend fun deliverImmediately(context: Context, messageId: String) {
            deliveryMutex.withLock {
                enqueue(context)
                deliverQueue(context.applicationContext, immediateMessageId = messageId)
            }
        }

        private suspend fun deliverQueue(
            context: Context,
            immediateMessageId: String?
        ): ListenableWorker.Result {
            val settingsRepository = SettingsRepository(context)
            val outbox = PendingMessageOutbox(context)
            val telegramForwarder = TelegramForwarder()
            val timeFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ssZ", Locale.US)

            fun timestamp(): String = timeFormatter.format(Date())
            fun saveStatus(status: String) {
                settingsRepository.saveLastForwardStatus(status)
                StatusUpdateBus.notifyUpdated()
            }

            val pendingCount = outbox.pendingCount()
            if (pendingCount == 0) {
                StatusUpdateBus.notifyUpdated()
                return ListenableWorker.Result.success()
            }

            if (!settingsRepository.isForwardingEnabled()) {
                saveStatus(
                    "${timestamp()} - Forwarding disabled. $pendingCount pending message(s) waiting."
                )
                return ListenableWorker.Result.success()
            }

            val destinations = settingsRepository.loadDestinations()
            if (destinations.isEmpty()) {
                saveStatus(
                    "${timestamp()} - Telegram not configured. $pendingCount pending message(s) waiting."
                )
                return ListenableWorker.Result.success()
            }

            val pendingMessages = if (immediateMessageId != null) {
                listOfNotNull(outbox.findById(immediateMessageId))
            } else {
                outbox.listAll()
            }
            for (pendingMessage in pendingMessages) {
                when (
                    deliverToDestinations(
                        message = pendingMessage,
                        destinations = destinations,
                        timeoutMillis = if (immediateMessageId != null) {
                            IMMEDIATE_TIMEOUT_MILLIS
                        } else {
                            null
                        },
                        send = telegramForwarder::sendMessage,
                        markDelivered = outbox::markDelivered
                    )
                ) {
                    DestinationDeliveryResult.DELIVERED -> {
                        outbox.remove(pendingMessage.id)
                        saveStatus(
                            "${timestamp()} - From ${pendingMessage.sender} - Delivered to ${destinations.size} chat(s)."
                        )
                        if (immediateMessageId != null) {
                            return ListenableWorker.Result.success()
                        }
                    }
                    DestinationDeliveryResult.RETRY -> {
                        val remaining = outbox.pendingCount()
                        saveStatus(
                            "${timestamp()} - From ${pendingMessage.sender} - Delivery deferred to one or more chats. $remaining pending message(s)."
                        )
                        return ListenableWorker.Result.retry()
                    }
                    DestinationDeliveryResult.PAUSED -> {
                        val remaining = outbox.pendingCount()
                        saveStatus(
                            "${timestamp()} - From ${pendingMessage.sender} - Delivery paused for one or more chats. $remaining pending message(s)."
                        )
                        if (immediateMessageId != null) {
                            return ListenableWorker.Result.success()
                        }
                    }
                }
            }

            return ListenableWorker.Result.success()
        }

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<TelegramDeliveryWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    10,
                    TimeUnit.SECONDS
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
