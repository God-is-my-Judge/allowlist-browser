package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.webkit.URLUtil
import android.widget.Toast
import org.json.JSONObject
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.concurrent.thread

/** Web downloads use Gecko's checked response. Android's independent network downloader is not used. */
internal class BrowserDownloads(
    private val activity: Activity,
    private val store: Store,
    private val allowed: (String) -> Boolean,
) {
    private var confirm: AlertDialog? = null
    private var saving = false
    private val files = DownloadFiles(activity.filesDir)

    fun offer(response: WebResponse, fromActiveTab: Boolean) {
        val stream = response.body ?: return
        fun refuse() { thread { runCatching { stream.close() } } }
        if (!fromActiveTab || !activity.hasWindowFocus() || confirm != null || saving || response.statusCode !in 200..299) {
            refuse()
            return
        }
        // A file from the page in front of the person: say why it won't save, rather than nothing happening.
        val refusal = when {
            !store.webDownloadsEnabled() -> "Downloads are off."
            !allowed(response.uri) -> "Files download only from sites and pages on the list."
            else -> null
        }
        if (refusal != null) {
            refuse()
            message(refusal)
            return
        }
        fun header(key: String) = response.headers.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
        val mime = header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            ?.takeIf { it.matches(Regex("[a-z0-9.+_-]+/[a-z0-9.+_-]+")) } ?: "application/octet-stream"
        val name = DownloadFiles.safeName(URLUtil.guessFileName(response.uri, header("Content-Disposition"), mime))
        val size = header("Content-Length")?.toLongOrNull()
        if (size != null && size > DownloadFiles.MAX_FILE_BYTES) {
            refuse()
            message("This download is larger than 25 MB.")
            return
        }
        var accepted = false
        confirm = AlertDialog.Builder(activity).setTitle("Save download?")
            .setMessage("$name\n${Allowlist.parseAddress(response.uri)?.host.orEmpty()}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                if (!store.webDownloadsEnabled() || !allowed(response.uri)) return@setPositiveButton
                accepted = true
                saving = true
                response.setReadTimeoutMillis(20_000)
                thread {
                    val temporary = runCatching { stream.use { files.stage(it, name, mime, response.uri) } }.getOrNull()
                    activity.runOnUiThread {
                        saving = false
                        val kept = temporary != null && !activity.isDestroyed && store.webDownloadsEnabled() &&
                            allowed(response.uri) && files.finish(temporary)
                        if (!kept) temporary?.deleteRecursively()
                        if (!activity.isDestroyed) message(if (kept) "Saved to Downloads." else "Couldn’t save this download.")
                    }
                }
            }.create().also { dialog ->
                dialog.setOnDismissListener {
                    confirm = null
                    if (!accepted) refuse()
                }
                dialog.show()
            }
    }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
    fun dismiss() { confirm?.dismiss() }
}

/** Completed downloads are private until the person saves a copy through Android's picker. */
internal class DownloadFiles(filesDir: File) {
    data class Item(val folder: File, val name: String, val mime: String, val url: String) {
        val file: File get() = File(folder, "body")
    }

    private val dir = File(filesDir, "web-downloads")

    fun items(): List<Item> = dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }
        .sortedByDescending(File::lastModified).mapNotNull { folder ->
            runCatching {
                val info = JSONObject(File(folder, "info").readText())
                Item(folder, info.getString("name"), info.getString("mime"), info.getString("url"))
                    .takeIf { it.file.isFile }
            }.getOrNull()
        }

    fun stage(stream: InputStream, name: String, mime: String, url: String, cancelled: () -> Boolean = { false }): File {
        dir.mkdirs()
        val old = items()
        val space = MAX_TOTAL_BYTES - old.sumOf { it.file.length() }
        require(old.size < 50 && space > 0)
        val folder = File(dir, ".${UUID.randomUUID()}")
        check(folder.mkdir())
        try {
            File(folder, "body").outputStream().use { out ->
                val buffer = ByteArray(8_192)
                var bytes = 0L
                while (true) {
                    if (cancelled()) throw java.io.InterruptedIOException("Cancelled")
                    val n = stream.read(buffer)
                    if (n < 0) break
                    bytes += n
                    require(bytes <= minOf(MAX_FILE_BYTES, space))
                    out.write(buffer, 0, n)
                }
            }
            File(folder, "info").writeText(JSONObject().put("name", name).put("mime", mime).put("url", url).toString())
            return folder
        } catch (error: Exception) {
            folder.deleteRecursively()
            throw error
        }
    }

    fun finish(staged: File): Boolean = staged.renameTo(File(dir, staged.name.removePrefix(".")))

    companion object {
        const val MAX_FILE_BYTES = 25L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 100L * 1024 * 1024

        fun safeName(name: String): String =
            name.map { if (it.isISOControl() || it in "/\\:") '_' else it }.joinToString("")
                .trim().trimStart('.').take(120).ifBlank { "download" }
    }
}
