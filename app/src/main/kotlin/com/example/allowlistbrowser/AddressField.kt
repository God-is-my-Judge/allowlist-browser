package com.example.allowlistbrowser

import android.content.Context
import android.os.Build
import android.text.Editable
import android.text.NoCopySpan
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView

/**
 * The address bar's text field, which completes what's typed ([AddressCompletion]). The completion
 * follows the cursor, selected: typing goes on from what was typed, Backspace takes the completion
 * away first, a tap in the text keeps it as text, and Go opens the whole address.
 *
 * Keyboards that build a word as it's typed (composing text) replace that word with each key, and
 * a completion after it would stay behind. So the completion is taken away before the keyboard's
 * change and put back after it, and a Backspace that only takes the completion is refused to the
 * keyboard, which is told the text changed, as Firefox's address bar does.
 */
internal class AddressField(context: Context) : EditText(context) {
    init { textDirection = View.TEXT_DIRECTION_LTR }
    /** What [typed] completes to, or null; null for no completion. */
    var completer: ((typed: String) -> String?)? = null

    val connectionNote = TextView(context).apply {
        visibility = View.GONE
        gravity = Gravity.CENTER
        textSize = 14f
        setTextColor(Ui.RED)
        setPadding(Ui.dp(context, 12), Ui.dp(context, 4), Ui.dp(context, 12), Ui.dp(context, 4))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    // Only decorate the displayed text. Never append the warning to a URL or copy its color.
    private val httpColor = object : CharacterStyle(), UpdateAppearance, NoCopySpan {
        override fun updateDrawState(tp: TextPaint) { tp.color = Ui.RED }
    }

    var insecureAddress: String? = null
        set(value) {
            field = value
            updateWarning()
        }

    fun updateWarning() {
        val editing = hasFocus()
        val message = if (editing) PageConnection.explanation(insecureAddress, text) else null
        connectionWarning = !editing && insecureAddress != null
        if (message != null && connectionNote.text != message) connectionNote.text = message
        connectionNote.visibility = if (message != null) View.VISIBLE else View.GONE
        if ((connectionWarning || message != null) && text.startsWith("http://", ignoreCase = true)) {
            if (text.getSpanStart(httpColor) != 0 || text.getSpanEnd(httpColor) != 5)
                text.setSpan(httpColor, 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else if (text.getSpanStart(httpColor) >= 0) text.removeSpan(httpColor)
    }

    private var connectionWarning = false
        set(show) {
            if (field == show) return
            field = show
            if (show) {
                Ui.leadingIcon(context, this, R.drawable.ic_connection_warning, Ui.RED)
                compoundDrawablePadding = Ui.dp(context, 6)
            } else setCompoundDrawablesRelative(null, null, null, null)
            if (Build.VERSION.SDK_INT >= 30) stateDescription = if (show) tr("Connection not secure") else null
        }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (Build.VERSION.SDK_INT < 30 && connectionWarning) info.hintText = tr("Connection not secure")
    }

    private var completionStart = -1      // where the completion starts; it runs to the end
    private var changing = false          // this field is changing its own text
    private var grew = false              // the last change added to the end of the text

    private val hasCompletion get() = completionStart in 0 until length()

    init {
        addTextChangedListener(object : TextWatcher {
            private var hadSelection = false
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
                hadSelection = selectionStart != selectionEnd
            }
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                if (changing) return
                completionStart = -1      // changed by anything else: the field is plain text again
                // Typed at the end, over a selection or adding to the word: not a Backspace.
                grew = count > 0 && start + count == s.length && (count > before || hadSelection)
            }
            override fun afterTextChanged(s: Editable) {
                updateWarning()
                if (changing || !grew) return
                grew = false
                val typed = s.toString()
                // After the keyboard has put the cursor where it goes.
                post { complete(typed) }
            }
        })
    }

    private fun complete(typed: String) {
        if (!hasFocus() || text.toString() != typed || selectionStart != typed.length || selectionEnd != typed.length) return
        val whole = completer?.invoke(typed) ?: return
        if (whole.length <= typed.length || !whole.startsWith(typed)) return
        changing = true
        try {
            beginBatchEdit()
            text.append(whole, typed.length, whole.length)
            setSelection(typed.length, whole.length)
            endBatchEdit()
        } finally { changing = false }
        completionStart = typed.length
    }

    /** Takes the completion away, leaving what was typed. True if there was one. */
    private fun removeCompletion(): Boolean {
        if (!hasCompletion) { completionStart = -1; return false }
        changing = true
        try { text.delete(completionStart, length()) } finally { changing = false }
        completionStart = -1
        return true
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        // Moved off it (a tap in the text, select all): the completion is kept as text.
        if (!changing && completionStart >= 0 && (selStart != completionStart || selEnd != length())) completionStart = -1
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(connection, false) {
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (removeCompletion()) { restartKeyboard(); return false }
                return super.deleteSurroundingText(beforeLength, afterLength)
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                if (removeCompletion()) { restartKeyboard(); return false }
                return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
            }

            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                if (beforeKeyboard(text)) return false
                return super.setComposingText(text, newCursorPosition)
            }

            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                if (beforeKeyboard(text)) return false
                return super.commitText(text, newCursorPosition)
            }

            /**
             * Before the keyboard puts in [word]: true if that was a Backspace that only takes the
             * completion away. A word committed as it stands keeps the completion, so Go opens it.
             */
            private fun beforeKeyboard(word: CharSequence): Boolean {
                if (!hasCompletion) return false
                val editable = this@AddressField.text
                val start = BaseInputConnection.getComposingSpanStart(editable)
                val end = BaseInputConnection.getComposingSpanEnd(editable)
                val composing = start >= 0 && end > start
                if (composing && end - start > word.length) {
                    removeCompletion()
                    // Tells the keyboard the text changed under it, so it reads the word again.
                    finishComposingText()
                    setComposingRegion(start, end)
                    return true
                }
                if (composing && editable.subSequence(start, end).toString() == word.toString()) return false
                removeCompletion()
                return false
            }
        }
    }

    private fun restartKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.restartInput(this)
    }
}
