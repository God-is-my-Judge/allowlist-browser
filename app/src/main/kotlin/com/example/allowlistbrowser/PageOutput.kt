package com.example.allowlistbrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.view.Gravity
import android.widget.Toast
import java.io.File
import kotlin.concurrent.thread
import org.mozilla.geckoview.GeckoSession

/** The page's own document, using Gecko's print layout. No second fetch of the address. */
internal class PageOutput(private val activity: Activity) {
    private var progress: AlertDialog? = null
    private val files = DownloadFiles(activity.filesDir)
    fun cancel() { progress?.cancel() }

    @SuppressLint("UnsafeOptInUsageError")
    fun start(session: GeckoSession, url: String, title: String, print: Boolean, allowed: () -> Boolean) {
        if (!allowed() || progress != null) return
        val name = DownloadFiles.safeName(title.ifBlank { tr("Page") }).take(115) + ".pdf"
        val busy = AlertDialog.Builder(activity).setMessage(if (print) tr("Preparing to print…") else tr("Saving PDF…"))
            .setNegativeButton(tr("Cancel")) { dialog, _ -> dialog.cancel() }.create()
        fun finish(message: String? = null) {
            if (progress !== busy) return
            progress = null
            busy.dismiss()
            if (message != null) Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
        }
        progress = busy
        busy.setCanceledOnTouchOutside(false)
        busy.show()
        busy.window?.setGravity(Gravity.BOTTOM)
        val failure = tr("Couldn’t create a PDF of this page.")
        try {
            val cancelled = java.util.concurrent.atomic.AtomicBoolean()
            val pdf = session.saveAsPdf()
            busy.setOnCancelListener {
                cancelled.set(true)
                finish()
                runCatching { pdf.cancel() }
            }
            pdf.accept({ stream ->
                if (stream == null) { finish(failure); return@accept }
                thread(name = tr("Page PDF")) {
                    val staged = runCatching {
                        stream.use { files.stage(it, name, "application/pdf", url, cancelled::get) }
                    }.getOrNull()
                    activity.runOnUiThread {
                        if (staged == null || progress !== busy || !allowed()) {
                            staged?.deleteRecursively()
                            finish(failure)
                        } else if (print) {
                            finish()
                            try {
                                activity.getSystemService(PrintManager::class.java).print(name, PdfJob(staged, name), null)
                            } catch (_: Exception) {
                                staged.deleteRecursively()
                                Toast.makeText(activity, tr("Printing is unavailable."), Toast.LENGTH_LONG).show()
                            }
                        } else if (files.finish(staged)) finish(tr("PDF saved in Downloads."))
                        else { staged.deleteRecursively(); finish(failure) }
                    }
                }
            }, { finish(failure) })
        } catch (_: Exception) { finish(failure) }
    }
}

/** A private staging file exists only for the lifetime of the system print dialog. */
private class PdfJob(private val folder: File, private val name: String) : PrintDocumentAdapter() {
    private val file = File(folder, "body")
    private fun renderer() = PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))

    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, signal: CancellationSignal,
                          result: LayoutResultCallback, extras: Bundle?) {
        if (signal.isCanceled) { result.onLayoutCancelled(); return }
        try {
            val count = renderer().use { it.pageCount }
            result.onLayoutFinished(PrintDocumentInfo.Builder(name).setPageCount(count)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), old != new)
        } catch (_: Exception) { result.onLayoutFailed(tr("Couldn’t open this PDF.")) }
    }

    override fun onWrite(ranges: Array<out PageRange>, destination: ParcelFileDescriptor,
                         signal: CancellationSignal, callback: WriteResultCallback) {
        thread(name = tr("Print page")) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(destination).use { output ->
                    if (ranges.singleOrNull() == PageRange.ALL_PAGES) file.inputStream().use { it.copyTo(output) }
                    else renderer().use { input ->
                        val document = PdfDocument()
                        try {
                            for (i in 0 until input.pageCount) {
                                if (signal.isCanceled) break
                                if (ranges.none { i in it.start..it.end }) continue
                                input.openPage(i).use { source ->
                                    val w = source.width
                                    val h = source.height
                                    val scale = minOf(2.0, 2400.0 / maxOf(w, h))
                                    val bitmap = Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1),
                                        (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                                    try {
                                        bitmap.eraseColor(Color.WHITE)
                                        source.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                        val page = document.startPage(PdfDocument.PageInfo.Builder(w, h, i + 1).create())
                                        page.canvas.drawBitmap(bitmap, null, android.graphics.Rect(0, 0, w, h), null)
                                        document.finishPage(page)
                                    } finally { bitmap.recycle() }
                                }
                            }
                            if (!signal.isCanceled) document.writeTo(output)
                        } finally { document.close() }
                    }
                }
                if (signal.isCanceled) callback.onWriteCancelled() else callback.onWriteFinished(ranges)
            } catch (_: Exception) {
                if (signal.isCanceled) callback.onWriteCancelled() else callback.onWriteFailed(tr("Printing failed."))
            }
        }
    }

    override fun onFinish() { folder.deleteRecursively() }
}
