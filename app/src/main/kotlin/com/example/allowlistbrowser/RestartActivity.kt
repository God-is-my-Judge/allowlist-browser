package com.example.allowlistbrowser

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import java.io.File

/**
 * Restarts the browser after the settings change. GeckoView allows one engine per process
 * and reads its connection rules only at startup, so the whole process has to go.
 *
 * This runs in its own small process (":restart", see the manifest): it ends the browser's
 * process, opens the browser fresh, and ends itself.
 */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra(EXTRA_PID, -1)
        if (pid > 0 && pid != Process.myPid()) Process.killProcess(pid)
        marker(this).writeText("")
        startActivity(MainActivity.launcherIntent(this).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val EXTRA_PID = "pid"
        // App-private one-shot marker. The exported browser ignores restart hints from intents.
        private fun marker(c: Context) = File(c.filesDir, "restart-pending")

        fun consumeMarker(c: Context) = marker(c).delete()

        fun restart(from: Activity) {
            from.startActivity(Intent(from, RestartActivity::class.java)
                .putExtra(EXTRA_PID, Process.myPid())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            from.finishAffinity()
            Runtime.getRuntime().exit(0)
        }
    }
}
