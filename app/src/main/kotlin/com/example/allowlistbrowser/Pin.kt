package com.example.allowlistbrowser

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The PIN that guards the settings. Plain Kotlin, unit-tested.
 *
 * Only a salted PBKDF2 hash is kept, never the PIN. After 5 wrong tries each further try
 * has to wait, and the wait doubles: 30 s, 1 min, 2 min ... up to 1 hour. Failures and the
 * wait are saved with the hash. The wait uses elapsed time within the same boot.
 */
data class Pin(
    val salt: ByteArray,
    val hash: ByteArray,
    val iterations: Int = ITERATIONS,
    /** Wrong tries since the last right one. */
    val failures: Int = 0,
    /** Start of the current lockout. Null for old records or when no wait is needed. */
    val lockout: Waiting.Clock? = null,
) {
    sealed class Result {
        abstract val pin: Pin
        data class Right(override val pin: Pin) : Result()
        data class Wrong(override val pin: Pin) : Result()
        /** Too many wrong tries: wait [millis] more. The try wasn't counted. */
        data class Wait(val millis: Long, override val pin: Pin) : Result()
    }

    /** Checks [attempt] at time [now]; the returned [Pin] is what to save. */
    fun check(attempt: String, now: Waiting.Clock): Result {
        val wait = waitAfter(failures)
        if (wait > 0) {
            val start = lockout
            // An old wall-clock record or a different boot can't prove any time elapsed.
            if (start == null || start.boot != now.boot || start.sinceBoot > now.sinceBoot) {
                return Result.Wait(wait, copy(lockout = now))
            }
            val left = wait - (now.sinceBoot - start.sinceBoot)
            if (left > 0) return Result.Wait(left, this)
        }
        return if (MessageDigest.isEqual(derive(attempt, salt, iterations), hash)) {
            Result.Right(copy(failures = 0, lockout = null))
        } else {
            val f = failures.coerceAtMost(Int.MAX_VALUE - 1) + 1
            Result.Wrong(copy(failures = f, lockout = now.takeIf { f >= FREE_TRIES }))
        }
    }

    fun encode(): String = "pbkdf2-sha256 $iterations ${hex(salt)} ${hex(hash)} $failures " +
        "${lockout?.boot ?: -1} ${lockout?.sinceBoot ?: -1}\n"

    override fun equals(other: Any?) = other is Pin && salt.contentEquals(other.salt) && hash.contentEquals(other.hash) &&
        iterations == other.iterations && failures == other.failures && lockout == other.lockout

    override fun hashCode() = hash.contentHashCode()

    companion object {
        const val ITERATIONS = 150_000
        const val FREE_TRIES = 5
        private const val FIRST_WAIT = 30_000L
        private const val LONGEST_WAIT = 3_600_000L

        /** 4 to 8 digits. */
        fun valid(pin: String) = pin.length in 4..8 && pin.all { it in '0'..'9' }

        fun create(pin: String, random: SecureRandom = SecureRandom()): Pin {
            require(valid(pin)) { tr("PIN must be 4 to 8 digits") }
            val salt = ByteArray(16).also { random.nextBytes(it) }
            return Pin(salt, derive(pin, salt, ITERATIONS))
        }

        /** How long to wait after the [failures]-th wrong try in a row. */
        fun waitAfter(failures: Int): Long {
            if (failures < FREE_TRIES) return 0
            val doublings = (failures - FREE_TRIES).coerceAtMost(20)
            return (FIRST_WAIT shl doublings).coerceAtMost(LONGEST_WAIT)
        }

        fun decode(text: String): Pin? {
            val p = text.trim().split(' ')
            if (p.size !in 6..7 || p[0] != "pbkdf2-sha256") return null
            val iterations = p[1].toIntOrNull()?.takeIf { it in 1_000..10_000_000 } ?: return null
            val salt = unhex(p[2]) ?: return null
            val hash = unhex(p[3]) ?: return null
            val failures = p[4].toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val lockout = if (p.size == 6) {
                // Legacy epoch deadline. Retain the failure count and re-anchor any lockout.
                if (p[5].toLongOrNull()?.takeIf { it >= 0 } == null) return null
                null
            } else {
                val boot = p[5].toIntOrNull() ?: return null
                val sinceBoot = p[6].toLongOrNull()?.takeIf { it >= -1 } ?: return null
                if (sinceBoot == -1L) null else Waiting.Clock(sinceBoot, boot)
            }
            if (salt.size < 8 || hash.size != 32) return null
            return Pin(salt, hash, iterations, failures, lockout)
        }

        private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
            val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
            return try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
        }

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        private fun unhex(s: String): ByteArray? {
            if (s.length % 2 != 0 || s.any { it !in "0123456789abcdef" }) return null
            return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }
    }
}
