package com.example.allowlistbrowser

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/** No filters or exported entry point. Android stores its explicit enabled state per installed user. */
class SetupRecorded : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}

internal object InstallReceipt {
    private const val ALIAS = "allowlist-install-receipt-v1"
    private const val MAC = "HmacSHA256"

    fun initialize(context: Context, store: Store, now: Waiting.Clock) {
        if (BuildConfig.WAIT_ON_FRESH_INSTALL) {
            store.upgrade(now)
            return
        }

        val manager = context.packageManager
        val marker = ComponentName(context, SetupRecorded::class.java)
        val recorded = manager.getComponentEnabledSetting(marker) != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val file = AtomicFile(File(context.noBackupFilesDir, "setup.receipt"))
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = keys.getKey(ALIAS, null) as? SecretKey
        val valid = key != null && file.baseFile.length() == 32L &&
            MessageDigest.isEqual(file.readFully(), tag(key))

        if (recorded && (!valid || store.missingPublicSetup())) store.beginResetWait(now)
        else store.upgradePublic(now)

        // Commit any restriction before issuing a replacement. A failed write can safely be retried.
        if (!valid) {
            val generator = KeyGenerator.getInstance(MAC, "AndroidKeyStore")
            generator.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setDigests(KeyProperties.DIGEST_SHA256).build())
            val bytes = tag(generator.generateKey())
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
        }
        if (!recorded) {
            val flags = PackageManager.DONT_KILL_APP or
                (if (Build.VERSION.SDK_INT >= 30) PackageManager.SYNCHRONOUS else 0)
            manager.setComponentEnabledSetting(marker, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, flags)
        }
    }

    private fun tag(key: SecretKey): ByteArray = Mac.getInstance(MAC).run {
        init(key)
        doFinal(ALIAS.toByteArray(Charsets.UTF_8))
    }
}
