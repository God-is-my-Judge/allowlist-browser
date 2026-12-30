package com.example.allowlistbrowser

import android.content.Context
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.view.View
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension

/** The app sends only the cutoff. The comparison runs locally in each website document. */
internal class OledBackgrounds(private val context: Context) : WebExtension.MessageDelegate {
    private val ports = mutableSetOf<WebExtension.Port>()
    private var cutoff = activeCutoff()

    private fun activeCutoff(): Int {
        val prefs = Ui.prefs(context)
        return if (prefs.getBoolean(ENABLED, true) && Ui.paletteFor(context) == BrowserTheme.Palette.BLACK) level(context) else 0
    }

    private fun send(port: WebExtension.Port) {
        try {
            port.postMessage(JSONObject().put("cutoff", cutoff))
        } catch (_: IllegalStateException) {
            ports.remove(port) // A frame may have navigated away.
        }
    }

    override fun onConnect(port: WebExtension.Port) {
        ports.add(port)
        port.setDelegate(object : WebExtension.PortDelegate {
            override fun onDisconnect(port: WebExtension.Port) { ports.remove(port) }
        })
        send(port)
    }

    fun refresh() {
        val value = activeCutoff()
        if (value == cutoff) return
        cutoff = value
        ports.toList().forEach(::send)
    }

    companion object {
        private const val ENABLED = "oled-solid-backgrounds"
        private const val LEVEL = "oled-background-cutoff"
        private const val MAX = 128
        private fun level(c: Context) = Ui.prefs(c).getInt(LEVEL, 48).coerceIn(1, MAX)

        fun controls(c: Context): View {
            val prefs = Ui.prefs(c)
            val enabled = prefs.getBoolean(ENABLED, true)
            val box = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            val details = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            val title = TextView(c).apply { setTextColor(Ui.INK); textSize = 15f }
            val before = OledSample(c)
            val after = OledSample(c)
            val slider = SeekBar(c).apply {
                max = MAX - 1
                keyProgressIncrement = 1
                progress = level(c) - 1
                minimumHeight = Ui.dp(c, 48)
                contentDescription = c.uiString(R.string.oled_slider)
            }
            fun preview(value: Int) {
                val hex = "%02X".format(java.util.Locale.ROOT, value)
                title.text = c.uiString(R.string.oled_cutoff, hex.repeat(3))
                after.cutoff = value
                if (android.os.Build.VERSION.SDK_INT >= 30) slider.stateDescription = c.uiString(R.string.oled_slider_value, value, MAX)
            }
            box.addView(Switch(c).apply {
                text = context.uiString(R.string.oled_enable)
                textSize = 16f
                setTextColor(Ui.INK)
                minHeight = Ui.dp(c, 48)
                isChecked = enabled
                setOnCheckedChangeListener { _, on ->
                    prefs.edit().putBoolean(ENABLED, on).apply()
                    details.visibility = if (on) View.VISIBLE else View.GONE
                }
            })
            box.addView(details)
            details.addView(TextView(c).apply {
                text = context.uiString(R.string.oled_explanation)
                setTextColor(Ui.GREY)
                textSize = 14f
                setPadding(0, 0, 0, Ui.dp(c, 8))
            })
            details.addView(title)
            details.addView(slider, LinearLayout.LayoutParams(-1, -2))
            details.addView(before)
            details.addView(after)
            slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                private var dragging = false
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    preview(progress + 1)
                    if (fromUser && !dragging) prefs.edit().putInt(LEVEL, progress + 1).apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    dragging = false
                    prefs.edit().putInt(LEVEL, bar.progress + 1).apply()
                }
            })
            preview(level(c))
            details.visibility = if (enabled) View.VISIBLE else View.GONE
            return box
        }
    }
}

/** The two rows draw the same 129 sRGB shades. Only the After row applies the cutoff. */
private class OledSample(c: Context) : LinearLayout(c) {
    private val ramp = object : View(c) {
        private val paint = android.graphics.Paint()
        override fun onDraw(canvas: android.graphics.Canvas) {
            val step = width / 129f
            for (shade in 0..128) {
                val value = if (shade < cutoff) 0 else shade
                paint.color = Color.rgb(value, value, value)
                canvas.drawRect(kotlin.math.round(shade * step), 0f,
                    kotlin.math.round((shade + 1) * step), height.toFloat(), paint)
            }
        }
    }
    private val label = TextView(c).apply {
        textSize = 14f
        setTextColor(Color.WHITE)
        setPadding(Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4))
        minWidth = Ui.dp(c, 68)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    var cutoff = 0
        set(value) {
            field = value
            label.text = label.context.uiString(if (value == 0) R.string.oled_before else R.string.oled_after)
            label.setBackgroundColor(if (42 < value) Color.BLACK else Color.rgb(42, 42, 42))
            ramp.invalidate()
            contentDescription = if (value == 0) context.uiString(R.string.oled_before_description)
                else context.uiString(R.string.oled_after_description, value)
        }

    init {
        orientation = HORIZONTAL
        setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 2))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        addView(label, LayoutParams(-2, -2))
        addView(ramp, LayoutParams(0, -1, 1f))
        cutoff = 0
    }
}
