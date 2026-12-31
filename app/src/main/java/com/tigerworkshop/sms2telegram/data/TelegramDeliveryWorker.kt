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
        deliverQueue(applicationContext, immediate = false)
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "telegram_delivery"
        private const val IMMEDIATE_TIMEOUT_MILLIS = 6_000L
        private val deliveryMutex = Mutex()

        suspend fun deliverImmediately(context: Context) {
            deliveryMutex.withLock {
                enqueue(context)
                deliverQueue(context.applicationContext, immediate = true)
            }
        }

        private suspend fun deliverQueue(
            context: Context,
            immediate: Boolean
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

            val settings = settingsRepository.loadSettings()
            if (settings == null) {
                saveStatus(
                    "${timestamp()} - Telegram not configured. $pendingCount pending message(s) waiting."
                )
                return ListenableWorker.Result.success()
            }

            while (true) {
                val pendingMessage = outbox.peekOldest() ?: break
                val sendResult = telegramForwarder.sendMessage(
                    token = settings.apiToken,
                    chatId = settings.chatId,
                    message = pendingMessage.message,
                    timeoutMillis = if (immediate) IMMEDIATE_TIMEOUT_MILLIS else null
                )

                if (sendResult.isSuccess) {
                    outbox.remove(pendingMessage.id)
                    val remaining = outbox.pendingCount()
                    saveStatus(
                        "${timestamp()} - From ${pendingMessage.sender} - Delivered. $remaining pending message(s)."
                    )
                    if (immediate) return ListenableWorker.Result.success()
                    continue
                }

                val exception = sendResult.exceptionOrNull()
                val remaining = outbox.pendingCount()
                val errorMessage = exception?.localizedMessage ?: "Unknown Error"

                if (TelegramForwarder.shouldRetry(exception)) {
                    saveStatus(
                        "${timestamp()} - From ${pendingMessage.sender} - Delivery deferred: $errorMessage. $remaining pending message(s)."
                    )
                    return ListenableWorker.Result.retry()
                }

                saveStatus(
                    "${timestamp()} - From ${pendingMessage.sender} - Delivery paused: $errorMessage. $remaining pending message(s)."
                )
                return ListenableWorker.Result.success()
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
