"""English + Hinglish command grammar. Python mirror of CommandParser.kt.

Every rule is an ordered (pattern -> command) pair. The Android app carries the
same table, so a phrase that parses here parses there.
"""
import re

WAKE = re.compile(r"\b(hey|hay|hai|hae)\s+(siri|sirri|seeree|seree)\b", re.I)

# Devanagari -> Latin so one rule table covers both scripts.
DEV = {
    "हे सिरी": "hey siri", "हाय सिरी": "hey siri", "सिरी": "siri",
    "टॉर्च": "torch", "चालू": "chalu", "बंद": "band", "करो": "karo",
    "कर": "kar", "खोलो": "kholo", "बजाओ": "bajao", "बजा": "baja",
    "कितना": "kitna", "कितनी": "kitni", "बजे": "baje", "अलार्म": "alarm",
    "समय": "samay", "क्या": "kya", "बताओ": "batao", "दिखाओ": "dikhao",
    "भेजो": "bhejo", "लगा": "laga", "दो": "do", "मिनट": "minute",
    "सेकंड": "second", "आवाज़": "awaz", "बढ़ाओ": "badhao", "घटाओ": "ghatao",
    "वॉल्यूम": "volume", "बैटरी": "battery", "फोटो": "photo", "कॉल": "call",
    "म्यूजिक": "music", "गाना": "gana", "चालू करो": "chalu karo",
}

FILLER = re.compile(
    r"\b(please|plz|kripya|zara|thoda|abhi|now|ok|okay|hey|yaar|bhai)\b", re.I)

# Hinglish verb endings that carry no extra meaning once the rule matched.
TAIL = re.compile(
    r"\b(karo|kar do|kar|do|de do|dedo|chalu|band|kholo|khol do|bajao|baja do|"
    r"laga do|lagao|laga|bhejo|bhej do|dikhao|batao|bata do|jao|chal)\b", re.I)


DEVICES = (r"(torch|flashlight|light|batti|wifi|wi fi|internet|bluetooth|"
           r"airplane mode|flight mode|mobile data)")


def normalise(text):
    t = text.lower()
    for dev, lat in DEV.items():
        t = t.replace(dev, lat)
    t = re.sub(r"[^\w\s\u0900-\u097F]", " ", t)
    # "turn on the flashlight" / "switch off my wifi" -> "flashlight on" / "wifi off"
    t = re.sub(r"\b(?:turn|switch|put|make)\s+(on|off)\s+(?:the\s+|my\s+)?"
               + DEVICES + r"\b", r"\2 \1", t)
    t = re.sub(r"\s+", " ", t).strip()
    return t


def strip_wake(text):
    """-> (wake_found, remainder)"""
    m = WAKE.search(text)
    if not m:
        return False, text.strip()
    return True, text[m.end():].strip(" ,.-")


NUM_WORDS = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6,
             "seven": 7, "eight": 8, "nine": 9, "ten": 10, "fifteen": 15,
             "twenty": 20, "thirty": 30, "forty": 40, "fifty": 50, "sixty": 60,
             "ek": 1, "do": 2, "teen": 3, "char": 4, "paanch": 5, "panch": 5,
             "chhe": 6, "che": 6, "saat": 7, "aath": 8, "nau": 9, "das": 10,
             "pandrah": 15, "bees": 20, "tees": 30, "pachas": 40, "pachaas": 40}


def num(s):
    s = s.strip()
    if s.isdigit():
        return int(s)
    return NUM_WORDS.get(s)


RULES = [
    # --- torch / flashlight ---
    (r"\b(torch|flashlight|light|batti)\b.*\b(on|chalu|jala|jalao|start|chaalu)\b", "TORCH_ON", None),
    (r"\b(torch|flashlight|light|batti)\b.*\b(off|band|bujha|bujhao|stop)\b", "TORCH_OFF", None),
    (r"^(torch|flashlight)\b", "TORCH_ON", None),
    # --- radios ---
    (r"\b(wifi|wi fi|internet)\b.*\b(off|band)\b", "WIFI_OFF", None),
    (r"\b(wifi|wi fi|internet)\b.*\b(on|chalu|kholo)\b", "WIFI_ON", None),
    (r"\bbluetooth\b.*\b(on|chalu)\b", "BT_ON", None),
    (r"\bbluetooth\b.*\b(off|band)\b", "BT_OFF", None),
    (r"\b(airplane|flight)\b.*\b(on|chalu)\b", "AIRPLANE_ON", None),
    (r"\b(airplane|flight)\b.*\b(off|band)\b", "AIRPLANE_OFF", None),
    # --- volume / brightness ---
    (r"\b(mute|silent|silence)\b", "MUTE", None),
    (r"\b(volume|awaz|sound)\b.*\b(up|badhao|badha|increase|tez)\b", "VOL_UP", None),
    (r"\b(volume|awaz|sound)\b.*\b(down|ghatao|ghata|decrease|kam)\b", "VOL_DOWN", None),
    (r"\b(volume|awaz)\b.*?(\d{1,2}|" + "|".join(NUM_WORDS) + r")\b", "VOL_SET",
     lambda m: {"level": num(m.group(2))}),
    (r"\b(brightness|screen light)\b.*\b(up|badhao|increase)\b", "BRIGHT_UP", None),
    (r"\b(brightness|screen light)\b.*\b(down|ghatao|decrease)\b", "BRIGHT_DOWN", None),
    # --- calls / messages ---
    (r"\bcall\s+(.+)$", "CALL", lambda m: {"target": clean(m.group(1))}),
    (r"^(.+?)\s+(ko|se)\s+call\b", "CALL", lambda m: {"target": clean(m.group(1))}),
    (r"\b(whatsapp|wa)\b.*?(?:to|ko)?\s*([a-z ]+?)\s+(?:saying|message|bolo|likho|ki)\s+(.+)$",
     "WHATSAPP", lambda m: {"target": clean(m.group(2)), "text": m.group(3).strip()}),
    (r"\b(send|bhejo|bhej)\b.*?\b(message|sms|msg)\b.*?(?:to|ko)\s+([a-z ]+?)(?:\s+(?:saying|that|ki|bolo)\s+(.+))?$",
     "SEND_SMS", lambda m: {"target": clean(m.group(3)), "text": (m.group(4) or "").strip()}),
    # --- music / media ---
    (r"\b(pause|rok do|roko)\b", "MEDIA_PAUSE", None),
    (r"\b(resume|play|chalao|bajao)\b.*\b(music|song|gana|gane)\b", "MEDIA_PLAY", None),
    (r"^(play|bajao|baja)\s+(.+?)\s+(?:on|pe|par)\s+(youtube|spotify|gaana)$", "YOUTUBE",
     lambda m: {"query": clean(m.group(2))}),
    (r"^(play|bajao|baja)\b(.*)$", "MEDIA_PLAY", lambda m: {"query": clean(m.group(2))}),
    (r"\b(next|agla)\b.*\b(song|track|gana)\b", "MEDIA_NEXT", None),
    (r"\b(previous|pichla|pichhla)\b.*\b(song|track|gana)\b", "MEDIA_PREV", None),
    (r"\b(youtube|spotify|gaana)\b.*\b(play|bajao|chalao|kholo)\b", "YOUTUBE", None),
    (r"\byoutube\b\s*(.+)$", "YOUTUBE", lambda m: {"query": clean(m.group(1))}),
    # --- alarms / timers ---
    (r"\b(alarm)\b.*?\b(\d{1,2})[\s.:]+(\d{2})\b\s*(am|pm)?", "SET_ALARM",
     lambda m: {"hour": int(m.group(2)), "minute": int(m.group(3)), "ampm": m.group(4)}),
    (r"\b(alarm)\b.*?\b(\d{1,2})\s*(am|pm)\b", "SET_ALARM",
     lambda m: {"hour": int(m.group(2)), "minute": 0, "ampm": m.group(3)}),
    (r"\b(alarm)\b.*?\b(\d{1,2})\b", "SET_ALARM",
     lambda m: {"hour": int(m.group(2)), "minute": 0, "ampm": None}),
    (r"\b(alarm)\b.*\b(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|ek|do|teen|char|paanch|chhe|saat|aath|nau|das|gyarah|barah)\b\s+(ten|fifteen|twenty|thirty|forty|fifty|pandrah|bees|tees)\b", "SET_ALARM",
     lambda m: {"hour": num(m.group(2)), "minute": num(m.group(3)), "ampm": None}),
    (r"\b(alarm)\b.*\b(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|ek|do|teen|char|paanch|chhe|saat|aath|nau|das|gyarah|barah)\b\s*(baje|o clock|oclock)?",
     "SET_ALARM", lambda m: {"hour": num(m.group(2)), "minute": 0, "ampm": None}),
    (r"\b(timer)\b.*?(\d{1,3}|" + "|".join(NUM_WORDS) + r")\s*(minute|min|minute ka|second|sec)",
     "SET_TIMER", lambda m: {"minutes": num(m.group(2)),
                             "unit": "sec" if (m.group(3) or "").startswith("sec") else "min"}),
    # --- camera / screen ---
    (r"\b(take|capture|kheencho|khich)\b.*\b(photo|picture|selfie|pic)\b", "TAKE_PHOTO", None),
    (r"\b(record|shoot)\b.*\bvideo\b", "RECORD_VIDEO", None),
    (r"\b(open|kholo)\b.*\bcamera\b", "OPEN_CAMERA", None),
    (r"\bscreenshot\b", "SCREENSHOT", None),
    (r"\b(lock)\b.*\b(phone|device|screen)\b", "LOCK_DEVICE", None),
    # --- info ---
    (r"\bbattery\b", "BATTERY", None),
    (r"\b(time|samay|kitne baje)\b", "TIME", None),
    (r"\b(date|tarikh|aaj ka din)\b", "DATE", None),
    (r"\b(notifications?|messages? padho)\b", "READ_NOTIFICATIONS", None),
    (r"\b(weather|mausam)\b", "WEATHER", None),
    (r"\b(help|madad|what can you do|commands)\b", "HELP", None),
    (r"\b(stop|sleep|so jao|band ho|chup)\b", "STOP", None),
    # --- open / search / navigate ---
    (r"\b(settings|setting)\b", "OPEN_SETTINGS", None),
    (r"\b(open|launch|kholo|khol do|start)\b\s*(.+)$", "OPEN_APP", lambda m: {"app": clean(m.group(2))}),
    (r"^(.+?)\s+(kholo|khol do|open karo|chalao|chala do)$", "OPEN_APP",
     lambda m: {"app": clean(m.group(1))}),
    (r"\b(navigate|directions?|raasta|rasta)\b.*\b(to|for|ka|ki)\s+(.+)$", "NAVIGATE",
     lambda m: {"place": clean(m.group(3))}),
    (r"\b(search|google|dhundo|khojo)\b\s*(.+)$", "SEARCH", lambda m: {"query": clean(m.group(2))}),
]


def clean(s):
    s = (s or "").strip(" ,.-")
    s = TAIL.sub("", s).strip(" ,.-")
    s = FILLER.sub("", s).strip(" ,.-")
    return re.sub(r"\s+", " ", s)


def parse(text):
    """-> dict(command, args, spoken_text_after_wake) or None."""
    t = normalise(text)
    if not t:
        return None
    t = FILLER.sub("", t)
    t = re.sub(r"\s+", " ", t).strip()
    for pattern, name, extract in RULES:
        m = re.search(pattern, t)
        if not m:
            continue
        args = extract(m) if extract else {}
        if "query" in args:
            args["query"] = TAIL.sub("", args["query"]).strip(" ,.-")
        return {"command": name, "args": args, "heard": t}
    return None
