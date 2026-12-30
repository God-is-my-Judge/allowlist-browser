package com.example.allowlistbrowser

import android.app.Activity
import android.view.MenuItem
import org.mozilla.geckoview.BasicSelectionActionDelegate
import org.mozilla.geckoview.GeckoSession

/**
 * The menu over text selected on a page: the engine's own (Copy, Select all and the rest), with
 * Copy clean link after Copy when the selection is a link carrying tracking ([CleanLink]). Other
 * apps' text actions, such as Search or Translate, are left off: they would take the text outside
 * the list, as the address bar's menu leaves them off too.
 */
internal class PageSelection(activity: Activity, private val copy: (String) -> Unit) :
    BasicSelectionActionDelegate(activity) {

    init { enableExternalActions(false) }

    override fun getAllActions(): Array<String> = super.getAllActions().toMutableList().apply {
        add(indexOf(GeckoSession.SelectionActionDelegate.ACTION_COPY) + 1, COPY_CLEAN)
    }.toTypedArray()

    override fun isActionAvailable(id: String): Boolean =
        if (id == COPY_CLEAN) cleaned() != null else super.isActionAvailable(id)

    override fun prepareAction(id: String, item: MenuItem) {
        if (id == COPY_CLEAN) item.title = tr("Copy clean link") else super.prepareAction(id, item)
    }

    override fun performAction(id: String, item: MenuItem): Boolean {
        if (id != COPY_CLEAN) return super.performAction(id, item)
        cleaned()?.let(copy)
        clearSelection()
        return true
    }

    private fun cleaned(): String? = mSelection?.text?.let(CleanLink::cleaner)

    private companion object {
        const val COPY_CLEAN = "allowlist.COPY_CLEAN_LINK"
    }
}
