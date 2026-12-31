package com.tigerworkshop.sms2telegram.data

internal enum class DestinationDeliveryResult {
    DELIVERED,
    RETRY,
    PAUSED
}

internal fun destinationId(index: Int, destination: TelegramDestination): String =
    "$index:${destination.chatId}"

internal suspend fun deliverToDestinations(
    message: PendingMessage,
    destinations: List<TelegramDestination>,
    timeoutMillis: Long?,
    send: suspend (token: String, chatId: String, message: String, timeoutMillis: Long?) -> Result<Unit>,
    markDelivered: (messageId: String, destinationId: String) -> Boolean
): DestinationDeliveryResult {
    if (destinations.isEmpty()) return DestinationDeliveryResult.PAUSED

    val delivered = message.deliveredDestinations.toMutableSet()
    var retryRequired = false
    var permanentFailure = false

    for ((index, destination) in destinations.withIndex()) {
        val id = destinationId(index, destination)
        if (id in delivered) continue

        val result = send(
            destination.apiToken,
            destination.chatId,
            message.message,
            timeoutMillis
        )
        if (result.isSuccess) {
            if (markDelivered(message.id, id)) {
                delivered.add(id)
            } else {
                retryRequired = true
            }
        } else if (TelegramForwarder.shouldRetry(result.exceptionOrNull())) {
            retryRequired = true
        } else {
            permanentFailure = true
        }
    }

    return when {
        destinations.withIndex().all { (index, destination) ->
            destinationId(index, destination) in delivered
        } ->
            DestinationDeliveryResult.DELIVERED
        retryRequired -> DestinationDeliveryResult.RETRY
        permanentFailure -> DestinationDeliveryResult.PAUSED
        else -> DestinationDeliveryResult.RETRY
    }
}
