package com.tigerworkshop.sms2telegram.data

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object SmsMessageIdentity {
    fun create(sender: String, body: String, timestampMillis: Long): String {
        val source = "$timestampMillis\u001F$sender\u001F$body"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(source.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString(separator = "") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
    }
}
