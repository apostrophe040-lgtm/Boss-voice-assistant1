package com.bossvoice.assistant

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Text-to-speech replies. Speaks, then tells the caller it is done. */
class Speaker(context: Context) {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var onDone: (() -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                try {
                    val hi = Locale("hi", "IN")
                    val en = Locale("en", "IN")
                    if (tts?.isLanguageAvailable(hi) == TextToSpeech.LANG_AVAILABLE) {
                        tts?.language = hi
                    } else {
                        tts?.language = en
                    }
                } catch (_: Exception) {
                }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        val cb = onDone
                        onDone = null
                        cb?.invoke()
                    }

                    @Deprecated("legacy callback")
                    override fun onError(utteranceId: String?) {
                        val cb = onDone
                        onDone = null
                        cb?.invoke()
                    }
                })
            }
        }
    }

    fun speak(text: String, done: (() -> Unit)? = null) {
        if (text.isBlank()) {
            done?.invoke()
            return
        }
        val engine = tts
        if (engine == null || !ready) {
            done?.invoke()
            return
        }
        onDone = done
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "boss")
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ready = false
    }
}
