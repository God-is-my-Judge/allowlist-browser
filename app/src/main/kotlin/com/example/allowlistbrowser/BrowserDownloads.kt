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
    private var current: DownloadAccess? = null
    val pending get() = current != null

    /** Shares the tab and schedule checks, including while a file is still coming in. */
    fun recheck() {
        val request = current ?: return
        if (!request.check { store.webDownloadsEnabled() && allowed(it) }) dismiss()
    }

    fun destroy() {
        current?.cancel()
        dismiss()
    }
    private val files = DownloadFiles(activity.filesDir)

    fun offer(response: WebResponse, fromActiveTab: Boolean) {
        val stream = response.body ?: return
        fun refuse() { thread { runCatching { stream.close() } } }
        if (!fromActiveTab || !activity.hasWindowFocus() || pending || response.statusCode !in 200..299) {
            refuse()
            return
        }
        // A file from the page in front of the person: say why it won't save, rather than nothing happening.
        val refusal = when {
            !store.webDownloadsEnabled() -> tr("Downloads are off.")
            !allowed(response.uri) -> tr("Files download only from sites and pages on the list.")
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
            message(tr("This download is larger than 25 MB."))
            return
        }
        val request = DownloadAccess(response.uri)
        current = request
        var accepted = false
        confirm = AlertDialog.Builder(activity).setTitle(tr("Save download?"))
            .setMessage("$name\n${Allowlist.parseAddress(response.uri)?.host.orEmpty()}")
            .setNegativeButton(tr("Cancel"), null)
            .setPositiveButton(tr("Save")) { _, _ ->
                if (!store.webDownloadsEnabled() || !request.check(allowed)) return@setPositiveButton
                accepted = true
                response.setReadTimeoutMillis(20_000)
                thread {
                    val temporary = runCatching { stream.use { files.stage(it, name, mime, response.uri, request::cancelled) } }.getOrNull()
                    activity.runOnUiThread {
                        current = null
                        val kept = temporary != null && !activity.isDestroyed && store.webDownloadsEnabled() &&
                            request.check(allowed) && files.finish(temporary)
                        if (!kept) temporary?.deleteRecursively()
                        if (!activity.isDestroyed && !request.cancelled()) message(if (kept) tr("Saved to Downloads.") else tr("Couldn’t save this download."))
                    }
                }
            }.create().also { dialog ->
                dialog.setOnDismissListener {
                    confirm = null
                    if (!accepted) {
                        current = null
                        refuse()
                    }
                }
                dialog.show()
            }
    }

    private fun message(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
    fun dismiss() { confirm?.dismiss() }
}

/** Once access ends the transfer stays cancelled, even if the next window opens before the stream finishes. */
internal class DownloadAccess(private val url: String) {
    @Volatile private var closed = false
    fun cancelled() = closed
    fun cancel() { closed = true }

    // Rules are evaluated on the main thread. The worker observes only the cancellation flag.
    fun check(allowed: (String) -> Boolean): Boolean {
        if (!closed && !allowed(url)) cancel()
        return !closed
    }
}

/** Completed downloads are private until the person saves a copy through Android's picker. */
internal class DownloadFiles(filesDir: File) {
    data class Item(val folder: File, val name: String, val mime: String, val url: String) {
        val file: File get() = File(folder, "body")
    }

    private val dir = File(filesDir, "web-downloads")

    init {
        // An interrupted download or print job leaves a hidden staging folder. Only look
        // before this process has started any jobs, never while reopening the Downloads UI.
        if (opened.add(dir)) for (folder in dir.listFiles().orEmpty()) {
            if (!folder.isDirectory || !folder.name.startsWith('.')) continue
            val id = folder.name.drop(1)
            if (runCatching { UUID.fromString(id).toString() }.getOrNull() != id) continue
            File(folder, "body").delete()
            File(folder, "info").delete()
            folder.delete()
        }
    }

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
                    if (cancelled()) throw java.io.InterruptedIOException(tr("Cancelled"))
                    val n = stream.read(buffer)
                    if (cancelled()) throw java.io.InterruptedIOException(tr("Cancelled"))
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
        private val opened = java.util.concurrent.ConcurrentHashMap.newKeySet<File>()
        const val MAX_FILE_BYTES = 25L * 1024 * 1024
        private const val MAX_TOTAL_BYTES = 100L * 1024 * 1024

        fun safeName(name: String): String =
            name.map { if (it.isISOControl() || it in "/\\:") '_' else it }.joinToString("")
                .trim().trimStart('.').take(120).ifBlank { "download" }
    }
}
