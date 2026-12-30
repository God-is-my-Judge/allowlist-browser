package com.example.allowlistbrowser

import android.app.Activity
import android.app.Dialog
import android.text.Html
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.URLSpan
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.time.Instant
import java.time.ZonedDateTime
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

internal data class VisitProblem(val reason: String, val until: Instant? = null) {
    fun message(activity: Activity): String = if (until == null) reason else {
        val end = Ui.openingTime(activity, until.atZone(ScheduleTime.zone).toLocalDateTime())
        tr("{0} until {1}. To end it early, tap Resume in Settings › Block list.", reason, end)
    }
}

/** Review is independent of general access. Every address, including redirects, still needs
 * to be inside this request and clear of explicit blocks in both saved lists. */
internal fun Request.visitProblem(
    url: String, rules: Settings, now: ZonedDateTime? = ScheduleTime.now(),
): VisitProblem? {
    val a = Allowlist.parseAddress(url, false)
    if (a == null || a.scheme != "https" || a.port != null || '.' !in a.host ||
        a.host.endsWith(".local") || a.host.endsWith(".localhost"))
        return VisitProblem(tr("Only public HTTPS addresses can be previewed."))
    val inScope = when (this) {
        is Request.Site -> Allowlist(listOf(entry)).allows(a)
        is Request.Page -> Pages(listOf(page)).allows(a)
        is Request.Extra -> false
    }
    if (!inScope) return VisitProblem(tr("The destination on {0} is outside this request. It wasn’t opened.", a.host))
    if (rules.youtubeFocus && a.isYouTubeShort()) return VisitProblem(tr("YouTube Shorts are hidden in Admin › Site rules."))
    if (Allowlist(rules.blockedSites).allows(a) || Pages(rules.blockedPages).restricts(a))
        return VisitProblem(tr("This address on {0} is on the Block list. Previews also respect scheduled blocks.", a.host))
    if (now == null && rules.hasSchedules()) return VisitProblem(ScheduleTime.UNAVAILABLE)
    val until = rules.temporaryBlocks().filter { (target, end) ->
        end > (now?.toInstant() ?: Instant.MIN) && when (target) {
            is Request.Site -> Allowlist(listOf(target.entry)).allows(a)
            is Request.Page -> Pages(listOf(target.page)).restricts(a)
            is Request.Extra -> false
        }
    }.values.maxOrNull()
    if (until != null) return VisitProblem(tr("This address on {0} is paused", a.host), until)
    val group = rules.timedAllows().firstOrNull { now != null && it.group.pausedAt(now) && it.matches(a) }?.group
    if (group != null) return group.pause?.until?.let { VisitProblem(tr("{0} is paused", group.name), it) }
        ?: VisitProblem(tr("{0} is paused. Tap Resume in Settings › Block list to end it.", group.name))
    return null
}

internal fun Request.canVisit(url: String, rules: Settings) = visitProblem(url, rules) == null

/** Read the requested document without loading scripts, cookies or dependent resources into a tab. */
internal class RequestVisit(
    private val activity: Activity, private val request: Request, private val store: Store,
    private val authorized: () -> Boolean, private val changed: () -> Unit,
) : Dialog(activity) {
    @Volatile private var closed = false
    @Volatile private var connection: HttpsURLConnection? = null

    private lateinit var address: TextView
    private lateinit var page: TextView
    private lateinit var scroll: ScrollView

    fun visit() {
        val start = request.reviewUrl ?: return
        if (!authorized()) return
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val edge = Ui.dp(activity, 14)
        fun label(value: String, size: Float) = TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(Ui.INK)
            setPadding(0, edge / 2, 0, edge / 2)
        }
        address = label(start, 14f)
        page = label("", 17f).apply {
            movementMethod = LinkMovementMethod.getInstance()
            setLinkTextColor(Ui.BLUE)
        }
        scroll = ScrollView(activity).apply {
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(address)
                addView(page)
            })
        }
        setContentView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.PAPER)
            setPadding(edge, edge, edge, edge)
            addView(Ui.button(activity, tr("Back to requests")) { dismiss() })
            addView(label(tr("Read-only visit · Phone DNS · Scripts and sign-in disabled"), 13f))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
        show()
        window?.setLayout(MATCH_PARENT, MATCH_PARENT)
        open(start, first = true)
    }

    private fun open(url: String, first: Boolean = false) {
        if (!authorized() || closed) return
        scroll.scrollTo(0, 0)
        address.text = url
        page.text = page.context.uiString(R.string.visit_loading)
        thread(name = tr("Request preview")) {
            val loaded = runCatching { fetch(url) }
            activity.runOnUiThread {
                if (closed || !isShowing || !authorized()) return@runOnUiThread
                val result = loaded.getOrElse { error ->
                    page.text = when (error) {
                        is Unavailable -> error.issue.message(activity)
                        is SocketTimeoutException -> tr("The site took too long to respond. Try again later.")
                        is UnknownHostException -> tr("The phone couldn’t find this site. Check the address and network connection.")
                        is SSLException -> tr("A secure connection to this site couldn’t be verified.")
                        is java.io.IOException -> tr("Couldn’t reach this site. Check the connection and try again.")
                        else -> activity.uiString(R.string.visit_unavailable)
                    }
                    return@runOnUiThread
                }
                problem(result.url)?.let {
                    page.text = it.message(activity)
                    return@runOnUiThread
                }
                address.text = result.url
                page.text = result.text
                if (!first) return@runOnUiThread
                val prior = store.requestInfo()[request]
                if (result.title.isNotBlank() && prior?.title != result.title) {
                    store.saveRequests(store.requests(), mapOf(request to RequestInfo.of(result.title, prior?.reason.orEmpty())))
                    changed()
                }
            }
        }
    }

    // Build a fresh span list. No raw HTML links or Android intents can leave this dialog.
    private fun readable(base: URL, title: String, html: String): CharSequence {
        val body = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
        val prefix = if (title.isBlank()) "" else title + "\n\n"
        val content = body.toString().take(60000)
        if (content.all { it.isWhitespace() || it == '\uFFFC' }) {
            return prefix + tr("This page has no readable text without scripts. Videos and sign-in are unavailable in a preview.")
        }
        val result = SpannableString(prefix + content)
        if (prefix.isNotEmpty()) result.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
            0, title.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val rules = store.list() ?: return result
        for (link in body.getSpans(0, content.length, URLSpan::class.java).take(200)) {
            val from = body.getSpanStart(link)
            val to = body.getSpanEnd(link)
            if (from < 0 || to <= from || to > content.length || link.url.startsWith("#")) continue
            val destination = runCatching { URL(base, link.url).toExternalForm() }.getOrNull() ?: continue
            if (!request.canVisit(destination, rules)) continue
            result.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) = open(destination)
            }, from + prefix.length, to + prefix.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return result
    }

    private fun problem(url: String): VisitProblem? {
        if (closed || request !in store.requests()) return VisitProblem(tr("This request is no longer waiting."))
        val saved = store.settings()
        val pending = store.pending()
        return request.visitProblem(url, pending ?: saved ?: Settings.starter)
            ?: if (pending != null && saved != null) request.visitProblem(url, saved) else null
    }

    private class Unavailable(val issue: VisitProblem) : java.io.IOException()
    private fun unavailable(reason: String): Nothing = throw Unavailable(VisitProblem(reason))
    private data class Preview(val url: String, val title: String, val text: CharSequence)
    private fun fetch(start: String): Preview {
        var url = start
        repeat(5) {
            problem(url)?.let { throw Unavailable(it) }
            val source = URL(Allowlist.parseAddress(url, false)!!.url)
            val http = source.openConnection() as HttpsURLConnection
            connection = http
            try {
                http.instanceFollowRedirects = false
                http.useCaches = false
                http.connectTimeout = 8000
                http.readTimeout = 8000
                http.setRequestProperty("Accept", "text/html, text/plain")
                if (closed) throw java.io.InterruptedIOException()
                when (val code = http.responseCode) {
                    in 300..399 -> {
                        url = URL(source, http.getHeaderField("Location") ?: unavailable(tr("The redirect has no destination."))).toExternalForm()
                        return@repeat
                    }
                    in 200..299 -> Unit
                    401, 403 -> unavailable(tr("The site refused the read-only preview (HTTP {0}). Sign-in and scripts are disabled.", code))
                    else -> unavailable(tr("The site returned HTTP {0}. Check the address or try again later.", code))
                }
                val type = http.contentType.orEmpty().substringBefore(';').trim().lowercase()
                if (type != "text/html" && type != "text/plain") unavailable(tr("Only web pages and plain text can be previewed."))
                val bytes = ByteArrayOutputStream()
                http.inputStream.use { stream ->
                    val buffer = ByteArray(8192)
                    while (!closed && bytes.size() < 768 * 1024) {
                        val n = stream.read(buffer)
                        if (n < 0) break
                        bytes.write(buffer, 0, n)
                    }
                }
                if (closed) throw java.io.InterruptedIOException()
                val body = bytes.toString("UTF-8")
                if (type == "text/plain") return Preview(url, "", body.take(60000))
                fun read(html: String) = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().trim()
                val title = Regex("(?is)<title\\b[^>]*>([^<]*)").find(body)?.groupValues?.get(1)?.let(::read).orEmpty()
                val content = body.substringAfter(Regex("(?i)<body\\b[^>]*>").find(body)?.value ?: "", body)
                    .replace(Regex("(?is)<(script|style|svg|noscript)\\b[^>]*>.*?</\\1\\s*>"), " ")
                val heading = RequestInfo.of(title, "").title
                return Preview(url, heading, readable(source, heading, content))
            } finally {
                http.disconnect()
                connection = null
            }
        }
        unavailable(tr("The site redirected too many times."))
    }

    override fun dismiss() {
        closed = true
        connection?.let { thread { it.disconnect() } }
        super.dismiss()
    }
}
