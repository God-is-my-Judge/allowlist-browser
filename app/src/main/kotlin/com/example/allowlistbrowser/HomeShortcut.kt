package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.text.InputFilter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.UUID
import kotlin.concurrent.thread

/** A launcher link enters the same checked navigation path as a link from another app. */
internal fun addHomeShortcut(activity: Activity, url: String, title: String, valid: () -> Boolean) {
    val page = Bookmark.of(url, title) ?: return
    val host = Allowlist.parseAddress(page.url, false)?.host ?: return
    fun failed() = Toast.makeText(activity, tr("Your Home screen couldn’t add this shortcut."), Toast.LENGTH_LONG).show()
    val manager = activity.getSystemService(ShortcutManager::class.java) ?: return failed()
    if (!manager.isRequestPinShortcutSupported) return failed()
    val name = EditText(activity).apply {
        hint = host
        isSingleLine = true
        filters = arrayOf(InputFilter.LengthFilter(45))
        setText(page.title)
        selectAll()
    }
    val body = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        val side = Ui.dp(activity, 22)
        setPadding(side, 0, side, 0)
        addView(name)
        addView(TextView(activity).apply {
            text = tr("Your launcher will receive this name and address. Access is checked each time you open it.")
            setTextColor(Ui.GREY)
        })
        addView(TextView(activity).apply {
            text = page.url
            setTextColor(Ui.INK)
            maxLines = 4
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, Ui.dp(activity, 8), 0, 0)
        })
    }
    AlertDialog.Builder(activity).setTitle(tr("Add to Home screen")).setView(android.widget.ScrollView(activity).apply { addView(body) })
        .setNegativeButton(tr("Cancel"), null).setPositiveButton(tr("Add")) { _, _ ->
            if (!valid()) {
                Toast.makeText(activity, tr("The page or its access changed."), Toast.LENGTH_SHORT).show()
                return@setPositiveButton
            }
            val label = name.text.toString().trim().ifEmpty { host }
            // Android asks for shortcut work to stay off the main thread.
            thread(name = tr("Home screen shortcut")) {
                val sent = runCatching {
                    val shortcut = ShortcutInfo.Builder(activity, UUID.randomUUID().toString())
                        .setShortLabel(label)
                        .setIcon(Icon.createWithResource(activity, R.drawable.ic_app))
                        .setIntent(Intent(activity, OpenWebLinkActivity::class.java)
                            .setAction(Intent.ACTION_VIEW).setData(Uri.parse(page.url)))
                        .build()
                    manager.requestPinShortcut(shortcut, null)
                }.getOrDefault(false)
                if (!sent) activity.runOnUiThread { failed() }
            }
        }.show()
}
