package com.bossvoice.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * The always-on listener.
 *
 * Loop: SpeechRecognizer -> transcript -> wake word -> voice gate -> parse ->
 * DeviceController -> spoken reply -> listen again.
 * SpeechRecognizer does not expose audio, so AudioTap records in parallel and
 * the last few seconds are scored against the enrolled voiceprint.
 */
class AssistantService : Service(), RecognitionListener {

    companion object {
        private const val TAG = "BossVoice"
        private const val CHANNEL = "boss_voice"
        private const val NOTIF_ID = 42
        const val ACTION_STOP = "com.bossvoice.assistant.STOP"
    }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tap: AudioTap? = null
    private var speaker: Speaker? = null
    private var enrolled: Array<FloatArray>? = null
    private var running = false
    private var restartPending = false
    private var followUpUntil = 0L

    override fun onCreate() {
        super.onCreate()
        speaker = Speaker(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundNow()
        if (!running) start()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        main.removeCallbacksAndMessages(null)
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
        tap?.stop()
        tap = null
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }

    // ------------------------------------------------------------- lifecycle --
    private fun startForegroundNow() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Boss Voice", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, AssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Boss Voice is listening")
            .setContentText("Say \"Hey Siri\"")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun start() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            log("no microphone permission - open the app and grant it")
            return
        }
        enrolled = Voiceprint.load(this)
        if (enrolled == null) {
            log("no voice enrolled yet - open the app and register your voice")
        }
        running = true
        val t = AudioTap()
        if (!t.start()) log("audio tap failed to start (another app may hold the mic)")
        tap = t
        main.post {
            createRecognizer()
            listen()
        }
    }

    private fun createRecognizer() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(this) }
        } catch (e: Exception) {
            log("speech recognizer unavailable: ${e.message}")
            null
        }
    }

    private fun listen() {
        if (!running) return
        val r = recognizer ?: run {
            scheduleRestart(3000)
            return
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
        try {
            r.startListening(i)
        } catch (e: Exception) {
            log("startListening failed: ${e.message}")
            scheduleRestart(1500)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        if (!running || restartPending) return
        restartPending = true
        main.postDelayed({
            restartPending = false
            if (running) listen()
        }, delayMs)
    }

    // -------------------------------------------------------------- the gate --
    private fun handle(text: String) {
        if (text.isBlank()) {
            scheduleRestart(0)
            return
        }
        val norm = CommandParser.normalise(text)
        val wake = CommandParser.stripWake(norm)
        val woke = wake.first
        val rest = wake.second
        val inFollowUp = System.currentTimeMillis() < followUpUntil

        if (!woke && !inFollowUp) {
            log("ignored (no wake word): \"$norm\"")
            scheduleRestart(0)
            return
        }

        if (Prefs.gateEnabled(this)) {
            val audio = tap?.snapshot(6.0) ?: ShortArray(0)
            val window = Voiceprint.loudestWindow(audio, 3.5)
            val bad = Voiceprint.quality(window)
            val score = Voiceprint.score(enrolled, Voiceprint.frameVectors(window))
            val threshold = Prefs.threshold(this)
            log("gate: score=%.2f threshold=%.2f%s".format(
                score, threshold, if (bad != null) " ($bad)" else ""
            ))
            if (enrolled == null) {
                speak("No voice is registered yet. Open Boss Voice and register your voice.")
                return
            }
            if (bad != null || score < threshold) {
                speak("Sorry, only my owner can control this phone.")
                return
            }
        }

        if (rest.isBlank()) {
            followUpUntil = System.currentTimeMillis() + 8000
            speak("Haan, boliye")
            return
        }

        val cmd = CommandParser.parse(rest)
        if (cmd == null) {
            log("no rule for \"$rest\"")
            speak("I did not catch that")
            return
        }
        followUpUntil = 0L
        log("command: ${cmd.name} ${cmd.args}")
        if (cmd.name == "STOP") {
            speaker?.speak("Okay, sleeping") { stopSelf() }
            return
        }
        val reply = DeviceController.execute(this, cmd)
        log("reply: $reply")
        speak(reply)
    }

    private fun speak(text: String) {
        main.post {
            try {
                recognizer?.cancel()
            } catch (_: Exception) {
            }
            val sp = speaker
            if (sp == null) {
                scheduleRestart(300)
                return@post
            }
            sp.speak(text) {
                main.post { scheduleRestart(400) }
            }
        }
    }

    private fun log(line: String) {
        Log.d(TAG, line)
        Prefs.appendLog(this, line)
    }

    // ------------------------------------------------------- RecognitionListener --
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}

    override fun onError(error: Int) {
        val delay = when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 0L
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1200L
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> 2500L
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                log("microphone permission missing")
                5000L
            }
            SpeechRecognizer.ERROR_CLIENT -> {
                main.post { createRecognizer() }
                1500L
            }
            else -> 800L
        }
        scheduleRestart(delay)
    }

    override fun onResults(results: Bundle?) {
        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull().orEmpty()
        handle(text)
    }

    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}
