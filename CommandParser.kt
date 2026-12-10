package com.bossvoice.assistant

/**
 * English + Hinglish command grammar. Python mirror: demo/command_parser.py.
 * Rules are ordered: the first match wins, so specific rules come first.
 */
object CommandParser {

    private val WAKE = Regex("""\b(hey|hay|hai|hae)\s+(siri|sirri|seeree|seree)\b""", RegexOption.IGNORE_CASE)

    private val DEV = linkedMapOf(
        "हे सिरी" to "hey siri", "हाय सिरी" to "hey siri", "सिरी" to "siri",
        "टॉर्च" to "torch", "चालू" to "chalu", "बंद" to "band", "करो" to "karo",
        "कर" to "kar", "खोलो" to "kholo", "बजाओ" to "bajao", "कितना" to "kitna",
        "कितनी" to "kitni", "बजे" to "baje", "अलार्म" to "alarm", "समय" to "samay",
        "क्या" to "kya", "बताओ" to "batao", "दिखाओ" to "dikhao", "भेजो" to "bhejo",
        "लगा" to "laga", "दो" to "do", "मिनट" to "minute", "सेकंड" to "second",
        "आवाज़" to "awaz", "बढ़ाओ" to "badhao", "घटाओ" to "ghatao",
        "वॉल्यूम" to "volume", "बैटरी" to "battery", "फोटो" to "photo",
        "कॉल" to "call", "म्यूजिक" to "music", "गाना" to "gana"
    )

    private const val DEVICES =
        "(torch|flashlight|light|batti|wifi|wi fi|internet|bluetooth|airplane mode|flight mode|mobile data)"

    private val NON_WORD = Regex("""[^\p{L}\p{Nd}\s]""")
    private val SPACES = Regex("""\s+""")
    private val TURN = Regex("""\b(?:turn|switch|put|make)\s+(on|off)\s+(?:the\s+|my\s+)?$DEVICES\b""")
    private val TAIL = Regex(
        """\b(karo|kar do|kar|do|de do|dedo|chalu|band|kholo|khol do|bajao|baja do|""" +
            """laga do|lagao|laga|bhejo|bhej do|dikhao|batao|bata do|jao|chal)\b"""
    )
    private val FILLER = Regex("""\b(please|plz|kripya|zara|thoda|abhi|now|ok|okay|hey|yaar|bhai)\b""")

    private val NUM_WORDS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11,
        "twelve" to 12, "fifteen" to 15, "twenty" to 20, "thirty" to 30,
        "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "paanch" to 5, "panch" to 5,
        "chhe" to 6, "che" to 6, "saat" to 7, "aath" to 8, "nau" to 9, "das" to 10,
        "pandrah" to 15, "bees" to 20, "tees" to 30, "pachas" to 40, "pachaas" to 40
    )

    private val NUM_ALT = NUM_WORDS.keys.joinToString("|")

    fun normalise(text: String): String {
        var t = text.lowercase()
        for ((dev, lat) in DEV) t = t.replace(dev, lat)
        t = NON_WORD.replace(t, " ")
        t = TURN.replace(t) { m -> "${m.groupValues[2]} ${m.groupValues[1]}" }
        return SPACES.replace(t, " ").trim()
    }

    /** true if the wake word was said; second value is what came after it. */
    fun stripWake(text: String): Pair<Boolean, String> {
        val m = WAKE.find(text) ?: return false to text.trim()
        return true to text.substring(m.range.last + 1).trim().trim(',', '.', '-')
    }

    fun clean(s: String): String {
        var t = s.trim().trim(',', '.', '-')
        t = TAIL.replace(t, "").trim().trim(',', '.', '-')
        t = FILLER.replace(t, "").trim().trim(',', '.', '-')
        return SPACES.replace(t, " ").trim()
    }

    private fun num(s: String): Int? = s.trim().toIntOrNull() ?: NUM_WORDS[s.trim()]

    private class Rule(
        val re: Regex,
        val name: String,
        val extract: ((MatchResult) -> Map<String, String>)? = null
    )

    private val RULES: List<Rule> = listOf(
        // torch
        Rule(Regex("""\b(torch|flashlight|light|batti)\b.*\b(on|chalu|jala|jalao|start|chaalu)\b"""), "TORCH_ON"),
        Rule(Regex("""\b(torch|flashlight|light|batti)\b.*\b(off|band|bujha|bujhao|stop)\b"""), "TORCH_OFF"),
        Rule(Regex("""^(torch|flashlight)\b"""), "TORCH_ON"),
        // radios
        Rule(Regex("""\b(wifi|wi fi|internet)\b.*\b(off|band)\b"""), "WIFI_OFF"),
        Rule(Regex("""\b(wifi|wi fi|internet)\b.*\b(on|chalu|kholo)\b"""), "WIFI_ON"),
        Rule(Regex("""\bbluetooth\b.*\b(on|chalu)\b"""), "BT_ON"),
        Rule(Regex("""\bbluetooth\b.*\b(off|band)\b"""), "BT_OFF"),
        Rule(Regex("""\b(airplane|flight)\b.*\b(on|chalu)\b"""), "AIRPLANE_ON"),
        Rule(Regex("""\b(airplane|flight)\b.*\b(off|band)\b"""), "AIRPLANE_OFF"),
        // volume / brightness
        Rule(Regex("""\b(mute|silent|silence)\b"""), "MUTE"),
        Rule(Regex("""\b(volume|awaz|sound)\b.*\b(up|badhao|badha|increase|tez)\b"""), "VOL_UP"),
        Rule(Regex("""\b(volume|awaz|sound)\b.*\b(down|ghatao|ghata|decrease|kam)\b"""), "VOL_DOWN"),
        Rule(
            Regex("""\b(volume|awaz)\b.*?(\d{1,2}|$NUM_ALT)\b"""), "VOL_SET"
        ) { m -> mapOf("level" to (num(m.groupValues[2]) ?: 5).toString()) },
        Rule(Regex("""\b(brightness|screen light)\b.*\b(up|badhao|increase)\b"""), "BRIGHT_UP"),
        Rule(Regex("""\b(brightness|screen light)\b.*\b(down|ghatao|decrease)\b"""), "BRIGHT_DOWN"),
        // calls / messages
        Rule(Regex("""\bcall\s+(.+)$"""), "CALL") { m -> mapOf("target" to clean(m.groupValues[1])) },
        Rule(Regex("""^(.+?)\s+(ko|se)\s+call\b"""), "CALL") { m -> mapOf("target" to clean(m.groupValues[1])) },
        Rule(
            Regex("""\b(whatsapp|wa)\b.*?(?:to|ko)?\s*([a-z ]+?)\s+(?:saying|message|bolo|likho|ki)\s+(.+)$"""),
            "WHATSAPP"
        ) { m -> mapOf("target" to clean(m.groupValues[2]), "text" to m.groupValues[3].trim()) },
        Rule(
            Regex("""\b(send|bhejo|bhej)\b.*?\b(message|sms|msg)\b.*?(?:to|ko)\s+([a-z ]+?)(?:\s+(?:saying|that|ki|bolo)\s+(.+))?$"""),
            "SEND_SMS"
        ) { m ->
            mapOf("target" to clean(m.groupValues[3]), "text" to m.groupValues[4].trim())
        },
        // media
        Rule(Regex("""\b(pause|rok do|roko)\b"""), "MEDIA_PAUSE"),
        Rule(Regex("""\b(resume|play|chalao|bajao)\b.*\b(music|song|gana|gane)\b"""), "MEDIA_PLAY"),
        Rule(
            Regex("""^(play|bajao|baja)\s+(.+?)\s+(?:on|pe|par)\s+(youtube|spotify|gaana)$"""), "YOUTUBE"
        ) { m -> mapOf("query" to clean(m.groupValues[2])) },
        Rule(Regex("""^(play|bajao|baja)\b(.*)$"""), "MEDIA_PLAY") { m ->
            mapOf("query" to clean(m.groupValues[2]))
        },
        Rule(Regex("""\b(next|agla)\b.*\b(song|track|gana)\b"""), "MEDIA_NEXT"),
        Rule(Regex("""\b(previous|pichla|pichhla)\b.*\b(song|track|gana)\b"""), "MEDIA_PREV"),
        Rule(Regex("""\b(youtube|spotify|gaana)\b.*\b(play|bajao|chalao|kholo)\b"""), "YOUTUBE"),
        Rule(Regex("""\byoutube\b\s*(.+)$"""), "YOUTUBE") { m -> mapOf("query" to clean(m.groupValues[1])) },
        // alarms / timers
        Rule(
            Regex("""\b(alarm)\b.*?\b(\d{1,2})[\s.:]+(\d{2})\b\s*(am|pm)?"""), "SET_ALARM"
        ) { m ->
            mapOf(
                "hour" to m.groupValues[2],
                "minute" to m.groupValues[3],
                "ampm" to m.groupValues[4]
            )
        },
        Rule(
            Regex("""\b(alarm)\b.*?\b(\d{1,2})\s*(am|pm)\b"""), "SET_ALARM"
        ) { m -> mapOf("hour" to m.groupValues[2], "minute" to "0", "ampm" to m.groupValues[3]) },
        Rule(
            Regex("""\b(alarm)\b.*?\b(\d{1,2})\b"""), "SET_ALARM"
        ) { m -> mapOf("hour" to m.groupValues[2], "minute" to "0", "ampm" to "") },
        Rule(
            Regex("""\b(alarm)\b.*\b(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|ek|do|teen|char|paanch|chhe|saat|aath|nau|das|gyarah|barah)\b\s+(ten|fifteen|twenty|thirty|forty|fifty|pandrah|bees|tees)\b"""),
            "SET_ALARM"
        ) { m ->
            mapOf(
                "hour" to (num(m.groupValues[2]) ?: 6).toString(),
                "minute" to (num(m.groupValues[3]) ?: 0).toString(),
                "ampm" to ""
            )
        },
        Rule(
            Regex("""\b(alarm)\b.*\b(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|ek|do|teen|char|paanch|chhe|saat|aath|nau|das|gyarah|barah)\b\s*(baje|o clock|oclock)?"""),
            "SET_ALARM"
        ) { m -> mapOf("hour" to (num(m.groupValues[2]) ?: 6).toString(), "minute" to "0", "ampm" to "") },
        Rule(
            Regex("""\b(timer)\b.*?(\d{1,3}|$NUM_ALT)\s*(minute|min|second|sec)"""), "SET_TIMER"
        ) { m ->
            mapOf(
                "minutes" to (num(m.groupValues[2]) ?: 1).toString(),
                "unit" to if (m.groupValues[3].startsWith("sec")) "sec" else "min"
            )
        },
        // camera / screen
        Rule(Regex("""\b(take|capture|kheencho|khich)\b.*\b(photo|picture|selfie|pic)\b"""), "TAKE_PHOTO"),
        Rule(Regex("""\b(record|shoot)\b.*\bvideo\b"""), "RECORD_VIDEO"),
        Rule(Regex("""\b(open|kholo)\b.*\bcamera\b"""), "OPEN_CAMERA"),
        Rule(Regex("""\bscreenshot\b"""), "SCREENSHOT"),
        Rule(Regex("""\block\b.*\b(phone|device|screen)\b"""), "LOCK_DEVICE"),
        // info
        Rule(Regex("""\bbattery\b"""), "BATTERY"),
        Rule(Regex("""\b(time|samay|kitne baje)\b"""), "TIME"),
        Rule(Regex("""\b(date|tarikh|aaj ka din)\b"""), "DATE"),
        Rule(Regex("""\b(notifications?|messages? padho)\b"""), "READ_NOTIFICATIONS"),
        Rule(Regex("""\b(weather|mausam)\b"""), "WEATHER"),
        Rule(Regex("""\b(help|madad|what can you do|commands)\b"""), "HELP"),
        Rule(Regex("""\b(stop|sleep|so jao|band ho|chup)\b"""), "STOP"),
        // open / search / navigate
        Rule(Regex("""\b(settings|setting)\b"""), "OPEN_SETTINGS"),
        Rule(Regex("""\b(open|launch|kholo|khol do|start)\b\s*(.+)$"""), "OPEN_APP") { m ->
            mapOf("app" to clean(m.groupValues[2]))
        },
        Rule(Regex("""^(.+?)\s+(kholo|khol do|open karo|chalao|chala do)$"""), "OPEN_APP") { m ->
            mapOf("app" to clean(m.groupValues[1]))
        },
        Rule(Regex("""\b(navigate|directions?|raasta|rasta)\b.*\b(to|for|ka|ki)\s+(.+)$"""), "NAVIGATE") { m ->
            mapOf("place" to clean(m.groupValues[3]))
        },
        Rule(Regex("""\b(search|google|dhundo|khojo)\b\s*(.+)$"""), "SEARCH") { m ->
            mapOf("query" to clean(m.groupValues[2]))
        }
    )

    fun parse(text: String): VoiceCommand? {
        var t = normalise(text)
        if (t.isEmpty()) return null
        t = FILLER.replace(t, "")
        t = SPACES.replace(t, " ").trim()
        for (rule in RULES) {
            val m = rule.re.find(t) ?: continue
            val args = rule.extract?.invoke(m)?.toMutableMap() ?: mutableMapOf()
            args["heard"] = t
            if (args.containsKey("query")) args["query"] = clean(args["query"] ?: "")
            return VoiceCommand(rule.name, args)
        }
        return null
    }
}
