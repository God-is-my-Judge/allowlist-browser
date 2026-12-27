package com.example.allowlistbrowser

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Reader owns this engine. Only send plain text to an installed voice that can run offline. */
internal class ReadAloud(
    private val activity: Activity,
    private val changed: () -> Unit,
    private val highlight: (IntRange?) -> Unit,
) {
    enum class State { IDLE, STARTING, PLAYING, PAUSED, UNAVAILABLE }

    var state = State.IDLE
        private set
    private val prefs = Ui.prefs(activity)
    private var quarters = prefs.getInt(RATE, 4).coerceIn(2, 8)
    val speed get() = (quarters / 4f).toString().removeSuffix(".0") + "×"
    val canSlow get() = quarters > 2
    val canSpeedUp get() = quarters < 8

    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var generation = 0L
    private var text = ""
    private var cursor = 0
    private var part = IntRange.EMPTY
    private var utterance: String? = null
    private var timed = false

    fun start(content: String, from: Int) {
        release()
        text = content
        cursor = from.coerceIn(0, content.length)
        highlight(null)
        initialize()
    }

    private fun initialize() {
        state = State.STARTING
        changed()
        val id = ++generation
        try {
            engine = TextToSpeech(activity.applicationContext) { status ->
                main.post {
                    if (generation != id) return@post
                    val tts = engine ?: return@post
                    if (status != TextToSpeech.SUCCESS || !configure(tts)) {
                        unavailable()
                        return@post
                    }
                    state = State.PLAYING
                    changed()
                    next()
                }
            }
        } catch (_: Exception) { unavailable() }
    }

    private fun configure(tts: TextToSpeech): Boolean = runCatching {
        val local = tts.voices.orEmpty().filter {
            !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }
        val preferred = tts.defaultVoice
        val voice = local.firstOrNull { it == preferred } ?:
            local.firstOrNull { it.locale.language == Locale.getDefault().language } ?: local.firstOrNull()
        voice != null && tts.setVoice(voice) == TextToSpeech.SUCCESS &&
            tts.setSpeechRate(quarters / 4f) == TextToSpeech.SUCCESS &&
            tts.setOnUtteranceProgressListener(listener) == TextToSpeech.SUCCESS
    }.getOrDefault(false)

    // Speech callbacks arrive off the UI thread and can outlive stop(), a seek or a speed change.
    private fun forCurrent(id: String?, action: () -> Unit) {
        main.post { if (id != null && id == utterance) action() }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = forCurrent(utteranceId) {
            if (!timed) highlight(part)
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) = forCurrent(utteranceId) {
            val word = speechRange(part, start, end) ?: return@forCurrent
            timed = true
            cursor = word.first
            highlight(word)
        }

        override fun onDone(utteranceId: String?) = forCurrent(utteranceId) {
            cursor = part.last + 1
            next()
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) = forCurrent(utteranceId) {
            // The engine interrupted playback. Our own stops already retired their IDs.
            utterance = null
            state = State.PAUSED
            changed()
        }

        @Deprecated("TTS compatibility callback")
        override fun onError(utteranceId: String?) = forCurrent(utteranceId) { unavailable() }
    }

    private fun next() {
        val tts = engine ?: return
        // Keep the fallback highlight and the distance repeated on Resume short. Engines
        // providing range events can read longer passages without gaps between sentences.
        val limit = minOf(if (timed) 1800 else SHORT_PASSAGE, TextToSpeech.getMaxSpeechInputLength())
        part = speechPart(text, cursor, limit) ?: return stop()
        cursor = part.first
        val id = (++generation).toString()
        utterance = id
        val result = runCatching { tts.speak(text.substring(part), TextToSpeech.QUEUE_ADD, null, id) }
        if (result.getOrNull() != TextToSpeech.SUCCESS) unavailable()
    }

    fun pause() {
        if (state != State.PLAYING && state != State.STARTING) return
        utterance = null
        if (state == State.STARTING || runCatching { engine?.stop() }.getOrNull() != TextToSpeech.SUCCESS) release()
        state = State.PAUSED
        changed()
    }

    fun resume() {
        if (state != State.PAUSED) return
        if (engine == null) return initialize()
        state = State.PLAYING
        changed()
        next()
    }

    fun adjustSpeed(step: Int) {
        val value = (quarters + step).coerceIn(2, 8)
        if (value == quarters) return
        val restart = state == State.PLAYING
        if (restart) pause()
        val tts = engine
        if (state == State.PAUSED && tts != null &&
            runCatching { tts.setSpeechRate(value / 4f) }.getOrNull() != TextToSpeech.SUCCESS) {
            if (restart) resume()
            return
        }
        quarters = value
        prefs.edit().putInt(RATE, value).apply()
        if (restart) resume() else changed()
    }

    /** Re-read the installed voice on explicit Resume after visiting phone settings. */
    fun beforeSettings() {
        pause()
        release()
    }

    private fun unavailable() = finish(State.UNAVAILABLE)

    private fun release() {
        generation++
        utterance = null
        timed = false
        runCatching { engine?.stop() }
        runCatching { engine?.shutdown() }
        engine = null
    }

    fun stop() = finish(State.IDLE)

    private fun finish(finalState: State) {
        release()
        text = ""
        part = IntRange.EMPTY
        state = finalState
        highlight(null)
        changed()
    }

    private companion object { const val RATE = "reader-speech-rate-quarters" }
}

private const val SHORT_PASSAGE = 140

/** Offsets stay in the Reader text's UTF-16 coordinates, including skipped spaces. */
internal fun speechPart(text: String, from: Int, limit: Int): IntRange? {
    if (limit <= 0) return null
    var start = from.coerceIn(0, text.length)
    while (start < text.length && text[start].isWhitespace()) start++
    if (start == text.length) return null
    if (start > 0 && text[start].isLowSurrogate() && text[start - 1].isHighSurrogate()) start--
    val end = speechEnd(text, start, limit)
    return (start until end).takeUnless { it.isEmpty() }
}

internal fun speechRange(part: IntRange, start: Int, end: Int): IntRange? {
    if (start < 0 || end <= start || end > part.last - part.first + 1) return null
    return part.first + start until part.first + end
}

internal fun speechEnd(text: String, start: Int, length: Int): Int {
    val end = minOf(text.length, start + length)
    if (length <= SHORT_PASSAGE) {
        for (i in start until end) {
            if (text[i] == '\n' || (text[i] in ".!?。！？" && (i == text.lastIndex || text[i + 1].isWhitespace()))) return i + 1
        }
    }
    if (end == text.length) return end
    for (i in end - 1 downTo start + length / 2) if (text[i] in ".!?\n") return i + 1
    for (i in end - 1 downTo start + 1) if (text[i].isWhitespace()) return i + 1
    return if (text[end - 1].isHighSurrogate()) end - 1 else end
}
