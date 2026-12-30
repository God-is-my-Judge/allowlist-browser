package com.example.allowlistbrowser

import android.content.Context
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Interoperable RFC 6238 time codes. The partner's authenticator never receives the Admin PIN.
 * A standard TOTP code proves possession only. The app separately binds each interval to one
 * pending host, timer change or zone choice and consumes it before saving the change. */
internal object Totp {
    const val MAC = "HmacSHA1"
    fun step(now: Long) = now / 30_000L
    fun secret() = ByteArray(20).also(SecureRandom()::nextBytes)
    fun base32(bytes: ByteArray) = buildString {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 255)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                append(alphabet[(buffer ushr bits) and 31])
            }
        }
        if (bits > 0) append(alphabet[(buffer shl (5 - bits)) and 31])
    }
    fun valid(key: SecretKey, input: String, step: Long): Boolean {
        if (!input.matches(Regex("[0-9]{6}"))) return false
        val mac = Mac.getInstance(MAC).apply { init(key) }
        val hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array())
        val offset = hash.last().toInt() and 15
        val value = ByteBuffer.wrap(hash, offset, 4).int and Int.MAX_VALUE
        val expected = (value % 1_000_000).toString().padStart(6, '0')
        return MessageDigest.isEqual(expected.toByteArray(), input.toByteArray())
    }

    fun exact(request: Request, pending: List<Request>, s: Settings): Request.Site? {
        if (request !is Request.Site || request !in pending) return null
        val site = Request.Site(Allowlist.Entry(request.entry.host))
        // A code approves one host. YouTube's video streams come with it: they never open as a page.
        if (Request.helpers(site).any { it != Pages.YOUTUBE_VIDEO } || s.covers(site) || Allowlist(s.blockedSites).allowsHost(site.name)) return null
        return site
    }

    fun canReserve(step: Long, used: Long, reserved: Long, selected: String?, host: String) =
        step > used && (step > reserved || (step == reserved && selected == host))
}

/** Only this application can use the non-exportable HMAC key. No secret goes into a list backup. */
internal class ApprovalCodes(context: Context) {
    private val state = context.getSharedPreferences("site-approval", Context.MODE_PRIVATE)
    private val keys get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val enabled get() = state.getBoolean("enabled", false)

    fun setup(secret: ByteArray, typed: String): Boolean = synchronized(lock) {
        val step = Totp.step(ScheduleTime.read()?.toEpochMilli() ?: return@synchronized false)
        val key = SecretKeySpec(secret, Totp.MAC)
        if (!Totp.valid(key, typed, step)) return@synchronized false
        val protection = KeyProtection.Builder(KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA1).build()
        val store = keys
        store.setEntry(ALIAS, KeyStore.SecretKeyEntry(key), protection)
        val stored = store.getKey(ALIAS, null) as SecretKey
        check(Totp.valid(stored, typed, step))
        check(state.edit().clear().putLong("used", step).putBoolean("enabled", true).commit())
        true
    }

    fun disable() = synchronized(lock) {
        check(state.edit().clear().commit())
        keys.deleteEntry(ALIAS)
    }

    fun reserve(host: String): Boolean = synchronized(lock) {
        val step = Totp.step(ScheduleTime.read()?.toEpochMilli() ?: return@synchronized false)
        if (!enabled || !Totp.canReserve(step, state.getLong("used", Long.MAX_VALUE),
                state.getLong("reserved", -1), state.getString("host", null), host)) return@synchronized false
        state.edit().putLong("reserved", step).putString("host", host).commit()
    }

    fun approve(request: Request.Site, typed: String, store: Store, now: Waiting.Clock): String? = synchronized(lock) {
        val list = store.list() ?: return@synchronized tr("There’s no active list.")
        val pending = store.requests()
        val exact = Totp.exact(request, pending, list) ?: return@synchronized tr("This request is no longer eligible.")
        if (!enabled || store.pin() == null) return@synchronized tr("Authenticator approval is unavailable.")
        consume(exact.name, typed, now)?.let { return@synchronized it }
        val updated = list.adding(exact).recordingAdditions(list)
        check(updated.problem() == null)
        store.saveList(updated, now, authenticator = true)
        store.saveRequests(pending - request)
        null
    }

    fun approveTimer(change: TimerApproval, typed: String, store: Store, now: Waiting.Clock): String? = synchronized(lock) {
        if (!enabled || store.pin() == null) return@synchronized tr("Authenticator approval is unavailable.")
        val waiting = store.tick(now) != null
        val list = store.list() ?: Settings.starter
        val at = ScheduleTime.read() ?: return@synchronized ScheduleTime.UNAVAILABLE
        val next = change.applyTo(list, at, waiting)
            ?: return@synchronized tr("The rule changed or the timer is no longer available.")
        next.problem()?.let { return@synchronized it }
        consume(change.reservation(), typed, now)?.let { return@synchronized it }
        store.saveList(next, now, authenticator = true)
        if (change is TimerApproval.Allow) {
            val requests = store.requests()
            if (change.target in requests) store.saveRequests(requests - change.target)
        }
        null
    }

    // Zone approvals share site approvals' single-use intervals, reservations and retry counter.
    // The prefix cannot be an approved host. The Admin PIN session is also required by the caller.
    fun confirmZone(zone: String, travel: Boolean, typed: String, now: Waiting.Clock): String? = synchronized(lock) {
        if (!enabled) return@synchronized tr("Authenticator approval is unavailable.")
        consume("zone:$travel:$zone", typed, now)
    }

    private fun consume(target: String, typed: String, now: Waiting.Clock): String? {
        if (ScheduleTime.read() == null) return ScheduleTime.UNAVAILABLE
        val failures = state.getInt("failures", 0)
        val wait = Pin.waitAfter(failures)
        if (wait > 0) {
            if (state.getInt("boot", -1) != now.boot || state.getLong("time", 0L) > now.sinceBoot) {
                check(state.edit().putInt("boot", now.boot).putLong("time", now.sinceBoot).commit())
            }
            val left = wait - (now.sinceBoot - state.getLong("time", 0L))
            if (left > 0) return tr("Try again in {0} seconds.", (left + 999) / 1000)
        }
        if (!reserve(target)) return tr("Wait for the next code, then try again.")
        val step = state.getLong("reserved", -1L)
        val key = keys.getKey(ALIAS, null) as SecretKey
        if (!Totp.valid(key, typed, step)) {
            check(state.edit().putInt("failures", minOf(100, failures + 1)).putInt("boot", now.boot)
                .putLong("time", now.sinceBoot).commit())
            return tr("Incorrect or expired code.")
        }
        check(state.edit().putLong("used", step).remove("host").remove("failures").commit())
        return null
    }

    companion object {
        private const val ALIAS = "allowlist-site-authenticator"
        private val lock = Any()
    }
}
