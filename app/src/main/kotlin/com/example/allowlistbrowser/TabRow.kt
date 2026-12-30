package com.example.allowlistbrowser

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView

/** The whole title opens the page. Only the buttons beside the address own a different tap. */
internal class TabRow(
    c: Context, title: String, address: String, temporary: Boolean,
    active: Boolean, divider: Boolean, reorder: Boolean, open: () -> Unit,
) : LinearLayout(c) {
    private fun dp(size: Int) = Ui.dp(context, size)

    // Bring the URL and icons a little closer to their title without shrinking the 48 dp targets.
    private val twoLines = temporary || address.isNotEmpty()
    private val detailInset = if (twoLines) dp(7) else 0
    val actions = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }

    fun action(button: View) {
        if (actions.childCount > 0) {
            actions.addView(View(context).apply { setBackgroundColor(Ui.LINE) },
                LayoutParams(dp(1), dp(16)).apply { bottomMargin = detailInset })
        }
        // A centred icon moves by half the padding. Keep it level with the text and divider.
        button.setPaddingRelative(button.paddingStart, button.paddingTop, button.paddingEnd, button.paddingBottom + 2 * detailInset)
        actions.addView(button, LayoutParams(dp(48), dp(48)))
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPaddingRelative(dp(6), 0, dp(5), 0)
        isSelected = active
        val surface = Ui.rounded(c, if (active) Ui.SAND else Ui.PAPER, radius = 15,
            stroke = Ui.LINE.takeIf { active && Ui.black })
        background = if (reorder) surface else Ui.pressable(surface)
        if (!reorder) {
            setOnClickListener { open() }
            isFocusable = true
        }
        if (divider) {
            foreground = InsetDrawable(GradientDrawable().apply {
                setColor(Ui.LINE)
                setSize(dp(1), dp(1))
            }, dp(18), 0, dp(18), 0)
            foregroundGravity = Gravity.FILL_HORIZONTAL or Gravity.BOTTOM
        }

        // The inset and active marker stay aligned as selection and group membership change.
        addView(View(c).apply {
            if (active) background = Ui.rounded(c, Ui.BLUE, radius = 2)
        }, LayoutParams(dp(3), dp(if (twoLines) 42 else 32)).apply { bottomMargin = detailInset / 2 })
        val text = LinearLayout(c).apply {
            orientation = VERTICAL
            if (twoLines) setPaddingRelative(0, dp(6), 0, 0)
        }
        addView(text, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(9) })
        text.addView(TextView(c).apply {
            this.text = title
            textSize = 17f
            setTextColor(if (active) Ui.BLUE else Ui.INK)
            if (active) setTypeface(typeface, Typeface.BOLD)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPaddingRelative(0, 0, dp(8), 0)
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        if (twoLines) {
            val details = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
            // Never let the URL truncate the temporary-session indicator.
            if (temporary) details.addView(TextView(c).apply {
                this.text = if (address.isEmpty()) tr("Temporary") else tr("Temporary · ")
                textSize = 13f
                setTextColor(Ui.GREY)
                setTypeface(typeface, Typeface.BOLD)
            }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = detailInset })
            details.addView(TextView(c).apply {
                this.text = address
                textSize = 13f
                setTextColor(Ui.GREY)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MIDDLE
            }, LayoutParams(0, WRAP_CONTENT, 1f).apply { bottomMargin = detailInset })
            details.addView(actions, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            text.addView(details, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        } else {
            // A new tab has no URL. Keep it to one compact line.
            addView(actions, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
    }
}
