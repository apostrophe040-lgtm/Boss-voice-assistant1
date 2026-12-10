package com.bossvoice.assistant

/** One parsed instruction: a name plus whatever arguments the rule captured. */
data class VoiceCommand(val name: String, val args: Map<String, String> = emptyMap())
