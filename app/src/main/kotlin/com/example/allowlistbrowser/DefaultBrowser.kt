package com.example.allowlistbrowser

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView

/**
 * "Set as my default browser" on the second opening page. The first time the page appears it's a
 * line that looks like the page's folds and asks Android to make this the default browser (its own
 * dialog, from Android 10). Once tapped, and whenever the page is read again under Information, it's
 * a fold like the others: a Choose default browser button at the top, the directions under it.
 */
object DefaultBrowser {
    val TITLE get() = tr("Set as my default browser")
    private const val ASKED = "default-browser-asked"
    private const val REQUEST = 41

    /** This browser opens links from other apps. */
    fun isDefault(c: Context): Boolean = if (Build.VERSION.SDK_INT >= 29) {
        c.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_BROWSER) == true
    } else {
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/")).addCategory(Intent.CATEGORY_BROWSABLE)
        @Suppress("DEPRECATION")
        c.packageManager.resolveActivity(web, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == c.packageName
    }

    /**
     * Android's own "Set as default browser?" dialog where there is one and it can still be shown;
     * otherwise Android's Default apps screen, then Settings. Android stops showing its dialog after
     * it's been turned down twice; the directions still work.
     */
    fun ask(a: Activity) {
        Ui.prefs(a).edit().putBoolean(ASKED, true).apply()
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = a.getSystemService(RoleManager::class.java)
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_BROWSER) && !roles.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                val request = roles.createRequestRoleIntent(RoleManager.ROLE_BROWSER)
                if (runCatching { a.startActivityForResult(request, REQUEST) }.isSuccess) return
            }
        }
        for (action in listOf(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS)) {
            if (runCatching { a.startActivity(Intent(action)) }.isSuccess) return
        }
    }

    /**
     * The line or the fold, as above. [directions]: how to do it in Android Settings. [firstShowing]:
     * the page as it first appears (not read again under Information). Looks again when its window
     * comes back from Android's dialog, to say whether it took.
     */
    fun control(a: Activity, directions: CharSequence, firstShowing: Boolean): LinearLayout = object : LinearLayout(a) {
        var open = false

        init {
            orientation = VERTICAL
            draw()
        }

        fun draw() {
            removeAllViews()
            val held = isDefault(a)
            if (firstShowing && !held && !Ui.prefs(a).getBoolean(ASKED, false)) {
                // Looks like the folds beside it; it asks Android, then becomes a fold itself.
                addView(Ui.foldHead(a).apply {
                    Ui.showFold(this, TITLE, open = false, spoken = tr("{0}: opens Android's choice of default browser", TITLE))
                    setOnClickListener { open = true; ask(a); draw() }
                })
                return
            }
            val body = LinearLayout(a).apply {
                orientation = VERTICAL
                setPadding(Ui.dp(a, 18), 0, 0, Ui.dp(a, 6))
                if (!held) addView(Ui.button(a, tr("Choose default browser")) { ask(a) }.apply {
                    background = Ui.outlined(a, Ui.BLUE)
                    setTextColor(Ui.BLUE)
                }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = Ui.dp(a, 10) })
                addView(TextView(a).apply {
                    // Under the button, the directions are the other way: "Or in Android Settings, …".
                    text = if (held) tr("Allowlist Browser is your default browser. Try a link from a message.")
                        else tr("Or ") + directions.first().lowercase() + directions.drop(1)
                    textSize = 15f; setTextColor(Ui.INK); setLineSpacing(0f, 1.15f)
                })
            }
            addView(Ui.fold(a, TITLE, body, open) { open = it })
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (hasWindowFocus) draw()
        }
    }
}
