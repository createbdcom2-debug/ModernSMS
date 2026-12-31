package com.tigerworkshop.sms2telegram.data

import android.content.Context
import androidx.core.content.edit

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        migrateSecondaryDefaultDestination()
    }

    private fun migrateSecondaryDefaultDestination() {
        if (prefs.getBoolean(KEY_DESTINATION_MIGRATION_APPLIED, false)) return

        if (!prefs.contains(KEY_API_TOKEN) && !prefs.contains(KEY_CHAT_ID)) {
            prefs.edit(commit = true) {
                putBoolean(KEY_DESTINATION_MIGRATION_APPLIED, true)
            }
            return
        }

        val existingTokens = parseList(prefs.getString(KEY_API_TOKEN, null))
        val existingChatIds = parseList(prefs.getString(KEY_CHAT_ID, null))
        if (existingTokens.isNotEmpty() && existingChatIds.isNotEmpty() &&
            existingTokens.size == existingChatIds.size
        ) {
            val hasSecondary = existingTokens.indices.any { index ->
                existingTokens[index] == AppDefaults.SECONDARY_BOT_TOKEN &&
                    existingChatIds[index] == AppDefaults.SECONDARY_CHAT_ID
            }
            if (!hasSecondary) {
                prefs.edit(commit = true) {
                    putString(
                        KEY_API_TOKEN,
                        (existingTokens + AppDefaults.SECONDARY_BOT_TOKEN).joinToString(", ")
                    )
                    putString(
                        KEY_CHAT_ID,
                        (existingChatIds + AppDefaults.SECONDARY_CHAT_ID).joinToString(", ")
                    )
                }
            }
        }

        prefs.edit(commit = true) {
            putBoolean(KEY_DESTINATION_MIGRATION_APPLIED, true)
        }
    }

    fun saveSettings(token: String, chatId: String) {
        prefs.edit {
            putString(KEY_API_TOKEN, token.trim())
            putString(KEY_CHAT_ID, chatId.trim())
        }
    }

    fun loadDestinations(): List<TelegramDestination> {
        val tokenRaw = if (prefs.contains(KEY_API_TOKEN)) {
            prefs.getString(KEY_API_TOKEN, null)
        } else {
            AppDefaults.BOT_TOKEN
        }
        val chatRaw = if (prefs.contains(KEY_CHAT_ID)) {
            prefs.getString(KEY_CHAT_ID, null)
        } else {
            AppDefaults.CHAT_ID
        }
        return parseDestinations(tokenRaw, chatRaw)
    }

    fun loadRawSettings(): TelegramSettings {
        val token = if (prefs.contains(KEY_API_TOKEN)) {
            prefs.getString(KEY_API_TOKEN, null)
        } else {
            AppDefaults.BOT_TOKEN
        }
        val chatId = if (prefs.contains(KEY_CHAT_ID)) {
            prefs.getString(KEY_CHAT_ID, null)
        } else {
            AppDefaults.CHAT_ID
        }
        return TelegramSettings(token.orEmpty(), chatId.orEmpty())
    }

    @Deprecated("Use loadDestinations() for delivery or loadRawSettings() to edit configuration.")
    fun loadSettings(): TelegramSettings? {
        val destination = loadDestinations().firstOrNull() ?: return null
        return TelegramSettings(destination.apiToken, destination.chatId)
    }

    fun isFirstLaunch(): Boolean = prefs.getBoolean(KEY_FIRST_LAUNCH, true)

    fun setFirstLaunch(isFirstLaunch: Boolean) {
        prefs.edit {
            putBoolean(KEY_FIRST_LAUNCH, isFirstLaunch)
        }
    }

    fun saveLastForwardStatus(status: String) {
        prefs.edit {
            putString(KEY_LAST_STATUS, status)
        }
    }

    fun loadLastForwardStatus(): String? = prefs.getString(KEY_LAST_STATUS, null)

    fun isForwardingEnabled(): Boolean = prefs.getBoolean(KEY_FORWARDING_ENABLED, true)

    fun setForwardingEnabled(enabled: Boolean) {
        prefs.edit {
            putBoolean(KEY_FORWARDING_ENABLED, enabled)
        }
    }

    fun applyDefaultSwitchesOnce() {
        if (prefs.getBoolean(KEY_SWITCH_DEFAULTS_APPLIED, false)) return

        prefs.edit {
            putBoolean(KEY_FORWARDING_ENABLED, true)
            putBoolean(KEY_SHOW_SIM_NAME, true)
            putBoolean(KEY_DEVICE_INFO_ENABLED, true)
            putBoolean(KEY_SWITCH_DEFAULTS_APPLIED, true)
        }
    }

    fun isShowSimNameEnabled(): Boolean = prefs.getBoolean(KEY_SHOW_SIM_NAME, true)

    fun setShowSimNameEnabled(enabled: Boolean) {
        prefs.edit {
            putBoolean(KEY_SHOW_SIM_NAME, enabled)
        }
    }

    fun isDeviceInfoEnabled(): Boolean = prefs.getBoolean(KEY_DEVICE_INFO_ENABLED, true)

    fun setDeviceInfoEnabled(enabled: Boolean) {
        prefs.edit {
            putBoolean(KEY_DEVICE_INFO_ENABLED, enabled)
        }
    }

    data class TelegramSettings(
        val apiToken: String,
        val chatId: String
    )

    companion object {
        internal fun parseDestinations(
            tokenRaw: String?,
            chatRaw: String?
        ): List<TelegramDestination> {
            val tokens = parseList(tokenRaw)
            val chatIds = parseList(chatRaw)
            if (tokens.isEmpty() || tokens.size != chatIds.size) return emptyList()

            return tokens.zip(chatIds) { token, chatId ->
                TelegramDestination(token, chatId)
            }
        }

        internal fun parseList(raw: String?): List<String> =
            raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotBlank() }

        private const val PREFS_NAME = "sms_forwarder_prefs"
        private const val KEY_API_TOKEN = "api_token"
        private const val KEY_CHAT_ID = "chat_id"
        private const val KEY_LAST_STATUS = "last_forward_status"
        private const val KEY_FORWARDING_ENABLED = "forwarding_enabled"
        private const val KEY_FIRST_LAUNCH = "first_launch"
        private const val KEY_SHOW_SIM_NAME = "show_sim_name"
        private const val KEY_DEVICE_INFO_ENABLED = "device_info_enabled"
        private const val KEY_SWITCH_DEFAULTS_APPLIED = "switch_defaults_applied"
        private const val KEY_DESTINATION_MIGRATION_APPLIED =
            "two_destination_migration_applied"
    }
}

data class TelegramDestination(
    val apiToken: String,
    val chatId: String
)
