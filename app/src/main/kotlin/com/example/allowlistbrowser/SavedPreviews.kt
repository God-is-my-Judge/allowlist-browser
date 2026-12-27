package com.example.allowlistbrowser

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** All disk operations, including deletes, share one queue so a late write can't undo a clear. */
internal object SavedPreviews {
    const val PREF = "keep-tab-previews"
    const val LABEL = "Keep previews for 7 days"
    private const val ALIAS = "allowlist.tab-previews.v1"
    private const val PROVIDER = "AndroidKeyStore"
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    var epoch = 0L
        private set

    fun available(prefs: SharedPreferences) = TAB_PREVIEWS_AVAILABLE &&
        prefs.getBoolean(TAB_PREVIEWS_PREF, TAB_PREVIEWS_DEFAULT) && prefs.getBoolean("reopen-tabs", true) &&
        !prefs.getBoolean("private", false) && !prefs.getBoolean("clear-on-start", false)

    fun enabled(c: Context): Boolean {
        val prefs = Ui.prefs(c)
        return available(prefs) && prefs.getBoolean(PREF, true)
    }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keys.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build())
        return generator.generateKey()
    }

    private fun enqueue(c: Context, work: (PreviewFiles) -> Unit) {
        val app = c.applicationContext
        worker.execute {
            // Never fall back to plaintext if the keystore, filesystem or codec is unavailable.
            runCatching { work(PreviewFiles(File(app.noBackupFilesDir, "tab-previews"), ::key)) }
        }
    }

    fun save(c: Context, id: String, url: String, bitmap: Bitmap, taken: Long, evicted: (Set<String>) -> Unit) {
        if (!enabled(c)) return
        enqueue(c) { files ->
            val bytes = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 76, bytes)) return@enqueue
            val removed = files.save(id, url, bytes.toByteArray(), taken)
            if (removed.isNotEmpty()) main.post { evicted(removed) }
        }
    }

    fun load(c: Context, id: String, url: String, ready: (Bitmap, Long) -> Unit) {
        if (!enabled(c)) return
        enqueue(c) { files ->
            val picture = files.read(id, url, System.currentTimeMillis()) ?: return@enqueue
            val bitmap = BitmapFactory.decodeByteArray(picture.bytes, 0, picture.bytes.size) ?: return@enqueue
            main.post { ready(bitmap, picture.taken) }
        }
    }

    fun forget(c: Context, id: String?) {
        if (id != null && enabled(c)) enqueue(c) { it.remove(id) }
    }

    /** Runs behind startup pruning. Reopening a tab must not renew a picture's lifetime or
     * replace it with the contents of a later, possibly signed-in session. */
    fun whenMissing(c: Context, id: String, missing: () -> Unit) {
        enqueue(c) { if (!it.contains(id)) main.post { missing() } }
    }

    /** At startup discard orphans, including tabs excluded by a new policy or a fresh start. */
    fun prune(c: Context, keep: Set<String>? = null) {
        val ids = if (enabled(c)) keep else emptySet()
        enqueue(c) { it.prune(ids, System.currentTimeMillis()) }
    }

    fun clear(c: Context) {
        epoch++
        TabPreviews.clearAll()
        prune(c, emptySet())
    }
}
