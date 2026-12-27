package com.tigerworkshop.sms2telegram.data

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class PinLockRepository(context: Context) {
    private val preferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun hasPin(): Boolean =
        preferences.contains(KEY_PIN_HASH) && preferences.contains(KEY_PIN_SALT)

    fun isPinDisabled(): Boolean = preferences.getBoolean(KEY_PIN_DISABLED, false)

    /** Initializes the built-in PIN on first launch; never overwrites a user-chosen PIN. */
    fun ensureDefaultPin() {
        if (!hasPin() && !isPinDisabled()) {
            setPin(AppDefaults.PIN)
        }
    }

    fun setPin(pin: String) {
        require(PinCode.isValid(pin)) { "PIN must contain exactly six digits" }

        val salt = ByteArray(SALT_SIZE).also(SecureRandom()::nextBytes)
        val hash = deriveHash(pin, salt)
        val saved = preferences.edit()
            .putString(KEY_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
            .putBoolean(KEY_PIN_DISABLED, false)
            .putString(KEY_PIN_ALGORITHM, PIN_ALGORITHM_PBKDF2)
            .remove(KEY_FAILED_ATTEMPTS)
            .remove(KEY_LOCKOUT_UNTIL)
            .commit()
        check(saved) { "Unable to save the app PIN" }
    }

    fun verifyPin(pin: String): VerificationResult {
        require(hasPin()) { "No app PIN has been configured" }
        require(PinCode.isValid(pin)) { "PIN must contain exactly six digits" }

        val now = System.currentTimeMillis()
        val lockoutUntil = preferences.getLong(KEY_LOCKOUT_UNTIL, 0)
        if (lockoutUntil > now) {
            return VerificationResult.LockedOut((lockoutUntil - now + 999) / 1000)
        }

        val salt = Base64.decode(
            checkNotNull(preferences.getString(KEY_PIN_SALT, null)),
            Base64.NO_WRAP
        )
        val expectedHash = Base64.decode(
            checkNotNull(preferences.getString(KEY_PIN_HASH, null)),
            Base64.NO_WRAP
        )
        val algorithm = preferences.getString(KEY_PIN_ALGORITHM, null)
        val actualHash = try {
            when (algorithm) {
                PIN_ALGORITHM_PBKDF2 -> deriveHash(pin, salt)
                else -> deriveLegacyHash(pin, salt)
            }
        } catch (_: Exception) {
            ByteArray(HASH_LENGTH_BITS / 8)
        }

        if (MessageDigest.isEqual(expectedHash, actualHash)) {
            val canMigrate = algorithm != PIN_ALGORITHM_PBKDF2
            val replacementHash = if (canMigrate) deriveHash(pin, salt) else actualHash
            val saved = preferences.edit()
                .remove(KEY_FAILED_ATTEMPTS)
                .remove(KEY_LOCKOUT_UNTIL)
                .apply {
                    if (canMigrate) {
                        putString(KEY_PIN_HASH, Base64.encodeToString(replacementHash, Base64.NO_WRAP))
                        putString(KEY_PIN_ALGORITHM, PIN_ALGORITHM_PBKDF2)
                    }
                }
                .commit()
            check(saved) { "Unable to update PIN verification state" }
            return VerificationResult.Verified
        }

        val failedAttempts = preferences.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        val lockoutMillis = lockoutDurationMillis(failedAttempts)
        val editor = preferences.edit()
            .putInt(KEY_FAILED_ATTEMPTS, failedAttempts)
        if (lockoutMillis > 0) {
            editor.putLong(KEY_LOCKOUT_UNTIL, now + lockoutMillis)
        }
        val saved = editor.commit()
        check(saved) { "Unable to update PIN verification state" }

        return if (lockoutMillis > 0) {
            VerificationResult.LockedOut(lockoutMillis / 1000)
        } else {
            VerificationResult.Incorrect
        }
    }

    fun clearPin() {
        val saved = preferences.edit()
            .remove(KEY_PIN_SALT)
            .remove(KEY_PIN_HASH)
            .putBoolean(KEY_PIN_DISABLED, true)
            .remove(KEY_FAILED_ATTEMPTS)
            .remove(KEY_LOCKOUT_UNTIL)
            .commit()
        check(saved) { "Unable to remove the app PIN" }
    }

    private fun deriveHash(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(
            pin.toCharArray(),
            salt,
            PBKDF2_ITERATIONS,
            HASH_LENGTH_BITS
        )
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun deriveLegacyHash(pin: String, salt: ByteArray): ByteArray {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            val spec = PBEKeySpec(
                pin.toCharArray(),
                salt,
                PBKDF2_ITERATIONS,
                HASH_LENGTH_BITS
            )
            return try {
                SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
                    .generateSecret(spec)
                    .encoded
            } finally {
                spec.clearPassword()
            }
        }

        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(getOrCreateKeystoreKey())
        mac.update(salt)
        return mac.doFinal(pin.toByteArray(Charsets.UTF_8))
    }

    private fun getOrCreateKeystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
            ANDROID_KEYSTORE
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
        )
        return generator.generateKey()
    }

    private fun lockoutDurationMillis(failedAttempts: Int): Long {
        if (failedAttempts < LOCKOUT_AFTER_ATTEMPTS) return 0
        val exponent = (failedAttempts - LOCKOUT_AFTER_ATTEMPTS).coerceAtMost(MAX_LOCKOUT_EXPONENT)
        return (INITIAL_LOCKOUT_MILLIS * (1L shl exponent))
            .coerceAtMost(MAX_LOCKOUT_MILLIS)
    }

    sealed class VerificationResult {
        object Verified : VerificationResult()
        object Incorrect : VerificationResult()
        data class LockedOut(val retryAfterSeconds: Long) : VerificationResult()
    }

    companion object {
        private const val PREFERENCES_NAME = "notepad_pin_lock"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_DISABLED = "pin_disabled"
        private const val KEY_PIN_ALGORITHM = "pin_algorithm"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_UNTIL = "lockout_until"
        private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA1"
        private const val HMAC_ALGORITHM = "HmacSHA256"
        private const val PIN_ALGORITHM_PBKDF2 = "pbkdf2-v2"
        private const val KEY_ALIAS = "notepad_pin_lock_hmac"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val SALT_SIZE = 16
        private const val HASH_LENGTH_BITS = 256
        private const val PBKDF2_ITERATIONS = 150_000
        private const val LOCKOUT_AFTER_ATTEMPTS = 5
        private const val INITIAL_LOCKOUT_MILLIS = 30_000L
        private const val MAX_LOCKOUT_MILLIS = 300_000L
        private const val MAX_LOCKOUT_EXPONENT = 4
    }
}
