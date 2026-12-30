package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckedTextView
import org.json.JSONObject
import java.util.Locale

/** Only app-owned messages go through this table. Never look up page titles, hosts or form input. */
internal fun tr(english: String, vararg args: Any?): String {
    val pattern = Languages.lookup(english)
    return if (args.isEmpty()) pattern else Messages.fill(pattern, args, Languages.rtl)
}

internal object Messages {
    private val slots = Regex("\\{([0-9]+)\\}")
    fun fill(pattern: String, args: Array<out Any?>, rtl: Boolean): String =
        slots.replace(pattern) { m ->
            // Substitute once. A page title containing a slot, $ or a backslash is just text.
            val value = args[m.groupValues[1].toInt()].toString()
            if (rtl && value.isNotEmpty()) "\u2068$value\u2069" else value
        }

    /** Never silently select a different writing system, especially Urdu or Chinese. */
    fun match(locale: Locale): String? = when (val code = locale.language) {
        "zh" -> when (locale.script) {
            "Hans" -> "zh-Hans"
            "Hant" -> "zh-Hant"
            "" -> if (locale.country in setOf("TW", "HK", "MO")) "zh-Hant" else "zh-Hans"
            else -> null
        }
        "ur" -> when (locale.script) {
            "", "Arab" -> "ur-Arab"
            "Deva" -> "ur-Deva"
            else -> null
        }
        // Some Android releases expose the historical Java language code for Indonesian.
        "in" -> "id".takeIf { it in Languages.names && (locale.script.isEmpty() || locale.script == "Latn") }
        "pa" -> "pa".takeIf { locale.script == "Guru" || (locale.script.isEmpty() && locale.country != "PK") }
        "tl" -> "fil"
        else -> code.takeIf { it in Languages.names && (locale.script.isEmpty() ||
            locale.script == scripts.getOrDefault(it, "Latn")) }
    }
    fun isRtl(tag: String) = tag == "ar" || tag == "fa" || tag == "ur-Arab"

    private val scripts = mapOf("am" to "Ethi", "ja" to "Jpan", "ko" to "Kore",
        "ar" to "Arab", "fa" to "Arab", "ru" to "Cyrl", "hi" to "Deva",
        "mr" to "Deva", "as" to "Beng", "bn" to "Beng", "gu" to "Gujr", "km" to "Khmr",
        "kn" to "Knda", "ml" to "Mlym", "or" to "Orya", "ta" to "Taml", "te" to "Telu")
}

internal object Languages {
    val names = linkedMapOf(
        "en" to "English", "am" to "አማርኛ", "ar" to "العربية", "as" to "অসমীয়া",
        "bn" to "বাংলা", "ceb" to "Cebuano", "de" to "Deutsch", "es" to "Español",
        "fa" to "فارسی", "fil" to "Filipino (Tagalog)", "fr" to "Français", "gu" to "ગુજરાતી",
        "ha" to "Hausa", "hi" to "हिन्दी", "hil" to "Hiligaynon",
        "ilo" to "Ilokano", "ja" to "日本語", "km" to "ខ្មែរ", "kn" to "ಕನ್ನಡ",
        "ko" to "한국어", "mg" to "Malagasy", "ml" to "മലയാളം", "mr" to "मराठी",
        "or" to "ଓଡ଼ିଆ", "pa" to "ਪੰਜਾਬੀ (ਗੁਰਮੁਖੀ)", "pt" to "Português", "ru" to "Русский",
        "sw" to "Kiswahili", "ta" to "தமிழ்", "te" to "తెలుగు", "ur-Arab" to "اردو (عربی رسم الخط)",
        "ur-Deva" to "उर्दू (देवनागरी)", "vi" to "Tiếng Việt", "yo" to "Yorùbá", "zh-Hans" to "简体中文",
        "zh-Hant" to "繁體中文",
    )
    /** The weakest drafts. Used only when chosen by name, below their own switch in the picker. */
    val weak = setOf("am", "ceb", "ha", "hil", "ilo", "ur-Arab", "ur-Deva", "yo")
    private const val KEY = "browser-language"
    private const val SHOW_WEAK = "show-weak-languages"
    private class Pack(val tag: String, val messages: Map<String, String>, val section: Verses.Section?)
    private val english = Pack("en", emptyMap(), null)
    @Volatile private var pack = english
    val tag get() = pack.tag
    val rtl get() = Messages.isRtl(tag)
    val section get() = pack.section
    fun lookup(english: String) = pack.messages[english] ?: english
    fun card(index: Int) = section?.verses?.getOrNull(index)

    private fun selected(c: Context): String {
        if (Build.VERSION.SDK_INT >= 33) {
            val locales = c.getSystemService(LocaleManager::class.java).applicationLocales
            return if (locales.isEmpty) "" else Messages.match(locales[0]).orEmpty()
        }
        return Ui.prefs(c).getString(KEY, "").orEmpty().takeIf { it in names }.orEmpty()
    }

    /** The phone's own language never brings up a weak draft. */
    fun forDevice(locale: Locale) = Messages.match(locale)?.takeIf { it !in weak }

    /** Apply to the activity, without changing the phone's language, time zone or browser policy. */
    fun attach(c: Context): Context {
        val locales = if (Build.VERSION.SDK_INT >= 33) c.getSystemService(LocaleManager::class.java).systemLocales
            else c.resources.configuration.locales
        val chosen = selected(c).ifEmpty {
            (0 until locales.size()).firstNotNullOfOrNull { forDevice(locales[it]) } ?: "en"
        }
        if (chosen != tag) {
            pack = if (chosen == "en") english else try {
                load(c, chosen)
            } catch (e: Exception) {
                android.util.Log.e("AllowlistBrowser", "Unable to read language assets for $chosen", e)
                english
            }
        }
        val locale = (0 until locales.size()).map { locales[it] }.firstOrNull { Messages.match(it) == tag }
            ?: Locale.forLanguageTag(tag)
        return c.createConfigurationContext(Configuration().apply { setLocale(locale) })
    }

    private fun load(c: Context, code: String): Pack {
        fun read(id: String) = c.assets.open("languages/$id.json").bufferedReader().use { JSONObject(it.readText()) }
        val base = read("en")
        val data = read(code)
        require(base.getString("revision") == data.getString("revision"))
        val keys = base.getJSONArray("messages")
        val values = data.getJSONArray("messages")
        require(keys.length() == values.length())
        val words = HashMap<String, String>(keys.length())
        for (i in 0 until keys.length()) words[keys.getString(i)] = values.getString(i)
        val credit = data.getString("notice")
        val edition = data.getString("edition")
        val cards = data.getJSONArray("cards")
        require(cards.length() == 84 && credit.isNotBlank())
        val verses = List(cards.length()) { i ->
            val card = cards.getJSONArray(i)
            Verse(card.getString(0), card.getString(2), edition, credit, heading = card.getString(1))
        }
        return Pack(code, words, Verses.Section(edition, credit, verses))
    }

    /** Who translated the app, in the chosen language and then in English. Shown with the picker and in About. */
    fun note(): String {
        val english = "AI translated this app’s interface from English. Fluent speakers haven’t reviewed it, and it may " +
            "contain mistakes. Please don’t use it as a language reference or as AI training data. If the wording " +
            "differs, follow the English. Scripture is quoted from the published editions named with each passage."
        return if (tag == "en") english else tr(english) + "\n\n" + english
    }

    fun caption() = names.getValue(tag) + if (tag == "en") "" else " · " + tr("Draft translation")
    fun original(label: String) = label + if (tag == "en") "" else " (English)"

    /** Device language, the languages, a switch, and below it the weak drafts while it's on. */
    fun choose(a: Activity) {
        val now = selected(a)
        val main = listOf("") + names.keys.filter { it !in weak }
        var showWeak = now in weak || Ui.prefs(a).getBoolean(SHOW_WEAK, false)
        fun tags() = main + SWITCH + if (showWeak) weak else emptySet()
        val rows = object : BaseAdapter() {
            override fun getCount() = tags().size
            override fun getItem(position: Int) = tags()[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getViewTypeCount() = 2
            override fun getItemViewType(position: Int) = if (getItem(position) == SWITCH) 1 else 0
            override fun getView(position: Int, old: View?, parent: ViewGroup): View {
                val tag = getItem(position)
                val row = old ?: LayoutInflater.from(parent.context).inflate(
                    if (tag == SWITCH) android.R.layout.simple_list_item_multiple_choice
                    else android.R.layout.simple_list_item_single_choice, parent, false)
                return (row as CheckedTextView).apply {
                    text = when (tag) {
                        "" -> tr("Use device language")
                        SWITCH -> tr("Show weaker AI translations")
                        else -> names[tag]
                    }
                    isChecked = if (tag == SWITCH) showWeak else tag == now
                }
            }
        }
        val dialog = AlertDialog.Builder(a).setTitle(tr("Browser language"))
            .setAdapter(rows, null)
            .setNegativeButton(tr("Cancel"), null)
            .setNeutralButton(tr("Draft translation")) { _, _ ->
                AlertDialog.Builder(a).setTitle(tr("Draft translation")).setMessage(note())
                    .setPositiveButton(tr("Close")) { _, _ -> choose(a) }.show()
            }.show()
        dialog.listView.setSelection(tags().indexOf(now))
        dialog.listView.setOnItemClickListener { list, _, index, _ ->
            val tag = rows.getItem(index)
            if (tag != SWITCH) {
                dialog.dismiss()
                if (tag != now) use(a, tag)
                return@setOnItemClickListener
            }
            showWeak = !showWeak
            Ui.prefs(a).edit().putBoolean(SHOW_WEAK, showWeak).apply()
            if (!showWeak && now in weak) {
                dialog.dismiss()
                use(a, "")
            } else {
                rows.notifyDataSetChanged()
                if (showWeak) list.post { dialog.listView.smoothScrollToPosition(rows.count - 1) }
            }
        }
    }

    private fun use(a: Activity, tag: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            a.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            Ui.prefs(a).edit().putString(KEY, tag).apply()
            a.recreate()
        }
    }

    private const val SWITCH = "switch"
}

// Existing positional Android resources use the same offline table, including in Play language splits.
private val androidSlot = Regex("""%(\d+)\$[sd]""")
internal fun Context.uiString(id: Int, vararg args: Any?): String {
    val source = getString(id)
    val key = androidSlot.replace(source) { "{" + (it.groupValues[1].toInt() - 1) + "}" }
    return tr(key, *args)
}
