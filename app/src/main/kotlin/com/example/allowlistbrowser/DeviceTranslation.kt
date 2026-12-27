package com.example.allowlistbrowser

import android.annotation.TargetApi
import android.app.Activity
import android.os.CancellationSignal
import android.view.translation.TranslationCapability
import android.view.translation.TranslationContext
import android.view.translation.TranslationManager
import android.view.translation.TranslationRequest
import android.view.translation.TranslationRequestValue
import android.view.translation.TranslationResponse
import android.view.translation.TranslationResponseValue
import android.view.translation.TranslationSpec
import android.view.translation.Translator
import kotlin.concurrent.thread

/** Keep API 31 framework types out of the older Android code path. */
@TargetApi(31)
internal class DeviceTranslation private constructor(
    private val manager: TranslationManager, private val pair: TranslationCapability,
) {
    val label = pair.sourceSpec.locale.displayName + " → " + pair.targetSpec.locale.displayName

    fun translate(activity: Activity, text: String, done: (String?) -> Unit): () -> Unit {
        val signal = CancellationSignal()
        var service: Translator? = null
        fun close() {
            signal.cancel()
            service?.destroy()
            service = null
        }
        fun finish(result: String?) {
            if (signal.isCanceled) return
            close()
            done(result)
        }
        val context = TranslationContext.Builder(pair.sourceSpec, pair.targetSpec).build()
        runCatching {
            manager.createOnDeviceTranslator(context, activity.mainExecutor) { translator ->
                if (signal.isCanceled) { translator?.destroy(); return@createOnDeviceTranslator }
                if (translator == null) { finish(null); return@createOnDeviceTranslator }
                service = translator
                // Bound binder messages and prefer paragraph boundaries on longer documents.
                var start = 0
                val translated = StringBuilder()
                fun next() {
                    if (signal.isCanceled) return
                    if (start == text.length) { finish(translated.toString()); return }
                    var end = (start + 3500).coerceAtMost(text.length)
                    if (end < text.length) {
                        val breakAt = text.lastIndexOfAny(charArrayOf('\n', ' '), end - 1)
                        if (breakAt > start + 1200) end = breakAt + 1
                        else if (text[end - 1].isHighSurrogate()) end--
                    }
                    val part = TranslationRequestValue.forText(text.substring(start, end))
                    val request = TranslationRequest.Builder().setTranslationRequestValues(listOf(part)).build()
                    runCatching {
                        translator.translate(request, signal, activity.mainExecutor) { response ->
                            if (!response.isFinalResponse || signal.isCanceled) return@translate
                            val value = response.translationResponseValues[0]
                            if (response.translationStatus != TranslationResponse.TRANSLATION_STATUS_SUCCESS ||
                                value?.statusCode != TranslationResponseValue.STATUS_SUCCESS || value.text == null) {
                                finish(null)
                            } else {
                                translated.append(value.text)
                                if (end < text.length) translated.append('\n')
                                start = end
                                next()
                            }
                        }
                    }.onFailure { finish(null) }
                }
                next()
            }
        }.onFailure { finish(null) }
        return ::close
    }

    companion object {
        fun languages(activity: Activity, done: (List<DeviceTranslation>, android.app.PendingIntent?) -> Unit) {
            val manager = activity.getSystemService(TranslationManager::class.java) ?: return done(emptyList(), null)
            thread(name = "Available translator languages") {
                val pairs = runCatching {
                    manager.getOnDeviceTranslationCapabilities(TranslationSpec.DATA_FORMAT_TEXT, TranslationSpec.DATA_FORMAT_TEXT)
                        .filter { it.state == TranslationCapability.STATE_ON_DEVICE }
                        .map { DeviceTranslation(manager, it) }.sortedBy { it.label }
                }.getOrDefault(emptyList())
                val settings = if (pairs.isEmpty()) runCatching { manager.onDeviceTranslationSettingsActivityIntent }.getOrNull() else null
                activity.runOnUiThread { done(pairs, settings) }
            }
        }
    }
}
