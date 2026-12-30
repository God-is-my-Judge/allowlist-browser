package com.example.allowlistbrowser

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal object RequestForm {
    /** No lookup is sent to a refused address just to fill in the title. */
    fun show(activity: Activity, store: Store, request: Request, suggested: String, done: (String?) -> Unit) {
        fun field(label: String, length: Int) = EditText(activity).apply {
            hint = label
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(InputFilter.LengthFilter(length))
            maxLines = 4
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setTextColor(Ui.INK)
            setHintTextColor(Ui.GREY)
        }
        val url = request.reviewUrl
        val known = suggested.ifBlank {
            (store.bookmarks() + store.history()).firstOrNull { it.url == url }?.title.orEmpty()
        }
        val title = field(tr("Title (optional)"), RequestInfo.TITLE_LIMIT).apply { setText(known) }
        val reason = field(tr("Why are you asking? (optional)"), RequestInfo.REASON_LIMIT)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val edge = Ui.dp(activity, 22)
            setPadding(edge, 0, edge, 0)
            addView(TextView(activity).apply { text = listOf(request.name, request.note).filter { it.isNotBlank() }.joinToString("\n"); setTextColor(Ui.INK) })
            addView(title)
            addView(reason)
        }
        AlertDialog.Builder(activity).setTitle(tr("Ask for approval"))
            .setView(ScrollView(activity).apply { addView(body) })
            .setNegativeButton(tr("Cancel"), null)
            .setPositiveButton(tr("Send request")) { _, _ ->
                val pending = store.requests()
                val problem = Request.problem(request, pending, store.list())
                if (problem == null) store.saveRequests(pending + request,
                    mapOf(request to RequestInfo.of(title.text.toString(), reason.text.toString())))
                done(problem)
            }.show()
    }
}
