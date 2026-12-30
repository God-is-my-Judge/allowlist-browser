package com.example.allowlistbrowser

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView

/** Unsaved dialog state only. The activity rechecks the list and PIN session before a single save. */
internal class FileChecklist(context: Context) : LinearLayout(context) {
    private val files = linkedMapOf<YouTubeFile, CheckBox>()
    private val extra = linkedMapOf<Allowlist.Entry, CheckBox>()
    private var review: FileReview? = null
    private var showShorts: CheckBox? = null
    private var addSite: CheckBox? = null
    private fun dp(n: Int) = Ui.dp(context, n)

    init {
        orientation = VERTICAL
        setPadding(dp(20), dp(6), dp(20), dp(8))
    }

    fun note(copy: String) = addView(TextView(context).apply {
        text = copy
        textSize = 14f
        setTextColor(Ui.GREY)
        setPadding(0, dp(3), 0, dp(6))
    })

    private fun heading(title: String) = addView(TextView(context).apply {
        text = title
        textSize = 17f
        setTextColor(Ui.INK)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(12), 0, dp(4))
        if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
    })

    private fun choice(label: String, detail: String, checked: Boolean) = CheckBox(context).apply {
        val full = "$label\n$detail"
        text = SpannableString(full).apply {
            setSpan(RelativeSizeSpan(.87f), label.length + 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(Ui.GREY), label.length + 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(Ui.INK)
        textSize = 16f
        minHeight = dp(54)
        setPadding(dp(6), dp(6), 0, dp(6))
        isChecked = checked
    }.also { addView(it) }

    fun youtube(s: Settings, offerSite: Boolean) {
        if (offerSite && s.canOfferYouTubeSite()) {
            addSite = choice(tr("Add youtube.com to the allowlist"), tr("All pages and subdomains, without a timer"), false)
        }
        showShorts = choice(tr("Show Shorts, comments and recommendations"),
            tr("Regular videos and search keep their current access rules."), !s.youtubeFocus)
        if (!s.loadPictures) note(tr("Show pictures is off in Site rules. Images will stay hidden."))
        if (!s.blockOtherSites || s.generalAccessGroup != null)
            note(tr("Other permissions or general access may also let files load."))
        val defaults = s.youtubeFiles ?: YouTubeFile.recommended
        val denied = Allowlist(s.blockedSites + s.siteBlockUntil.keys)
        val granted = Allowlist(s.sites + s.alsoAllow)
        val separate = Allowlist(s.liveExtras().filterKeys { key ->
            s.allowedEntries().any { it.listKey == key && it.isYouTubeEntry() }
        }.values.flatten())
        fun file(f: YouTubeFile) {
            val status = when {
                denied.allowsHost(f.host) -> tr(" · A block or pause takes priority")
                granted.allowsHost(f.host) -> tr(" · Also on another list")
                separate.allowsHost(f.host) -> tr(" · Also approved for an entry")
                else -> ""
            }
            files[f] = choice(f.label, f.address + status, f in defaults)
        }
        heading(tr("Playback and details"))
        note(tr("Files only. Checking a host here never opens its pages. Blocks and hours still apply."))
        YouTubeFile.entries.filterNot { it.optional }.forEach(::file)
        heading(tr("Optional"))
        note(tr("Usually unnecessary for playback and search. Advertising services can track visits."))
        YouTubeFile.entries.filter { it.optional }.forEach(::file)
        note(tr("Sign-in at accounts.google.com needs separate page approval. Only approve it if you want to sign in."))
    }

    fun extras(model: FileReview) {
        if (model.entries.isEmpty()) return
        review = model
        heading(tr("Files for ") + Settings.ownerName(model.owner))
        note(tr("Each host can receive requests and supply files and scripts to this entry only. Leave unfamiliar hosts unchecked."))
        for (e in model.entries) {
            val info = KnownHosts.describe(e.host)
            val reason = when {
                e in model.saved -> tr("Already allowed for this entry")
                model.checked(e) -> tr("Suggested for this entry")
                else -> info.label
            }
            extra[e] = choice(Settings.show(e), reason, model.checked(e))
        }
    }

    fun selected(s: Settings): Settings {
        val shown = showShorts
        var updated = if (shown == null) s else s.copy(youtubeFocus = !shown.isChecked,
            youtubeFiles = files.filterValues { it.isChecked }.keys.toSet())
        if (addSite?.isChecked == true && s.canOfferYouTubeSite()) updated = updated.adding(YouTubeFile.site)
        return review?.applyTo(updated, extra.filterValues { it.isChecked }.keys) ?: updated
    }
}
