package com.bossvoice.assistant

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/**
 * Continuous 16 kHz PCM ring buffer. SpeechRecognizer does not hand us audio,
 * so we record in parallel and use the last few seconds to check the voice.
 */
class AudioTap(private val seconds: Int = 12) {

    private val ring = ShortArray(Voiceprint.SR * seconds)
    private var writePos = 0
    private var filled = 0

    @Volatile private var running = false
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        return try {
            val minBuf = AudioRecord.getMinBufferSize(
                Voiceprint.SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                Voiceprint.SR,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                if (minBuf > 0) minBuf * 4 else Voiceprint.SR
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            record = rec
            running = true
            rec.startRecording()
            thread = Thread {
                val tmp = ShortArray(1024)
                while (running) {
                    val n = try {
                        rec.read(tmp, 0, tmp.size)
                    } catch (e: Exception) {
                        -1
                    }
                    if (n > 0) synchronized(ring) {
                        for (i in 0 until n) {
                            ring[writePos] = tmp[i]
                            writePos = (writePos + 1) % ring.size
                            if (filled < ring.size) filled++
                        }
                    }
                }
            }.also {
                it.isDaemon = true
                it.start()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun stop() {
        running = false
        try {
            record?.stop()
        } catch (_: Exception) {
        }
        try {
            record?.release()
        } catch (_: Exception) {
        }
        record = null
        thread = null
        synchronized(ring) {
            writePos = 0
            filled = 0
        }
    }

    fun snapshot(sec: Double): ShortArray {
        synchronized(ring) {
            val want = minOf((Voiceprint.SR * sec).toInt(), filled)
            if (want <= 0) return ShortArray(0)
            val out = ShortArray(want)
            var p = (writePos - want + ring.size) % ring.size
            for (i in 0 until want) {
                out[i] = ring[p]
                p = (p + 1) % ring.size
            }
            return out
        }
    }
}
