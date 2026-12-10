"""Parser regression: every phrase -> expected command (or None)."""
import sys
from command_parser import parse, strip_wake, normalise

CASES = [
    ("hey siri turn on the flashlight", "TORCH_ON"),
    ("hey siri turn off the flashlight", "TORCH_OFF"),
    ("hey siri torch on", "TORCH_ON"),
    ("hey siri torch band karo", "TORCH_OFF"),
    ("hey siri flashlight chalu karo", "TORCH_ON"),
    ("hey siri wifi on karo", "WIFI_ON"),
    ("hey siri switch off my wifi", "WIFI_OFF"),
    ("hey siri bluetooth chalu karo", "BT_ON"),
    ("hey siri airplane mode on", "AIRPLANE_ON"),
    ("hey siri volume up", "VOL_UP"),
    ("hey siri awaz badhao", "VOL_UP"),
    ("hey siri volume down karo", "VOL_DOWN"),
    ("hey siri set volume to 6", "VOL_SET"),
    ("hey siri mute", "MUTE"),
    ("hey siri brightness up", "BRIGHT_UP"),
    ("hey siri call mom", "CALL"),
    ("hey siri mom ko call karo", "CALL"),
    ("hey siri send message to rahul saying i am late", "SEND_SMS"),
    ("hey siri whatsapp priya message coming home", "WHATSAPP"),
    ("hey siri play music", "MEDIA_PLAY"),
    ("hey siri pause", "MEDIA_PAUSE"),
    ("hey siri next song", "MEDIA_NEXT"),
    ("hey siri play despacito on youtube", "YOUTUBE"),
    ("hey siri youtube lofi beats", "YOUTUBE"),
    ("hey siri set alarm for 6 30", "SET_ALARM"),
    ("hey siri alarm lagao 7 baje", "SET_ALARM"),
    ("hey siri set a timer for 10 minutes", "SET_TIMER"),
    ("hey siri take a photo", "TAKE_PHOTO"),
    ("hey siri open camera", "OPEN_CAMERA"),
    ("hey siri record video", "RECORD_VIDEO"),
    ("hey siri screenshot", "SCREENSHOT"),
    ("hey siri lock the phone", "LOCK_DEVICE"),
    ("hey siri battery kitna hai", "BATTERY"),
    ("hey siri what is the battery level", "BATTERY"),
    ("hey siri what time is it", "TIME"),
    ("hey siri aaj ki date batao", "DATE"),
    ("hey siri read my notifications", "READ_NOTIFICATIONS"),
    ("hey siri weather", "WEATHER"),
    ("hey siri open whatsapp", "OPEN_APP"),
    ("hey siri instagram kholo", "OPEN_APP"),
    ("hey siri navigate to india gate", "NAVIGATE"),
    ("hey siri search best phone under 20000", "SEARCH"),
    ("hey siri open settings", "OPEN_SETTINGS"),
    ("hey siri help", "HELP"),
    ("hey siri stop", "STOP"),
    ("hey siri what can you do", "HELP"),
    # wake word not present -> caller must not run these
    ("torch on", None),   # no wake word -> pipeline never gets here
]

# phrases where the extracted arguments matter, not just the command name
ARG_CASES = [
    ("hey siri set alarm for six thirty", "SET_ALARM", {"hour": "6", "minute": "30"}),
    ("hey siri set an alarm for 6 30", "SET_ALARM", {"hour": "6", "minute": "30"}),
    ("hey siri alarm lagao 7 baje", "SET_ALARM", {"hour": "7"}),
    ("hey siri set volume to 6", "VOL_SET", {"level": "6"}),
    ("hey siri call mom", "CALL", {"target": "mom"}),
    ("hey siri set a timer for 10 minutes", "SET_TIMER", {"minutes": "10", "unit": "min"}),
]

fails = 0
for phrase, want, want_args in ARG_CASES:
    woke, rest = strip_wake(normalise(phrase))
    got = parse(rest) if woke else None
    name = got["command"] if got else None
    if name != want or any(str(got["args"].get(k)) != v for k, v in want_args.items()):
        fails += 1
        print("FAIL(args) %-44s want %s %s got %s" % (phrase, want, want_args, got))

for phrase, want in CASES:
    woke, rest = strip_wake(normalise(phrase))
    got = parse(rest) if woke else None
    name = got["command"] if got else None
    if name != want:
        fails += 1
        print("FAIL  %-52s want %-18s got %-18s rest=%r" % (phrase, want, name, rest))
total = len(CASES) + len(ARG_CASES)
print("%d/%d parser cases pass" % (total - fails, total))
sys.exit(1 if fails else 0)
