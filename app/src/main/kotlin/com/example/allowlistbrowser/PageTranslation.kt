package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.TranslationsController.Language
import org.mozilla.geckoview.TranslationsController.RuntimeTranslation
import org.mozilla.geckoview.TranslationsController.SessionTranslation
import java.util.Locale

/** Supply the engine with language codes only. Neither the URL nor the page is sent to a translation website. */
internal class PageTranslation(
    private val activity: Activity, private val session: GeckoSession, private val ports: PagePorts,
    private val url: String, private val valid: () -> Boolean, private val closed: (PageTranslation) -> Unit,
) {
    companion object {
        private const val LANGUAGES_AVAILABLE = "translation-languages-available"

        /** A hint for the menu only. Opening Translate always checks again, even after a failure. */
        fun confirmed(context: Context, session: GeckoSession?): Boolean =
            (session?.translationsSessionDelegate as? State)?.translated == true ||
                Ui.prefs(context).getBoolean(LANGUAGES_AVAILABLE, false)
    }

    // Remember just the result, never the page or the languages. Dismissing a check leaves it alone.
    private fun rememberLanguages(available: Boolean) {
        val prefs = Ui.prefs(activity)
        if (prefs.getBoolean(LANGUAGES_AVAILABLE, false) != available)
            prefs.edit().putBoolean(LANGUAGES_AVAILABLE, available).apply()
    }

    class State : SessionTranslation.Delegate {
        var detected: String? = null
        var translated = false
        override fun onTranslationStateChange(session: GeckoSession, state: SessionTranslation.TranslationState?) {
            detected = state?.detectedLanguages?.docLangTag
            translated = state?.requestedTranslationPair != null && state.error.isNullOrEmpty()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val padding = Ui.dp(activity, 20)
        setPadding(padding, padding / 2, padding, padding / 2)
    }
    private val scroll = ScrollView(activity).apply { addView(body) }
    private val dialog = AlertDialog.Builder(activity).setTitle(tr("Translate")).setView(scroll)
        .setNegativeButton(tr("Close"), null).create()
    private val state = session.translationsSessionDelegate as? State
    private var cancelTranslation: (() -> Unit)? = null
    private var phase = 0

    fun dismiss() { dialog.dismiss() }

    private fun live(token: Int): Boolean {
        if (token != phase || !dialog.isShowing) return false
        if (valid()) return true
        dismiss()
        return false
    }

    private fun clear(message: String): Int {
        phase++
        handler.removeCallbacksAndMessages(null)
        body.removeAllViews()
        scroll.scrollTo(0, 0)
        body.addView(TextView(activity).apply {
            text = message
            setTextColor(Ui.INK)
            textSize = 16f
            setPadding(0, 0, 0, Ui.dp(activity, 10))
        })
        return phase
    }

    fun show() {
        dialog.setOnDismissListener {
            phase++
            handler.removeCallbacksAndMessages(null)
            cancelTranslation?.invoke()
            cancelTranslation = null
            body.removeAllViews()
            closed(this)
        }
        dialog.show()
        val engine = session.sessionTranslation ?: return deviceLanguages()
        if (state?.translated == true) {
            clear(tr("This page is translated."))
            body.addView(Ui.button(activity, tr("Show original")) {
                if (!live(phase)) return@button
                val token = clear(tr("Restoring original…"))
                engine.restoreOriginalPage().accept({
                    if (live(token)) { state.translated = false; dismiss() }
                }, { if (live(token)) clear(tr("Reload the page to see the original.")) })
            })
            return
        }
        val token = clear(tr("Checking available languages…"))
        handler.postDelayed({ if (live(token)) deviceLanguages() }, 5_000)
        RuntimeTranslation.isTranslationsEngineSupported().accept({ supported ->
            if (!live(token)) return@accept
            if (supported != true) { deviceLanguages(); return@accept }
            RuntimeTranslation.listSupportedLanguages().accept({ options ->
                if (live(token)) {
                    val from = options?.fromLanguages.orEmpty().sortedBy { it.localizedDisplayName }
                    val to = options?.toLanguages.orEmpty().sortedBy { it.localizedDisplayName }
                    if (from.any { a -> to.any { b -> a.code != b.code } }) choose(from, to)
                    else deviceLanguages()
                }
            }, { if (live(token)) deviceLanguages() })
        }, { if (live(token)) deviceLanguages() })
    }

    private fun picker(label: String, items: List<String>, selected: Int): Spinner {
        body.addView(TextView(activity).apply { text = label; setTextColor(Ui.GREY) })
        return Spinner(activity).apply {
            contentDescription = label
            minimumHeight = Ui.dp(activity, 48)
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(selected.coerceAtLeast(0))
            body.addView(this)
        }
    }

    private fun choose(from: List<Language>, to: List<Language>) {
        rememberLanguages(true)
        val ready = clear(tr("Translation runs on this phone. Language files may need to download. Site rules still apply."))
        val source = picker(tr("From"), from.map { it.localizedDisplayName ?: it.code },
            from.indexOfFirst { it.code == state?.detected })
        val target = picker(tr("To"), to.map { it.localizedDisplayName ?: it.code },
            to.indexOfFirst { it.code == Locale.getDefault().language })
        body.addView(Ui.button(activity, tr("Translate"), strong = true) {
            if (!live(ready)) return@button
            val a = from[source.selectedItemPosition].code
            val b = to[target.selectedItemPosition].code
            if (a == b) {
                android.widget.Toast.makeText(activity, tr("Choose two different languages."), android.widget.Toast.LENGTH_SHORT).show()
                return@button
            }
            val token = clear(tr("Translating…"))
            val options = SessionTranslation.TranslationOptions.Builder().downloadModel(true).build()
            val engine = session.sessionTranslation ?: return@button deviceLanguages()
            engine.translate(a, b, options).accept({
                if (live(token)) { state?.translated = true; dismiss() }
            }, { if (live(token)) deviceLanguages() })
        })
    }

    /** Only use Android language pairs already on this phone, and only on an explicit tap. */
    private fun deviceLanguages() {
        val unavailable = tr("No translation languages are available on this phone.")
        if (Build.VERSION.SDK_INT < 31) {
            rememberLanguages(false)
            clear(unavailable)
            return
        }
        val token = clear(tr("Checking this phone’s translation languages…"))
        handler.postDelayed({ if (live(token)) clear(unavailable) }, 7_000)
        DeviceTranslation.languages(activity) { pairs, settings ->
            if (!live(token)) return@languages
            rememberLanguages(pairs.isNotEmpty())
            if (pairs.isEmpty()) {
                clear(unavailable)
                if (settings != null) body.addView(Ui.button(activity, tr("Android translation settings")) {
                    runCatching { settings.send() }.onFailure { clear(tr("Couldn’t open translation settings.")) }
                })
                return@languages
            }
            val ready = clear(tr("Browser translation is unavailable. Use Android’s installed translator to read the page text here."))
            val list = picker(tr("From and to"), pairs.map { it.label }, 0)
            body.addView(Ui.button(activity, tr("Translate text"), strong = true) {
                if (!live(ready)) return@button
                val pair = pairs[list.selectedItemPosition]
                val reading = clear(tr("Reading page text…"))
                ports.ask(session, "text", 3_000) { answer ->
                    if (!live(reading)) return@ask
                    val text = answer?.takeIf { PagePorts.from(it, url) }?.optString("text")
                    if (text.isNullOrBlank()) { clear(tr("This page has no readable text.")); return@ask }
                    val translating = clear(tr("Translating…"))
                    handler.postDelayed({
                        if (live(translating)) { cancelTranslation?.invoke(); clear(tr("Translation timed out.")) }
                    }, 45_000)
                    cancelTranslation = pair.translate(activity, text) { result ->
                        if (live(translating)) clear(result ?: tr("This phone couldn’t translate the page."))
                    }
                }
            })
        }
    }
}
