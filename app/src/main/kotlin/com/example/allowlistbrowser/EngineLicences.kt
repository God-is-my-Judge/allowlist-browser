package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.ListView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A reader for the bundled notices and a single export with Mozilla's original page. */
internal object EngineLicences {
    const val ASSET = "notices/geckoview.txt"
    private const val ENGINE_NOTICE = "chrome/toolkit/content/global/license.html"

    internal data class Notice(val title: String, val text: String)

    private const val BUNDLED_TITLE = "Additional bundled engine notice: "
    private const val RUNTIME_TITLE = "Additional production runtime dependency notices"
    private val sectionStart = Regex("(?m)(?=^$BUNDLED_TITLE|^$RUNTIME_TITLE$)")
    private val tableStart = Regex("(?m)^[ \\t]+Name\n[ \\t]+Paths\n[ \\t]+License[ \\t]*\n")
    private val blankLine = Regex("\n[ \\t]*\n")

    /** Only the open headings, selected index and scroll offsets go into Android saved state. */
    class Reader(private val activity: Activity, private val open: (String) -> Unit, private val download: () -> Unit) {
        private data class Page(val name: String, val dialog: AlertDialog, val view: View, val item: Int)
        private val pages = mutableListOf<Page>()

        fun saveState(): Bundle? {
            var child: Bundle? = null
            for (page in pages.asReversed().filter { it.dialog.isShowing }) {
                child = Bundle().apply {
                    putString("name", page.name)
                    putInt("item", page.item)
                    val list = page.view as? ListView
                    putInt("first", list?.firstVisiblePosition ?: 0)
                    putInt("offset", if (list == null) page.view.scrollY else (list.getChildAt(0)?.top ?: list.paddingTop) - list.paddingTop)
                    putBundle("child", child)
                }
            }
            return child
        }

        private fun track(name: String, dialog: AlertDialog, view: View, saved: Bundle?, item: Int = -1) {
            val page = Page(name, dialog, view, item)
            pages.add(page)
            dialog.setOnDismissListener { pages.remove(page) }
            if (saved != null) view.post {
                val offset = saved.getInt("offset")
                if (view is ListView) view.setSelectionFromTop(saved.getInt("first"), offset)
                else view.scrollTo(0, offset)
            }
        }

        fun close() {
            pages.toList().asReversed().forEach { it.dialog.dismiss() }
            pages.clear()
        }

        fun show(saved: Bundle? = null) {
            val text = try {
                activity.assets.open(ASSET).bufferedReader().use { it.readText() }
            } catch (e: IOException) {
                AlertDialog.Builder(activity).setTitle(tr("GeckoView licences"))
                    .setMessage(tr("The bundled notices couldn’t be opened.")).setPositiveButton(tr("Close"), null).show()
                return
            }
            val parts = sectionStart.split(text)
            val main = parts.first()
            val source = main.substringBefore("\nLicenses\n", "")
            val mozilla = if (source.isNotEmpty()) main.removePrefix(source).trimStart() else main
            val bundled = parts.drop(1).filter { it.startsWith(BUNDLED_TITLE) }.map {
                Notice(it.substringBefore('\n').removePrefix(BUNDLED_TITLE).substringAfterLast('/'),
                    it.removePrefix(BUNDLED_TITLE).trim())
            }
            val runtime = parts.firstOrNull { it.startsWith(RUNTIME_TITLE) }
            val version = text.lineSequence().firstOrNull { it.startsWith("GeckoView ") }
            val column = column(activity)
            val body = scroll(activity, column)
            val dialog = AlertDialog.Builder(activity).setTitle(tr("GeckoView licences"))
                .setView(body).setPositiveButton(tr("Close"), null).create()

            version?.let {
                column.addView(TextView(activity).apply {
                    this.text = it
                    textSize = 16f
                    setTextColor(Ui.INK)
                    setTypeface(typeface, Typeface.BOLD)
                })
            }
            val child = saved?.getBundle("child")
            var reopen: (() -> Unit)? = null
            fun section(label: String, read: (Bundle?) -> Unit) {
                column.action(activity, label) { read(null) }
                if (child?.getString("name") == label) reopen = { read(child) }
            }
            if (source.isNotEmpty()) section(tr("Source for this build")) { state ->
                val sourceUrl = source.lineSequence().firstOrNull { it.startsWith("https://") }
                showText(Notice(tr("Source for this build"), source), state,
                    sourceUrl?.let { url -> { dialog.dismiss(); open(url) } })
            }
            section(tr("Mozilla and third-party licences")) { state ->
                val notices = mozillaIndex(mozilla)
                if (notices.isEmpty()) showText(Notice(tr("Mozilla and third-party licences"), mozilla), state)
                else showIndex(tr("Mozilla and third-party licences"), notices, state)
            }
            if (bundled.isNotEmpty()) section(tr("Additional engine notices")) { state ->
                showIndex(tr("Additional engine notices"), bundled, state)
            }
            if (runtime != null) section(tr("Runtime dependency notices")) { state ->
                showText(Notice(tr("Runtime dependency notices"), runtime.substringAfter('\n').trim()), state)
            }
            column.action(activity, tr("Download all notices (.zip)"), strong = true, click = download)
            dialog.show()
            track(tr("GeckoView licences"), dialog, body, saved)
            reopen?.invoke()
        }

        private fun showIndex(title: String, notices: List<Notice>, saved: Bundle?) {
            val index = AlertDialog.Builder(activity).setTitle(title)
                .setItems(notices.map { it.title }.toTypedArray(), null).setPositiveButton(tr("Close"), null).show()
            val list = index.listView
            track(title, index, list, saved)
            // Leave the index in place so Back returns to the same spot after reading a notice.
            list.setOnItemClickListener { _, _, position, _ -> showText(notices[position], null, item = position) }
            val child = saved?.getBundle("child") ?: return
            val position = child.getInt("item", -1)
            val notice = notices.getOrNull(position) ?: return
            if (notice.title == child.getString("name")) showText(notice, child, item = position)
        }

        private fun showText(notice: Notice, saved: Bundle?, openSource: (() -> Unit)? = null, item: Int = -1) {
            val column = column(activity)
            val body = scroll(activity, column)
            val dialog = AlertDialog.Builder(activity).setTitle(notice.title)
                .setView(body).setPositiveButton(tr("Close"), null).create()
            openSource?.let {
                column.action(activity, tr("Open exact engine source")) { dialog.dismiss(); it() }
            }
            column.addView(TextView(activity).apply {
                text = notice.text
                textSize = 15f
                setTextColor(Ui.INK)
                setLineSpacing(0f, 1.15f)
                setTextIsSelectable(true)
                setPadding(0, Ui.dp(activity, 8), 0, 0)
            })
            dialog.show()
            track(notice.title, dialog, body, saved, item)
        }
    }

    fun writeArchive(activity: Activity, openOutput: () -> OutputStream) {
        val original = ZipInputStream(activity.assets.open("omni.ja").buffered()).use { engine ->
            if (generateSequence { engine.nextEntry }.none { it.name == ENGINE_NOTICE }) {
                throw IOException("The original GeckoView licence page is missing")
            }
            engine.readBytes()
        }
        ZipOutputStream(openOutput().buffered()).use { archive ->
            archive.putNextEntry(ZipEntry("GECKOVIEW-NOTICES.txt"))
            activity.assets.open(ASSET).use { it.copyTo(archive) }
            archive.closeEntry()
            archive.putNextEntry(ZipEntry("MOZILLA-ABOUT-LICENSE.html"))
            archive.write(original)
            archive.closeEntry()
        }
    }

    /** The extracted Mozilla page repeats its contents headings as standalone lines below the table header. */
    internal fun mozillaIndex(text: String): List<Notice> {
        val table = tableStart.find(text) ?: return emptyList()
        val overview = text.substring(0, table.range.first).trim().split(blankLine)
        val first = overview.indexOf("Mozilla Public License 2.0")
        if (first < 0) return emptyList()

        val body = text.substring(table.range.last + 1)
        val headings = overview.drop(first)
        val positions = mutableListOf<Int>()
        var offset = 0
        for (heading in headings) {
            val match = Regex("(?m)^${Regex.escape(heading.trim())}[ \\t]*$").find(body, offset) ?: return emptyList()
            positions += match.range.first
            offset = match.range.last + 1
        }
        if (body.substring(0, positions.first()).isNotBlank()) return emptyList()
        val intro = overview.take(first).dropWhile { it == "Licenses" }.joinToString("\n\n")
        return listOf(Notice(tr("About Mozilla’s licences"), intro)) + headings.mapIndexed { index, heading ->
            val from = positions[index]
            val until = positions.getOrElse(index + 1) { body.length }
            Notice(heading.trim(), body.substring(from, until).substringAfter('\n').trim())
        }
    }

    private fun column(activity: Activity) = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(activity, 20), Ui.dp(activity, 12), Ui.dp(activity, 20), Ui.dp(activity, 12))
    }

    private fun scroll(activity: Activity, body: LinearLayout) = ScrollView(activity).apply {
        addView(body)
    }

    private fun LinearLayout.action(activity: Activity, label: String, strong: Boolean = false, click: () -> Unit) {
        addView(Ui.button(activity, label, strong, click), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = Ui.dp(activity, 8) })
    }
}
