package com.bossvoice.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var logView: TextView
    private val requestCode = 101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        status = findViewById(R.id.status)
        logView = findViewById(R.id.log)

        findViewById<Button>(R.id.btnPerms).setOnClickListener { askPermissions() }
        findViewById<Button>(R.id.btnEnroll).setOnClickListener { enroll() }
        findViewById<Button>(R.id.btnStart).setOnClickListener { startListening() }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            startService(Intent(this, AssistantService::class.java).setAction(AssistantService.ACTION_STOP))
            Toast.makeText(this, "Stopped", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.btnAdmin).setOnClickListener { askAdmin() }

        val sens = findViewById<SeekBar>(R.id.sens)
        sens.progress = (((Prefs.threshold(this) - 0.5f) * 100f).toInt()).coerceIn(0, 40)
        sens.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                Prefs.setThreshold(this@MainActivity, 0.5f + progress / 100f)
                refresh()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val gate = findViewById<CheckBox>(R.id.gate)
        gate.isChecked = Prefs.gateEnabled(this)
        gate.setOnCheckedChangeListener { _, checked -> Prefs.setGateEnabled(this, checked) }

        askPermissions()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val vp = Voiceprint.load(this)
        val enrolledText = if (vp == null) "Voice: not registered"
        else "Voice: registered (${vp.size} frames, strictness ${"%.2f".format(Prefs.threshold(this))})"
        status.text = enrolledText + "\nWake word: \"Hey Siri\"  |  language: English + Hinglish"
        logView.text = Prefs.lastLog(this)
    }

    private fun askPermissions() {
        val wanted = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = wanted.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            Toast.makeText(this, "Permissions already granted", Toast.LENGTH_SHORT).show()
        } else {
            requestPermissions(missing.toTypedArray(), requestCode)
        }
    }

    private fun askAdmin() {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val admin = ComponentName(this, AdminReceiver::class.java)
        if (dpm.isAdminActive(admin)) {
            Toast.makeText(this, "Already active", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Lets \"Hey Siri, lock the phone\" lock the screen."
                )
        )
    }

    private fun startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Grant the microphone permission first", Toast.LENGTH_SHORT).show()
            return
        }
        if (Voiceprint.load(this) == null) {
            Toast.makeText(this, "Register your voice first", Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(this, AssistantService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
        Toast.makeText(this, "Listening for \"Hey Siri\"", Toast.LENGTH_SHORT).show()
    }

    // ----------------------------------------------------------- enrollment --
    private fun enroll() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Grant the microphone permission first", Toast.LENGTH_SHORT).show()
            askPermissions()
            return
        }
        Thread {
            val frames = ArrayList<FloatArray>()
            for (n in 1..3) {
                ui { status.text = "Sample $n of 3 - speak normally for 3 seconds..." }
                val sample = record(3.0)
                val bad = Voiceprint.quality(sample)
                if (bad != null) {
                    ui { status.text = "Sample $n rejected: $bad. Try again." }
                    continue
                }
                val v = Voiceprint.frameVectors(Voiceprint.loudestWindow(sample, 3.0))
                if (v != null) frames.addAll(v)
            }
            ui {
                if (frames.isEmpty()) {
                    status.text = "Enrollment failed. Record somewhere quiet and try again."
                } else {
                    Prefs.setVoiceprint(this, null)
                    val total = Voiceprint.enroll(this, frames.toTypedArray())
                    status.text = "Voice registered: $total frames. You can start listening now."
                }
                refresh()
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    private fun record(seconds: Double): ShortArray {
        val n = (Voiceprint.SR * seconds).toInt()
        val out = ShortArray(n)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            Voiceprint.SR,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            n * 2
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return out
        }
        rec.startRecording()
        var off = 0
        while (off < n) {
            val r = rec.read(out, off, n - off)
            if (r <= 0) break
            off += r
        }
        try {
            rec.stop()
        } catch (_: Exception) {
        }
        rec.release()
        return out
    }

    private fun ui(block: () -> Unit) = runOnUiThread { block() }
}
