package com.bossvoice.assistant

import android.content.Context

/** Tiny settings store - no libraries needed. */
object Prefs {
    private const val FILE = "boss_voice_prefs"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun threshold(c: Context): Float = sp(c).getFloat("threshold", 0.72f)
    fun setThreshold(c: Context, v: Float) = sp(c).edit().putFloat("threshold", v).apply()

    fun gateEnabled(c: Context): Boolean = sp(c).getBoolean("gate", true)
    fun setGateEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("gate", v).apply()

    fun voiceprint(c: Context): String? = sp(c).getString("voiceprint", null)
    fun setVoiceprint(c: Context, v: String?) = sp(c).edit().putString("voiceprint", v).apply()

    fun wakeWord(c: Context): String = sp(c).getString("wake", "hey siri") ?: "hey siri"

    fun lastLog(c: Context): String = sp(c).getString("log", "") ?: ""
    fun appendLog(c: Context, line: String) {
        val kept = (lastLog(c) + line + "\n").lines().takeLast(40).joinToString("\n")
        sp(c).edit().putString("log", kept).apply()
    }
}
