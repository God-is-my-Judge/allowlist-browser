package com.example.allowlistbrowser

import java.io.File
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The filename is a random per-tab ID. Neither the name nor the file contains a readable URL. */
internal class PreviewFiles(private val directory: File, private val key: () -> SecretKey) {
    data class Picture(val bytes: ByteArray, val taken: Long)

    private fun file(id: String): File {
        require(validId(id))
        return File(directory, id)
    }

    private fun bind(cipher: Cipher, id: String, url: String, time: ByteArray) {
        cipher.updateAAD(time)
        cipher.updateAAD(id.toByteArray())
        cipher.updateAAD(url.toByteArray())
    }

    /** The provider generates a fresh IV. Even a partial write contains only encrypted pixels. */
    fun save(id: String, url: String, image: ByteArray, taken: Long): Set<String> {
        val target = file(id)
        require(image.isNotEmpty() && image.size <= MAX_IMAGE)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val time = ByteBuffer.allocate(8).putLong(taken).array()
        bind(cipher, id, url, time)
        val iv = cipher.iv
        require(iv.size == IV_LENGTH)
        val encrypted = cipher.doFinal(image)
        directory.mkdirs()
        val staging = File(directory, "$id.new")
        try {
            staging.outputStream().use { out ->
                out.write(time)
                out.write(iv)
                out.write(encrypted)
            }
            check(staging.renameTo(target))
        } finally {
            staging.delete()
        }
        // A delayed save can belong to an older capture. Its timestamp is not the clock.
        return prune(null, null)
    }

    fun read(id: String, url: String, now: Long): Picture? {
        val f = file(id)
        if (!f.isFile) return null
        return runCatching {
            require(f.length() in (HEADER + 17L)..(HEADER + MAX_IMAGE + 16L))
            val bytes = f.readBytes()
            val taken = ByteBuffer.wrap(bytes).long
            require(fresh(taken, now))
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 8, IV_LENGTH))
            bind(cipher, id, url, bytes.copyOfRange(0, 8))
            Picture(cipher.doFinal(bytes, HEADER, bytes.size - HEADER), taken)
        }.getOrElse {
            // A stale, incomplete or inaccessible picture is disposable. It never affects the tab.
            f.delete()
            null
        }
    }

    fun remove(id: String) { file(id).delete() }

    fun contains(id: String) = file(id).isFile

    /** Bound storage by original capture time, even after a restart or tab reorder.
     * Only the eight-byte timestamps are needed here. Return evictions for the memory cache. */
    fun prune(keep: Set<String>?, now: Long?): Set<String> {
        val candidates = mutableListOf<Pair<File, Long>>()
        val removed = mutableSetOf<String>()
        for (f in directory.listFiles().orEmpty()) {
            val taken = if (validId(f.name) && (keep == null || f.name in keep)) runCatching {
                java.io.DataInputStream(f.inputStream()).use { it.readLong() }
            }.getOrNull() else null
            if (taken != null && (now == null || fresh(taken, now))) candidates += f to taken
            else { f.delete(); removed += f.name }
        }
        for ((f, _) in candidates.sortedByDescending { it.second }.drop(MAX_SAVED)) {
            f.delete()
            removed += f.name
        }
        return removed
    }

    companion object {
        const val MAX_SAVED = 20
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val MAX_IMAGE = 512 * 1024
        private const val IV_LENGTH = 12
        private const val HEADER = 8 + IV_LENGTH
        const val WEEK = 7 * 24 * 60 * 60_000L
        private val idPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        fun validId(id: String) = idPattern.matches(id)
        fun fresh(taken: Long, now: Long) = taken > 0 && taken <= now && now - taken < WEEK
    }
}
