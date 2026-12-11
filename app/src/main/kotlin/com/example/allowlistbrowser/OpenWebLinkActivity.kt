package com.example.allowlistbrowser

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Send a web link to the existing tab UI, even when Settings is above it in the task. */
class OpenWebLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (intent.action == Intent.ACTION_VIEW && uri != null && uri.scheme in setOf("https", "http")) {
            startActivity(MainActivity.webLinkIntent(this, uri))
        }
        finish()
    }
}
