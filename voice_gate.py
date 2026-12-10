#!/usr/bin/env python3
"""Voice gate demo - the listening pipeline the Android app runs, on your desk.

    python3 voice_gate.py enroll --wav boss1.wav boss2.wav boss3.wav
    python3 voice_gate.py listen --wav clip.wav --text "hey siri torch on"
    python3 voice_gate.py selftest

Stages, in order:
  1. wake word   "hey siri"
  2. voice gate  is this the enrolled boss voice?
  3. command     English + Hinglish grammar
  4. action      printed as the Android call the app would make
"""
import argparse
import json
import os
import sys

import numpy as np

import mfcc
from command_parser import parse, strip_wake, normalise

HERE = os.path.dirname(os.path.abspath(__file__))
VP_PATH = os.path.join(HERE, "voiceprint.json")
THRESHOLD = 0.72        # same default as Voiceprint.kt (app has a sensitivity slider)


# ---------------------------------------------------------------- actions ----
def fake_action(cmd):
    c, a = cmd["command"], cmd["args"]
    table = {
        "TORCH_ON": "CameraManager.setTorchEnabled(true)",
        "TORCH_OFF": "CameraManager.setTorchEnabled(false)",
        "WIFI_ON": "startActivity(Settings.Panel.ACTION_WIFI)   [Android 10+ blocks silent toggles]",
        "WIFI_OFF": "startActivity(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)",
        "BT_ON": "startActivity(Settings.Panel.ACTION_BLUETOOTH)",
        "BT_OFF": "startActivity(Settings.Panel.ACTION_BLUETOOTH)",
        "AIRPLANE_ON": "startActivity(Settings.Panel.ACTION_AIRPLANE_MODE)",
        "AIRPLANE_OFF": "startActivity(Settings.Panel.ACTION_AIRPLANE_MODE)",
        "MUTE": "audioManager.adjustStreamVolume(RING, ADJUST_MUTE, 0)",
        "VOL_UP": "audioManager.adjustStreamVolume(MUSIC, ADJUST_RAISE, FLAG_SHOW_UI)",
        "VOL_DOWN": "audioManager.adjustStreamVolume(MUSIC, ADJUST_LOWER, FLAG_SHOW_UI)",
        "VOL_SET": "audioManager.setStreamVolume(MUSIC, %s, 0)" % a.get("level"),
        "BRIGHT_UP": "Settings.System.putInt(SCREEN_BRIGHTNESS, +10%)",
        "BRIGHT_DOWN": "Settings.System.putInt(SCREEN_BRIGHTNESS, -10%)",
        "MEDIA_PLAY": "dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY)",
        "MEDIA_PAUSE": "dispatchMediaKeyEvent(KEYCODE_MEDIA_PAUSE)",
        "MEDIA_NEXT": "dispatchMediaKeyEvent(KEYCODE_MEDIA_NEXT)",
        "MEDIA_PREV": "dispatchMediaKeyEvent(KEYCODE_MEDIA_PREVIOUS)",
        "YOUTUBE": "ACTION_VIEW  youtube://results?search_query=%s" % a.get("query", ""),
        "OPEN_CAMERA": "ACTION_IMAGE_CAPTURE",
        "TAKE_PHOTO": "ACTION_IMAGE_CAPTURE + shutter",
        "RECORD_VIDEO": "ACTION_VIDEO_CAPTURE",
        "SCREENSHOT": "AccessibilityService.takeScreenshot()",
        "LOCK_DEVICE": "devicePolicyManager.lockNow()",
        "BATTERY": "batteryManager.getIntProperty(BATTERY_PROPERTY_CAPACITY)",
        "TIME": "SimpleDateFormat('h:mm a').format(now)",
        "DATE": "SimpleDateFormat('dd MMM yyyy').format(now)",
        "READ_NOTIFICATIONS": "notificationListener.getActiveNotifications()",
        "OPEN_SETTINGS": "ACTION_SETTINGS",
        "HELP": "speak(command list)",
        "STOP": "service.stopListening(); speak('ok, sleeping')",
        "OPEN_APP": "getLaunchIntentForPackage(%s)" % a.get("app"),
        "SEARCH": "ACTION_WEB_SEARCH  %s" % a.get("query"),
        "NAVIGATE": "geo:0,0?q=%s" % a.get("place"),
        "CALL": "ACTION_CALL  tel:<lookup(%s)>" % a.get("target"),
        "SEND_SMS": "SmsManager.sendTextMessage(<%s>, ..., %s)" % (a.get("target"), a.get("text")),
        "WHATSAPP": "WhatsApp intent -> %s : %s" % (a.get("target"), a.get("text")),
        "SET_ALARM": "AlarmClock.ACTION_SET_ALARM %02d:%02d" % (
            (a.get("hour") or 0) % 24, a.get("minute") or 0),
        "SET_TIMER": "AlarmClock.ACTION_SET_TIMER %s %s" % (a.get("minutes"), a.get("unit")),
        "WEATHER": "ACTION_WEB_SEARCH  weather today",
    }
    return table.get(c, "unknown command")


# ------------------------------------------------------------- voiceprint ----
def enroll(paths):
    frames, used = [], 0
    for p in paths:
        x, _ = mfcc.read_wav(p)
        bad = mfcc.quality(x)
        if bad:
            print("  skip %-24s (%s)" % (os.path.basename(p), bad))
            continue
        v = mfcc.frame_vectors(x)
        if v is None:
            print("  skip %-24s (no voiced frames)" % os.path.basename(p))
            continue
        frames.append(v)
        used += 1
        print("  enrolled %-22s %d frames" % (os.path.basename(p), len(v)))
    if not frames:
        raise SystemExit("no usable recordings - record 3 x 3 s of normal speech")
    allf = np.vstack(frames)
    if len(allf) > 400:
        allf = allf[np.linspace(0, len(allf) - 1, 400).astype(int)]
    return allf.astype(np.float32), used


def run_pipeline(wav, text, enrolled, speak=print):
    x, _ = mfcc.read_wav(wav)
    heard = normalise(text) if text else ""
    woke, rest = strip_wake(heard)

    print("  1 wake word   : %s  -> \"%s\"" % ("HIT" if woke else "MISS", rest or "-"))
    if not woke:
        speak("  = ignored (no wake word)")
        return False

    bad = mfcc.quality(x)
    s = mfcc.score(enrolled, mfcc.frame_vectors(x))
    ok = bad is None and s >= THRESHOLD
    print("  2 voice gate  : score %.3f (threshold %.2f)%s -> %s"
          % (s, THRESHOLD, "  [%s]" % bad if bad else "", "BOSS" if ok else "REJECTED"))
    if not ok:
        speak("  = ignored (voice not enrolled)")
        return False

    cmd = parse(rest)
    if not cmd:
        print("  3 command     : no rule matched -> \"I did not catch that\"")
        return False
    print("  3 command     : %s %s" % (cmd["command"], cmd["args"] or ""))
    print("  4 action      : %s" % fake_action(cmd))
    return True


# ------------------------------------------------------------------ synth ----
def synth_voice(f0, formants, dur=2.4, seed=0):
    """A stand-in 'speaker' for the self-test: pulse train at f0 through three
    formant resonators. It is a signal generator, not a human voice - it proves
    the gate logic, it does not prove real-world accuracy."""
    rng = np.random.default_rng(seed)
    n = int(mfcc.SR * dur)
    t = np.arange(n) / mfcc.SR
    f0_track = f0 * (1.0 + 0.05 * np.sin(2 * np.pi * 1.7 * t))
    phase = np.cumsum(f0_track / mfcc.SR)
    pulses = np.zeros(n)
    pulses[np.where(np.diff(np.floor(phase)) > 0)[0]] = 1.0
    sig = np.zeros(n)
    for f, bw, g in formants:
        r = float(np.exp(-np.pi * bw / mfcc.SR))
        a1, a2 = 2.0 * r * np.cos(2 * np.pi * f / mfcc.SR), -r * r
        y = [0.0] * n
        for i in range(2, n):
            y[i] = pulses[i] + a1 * y[i - 1] + a2 * y[i - 2]
        sig += g * np.asarray(y)
    sig = sig * (0.55 + 0.45 * np.sin(2 * np.pi * 3.1 * t))      # syllables
    sig += 0.004 * rng.standard_normal(n)                        # breath noise
    return (sig / (np.max(np.abs(sig)) + 1e-9) * 0.6).astype(np.float32)


def selftest():
    boss = [(700, 130, 1.0), (1220, 160, 0.6), (2600, 220, 0.3)]
    enrolled, _ = enroll_from([synth_voice(112, boss, seed=1),
                               synth_voice(112, boss, seed=2),
                               synth_voice(113, boss, seed=3)])
    cases = [
        ("boss, new take       ", synth_voice(112, boss, seed=11), True),
        ("boss, new take 2     ", synth_voice(114, boss, seed=12), True),
        ("another male (133Hz) ", synth_voice(133, [(560, 120, 1.0), (1560, 150, 0.7), (3100, 240, 0.4)], seed=3), False),
        ("another male (120Hz) ", synth_voice(120, [(640, 130, 1.0), (1300, 160, 0.6), (2700, 220, 0.3)], seed=7), False),
        ("another female (214) ", synth_voice(214, [(880, 160, 1.0), (1900, 200, 0.6), (3400, 260, 0.3)], seed=4), False),
        ("silence              ", np.zeros(mfcc.SR * 2, dtype=np.float32), False),
    ]
    print("  %-22s %6s  %-7s %-8s %s" % ("speaker", "score", "gate", "expected", "result"))
    fails = 0
    for name, sig, expect in cases:
        s = mfcc.score(enrolled, mfcc.frame_vectors(sig))
        got = (mfcc.quality(sig) is None) and s >= THRESHOLD
        ok = got == expect
        fails += 0 if ok else 1
        print("  %-22s %6.3f  %-7s %-8s %s" % (name, s, "BOSS" if got else "REJECT",
                                               "accept" if expect else "reject",
                                               "PASS" if ok else "FAIL"))
    return fails


def enroll_from(arrs):
    frames = [v for v in (mfcc.frame_vectors(a) for a in arrs) if v is not None]
    allf = np.vstack(frames)
    if len(allf) > 400:
        allf = allf[np.linspace(0, len(allf) - 1, 400).astype(int)]
    return allf.astype(np.float32), len(frames)


# ------------------------------------------------------------------- main ----
def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    e = sub.add_parser("enroll", help="register the boss voice")
    e.add_argument("--wav", nargs="+", required=True)
    l = sub.add_parser("listen", help="run one utterance through the pipeline")
    l.add_argument("--wav", required=True)
    l.add_argument("--text", default="", help="what was said (on the phone: SpeechRecognizer output)")
    l.add_argument("--voiceprint", default=VP_PATH)
    sub.add_parser("selftest", help="synthetic boss vs intruder check")
    a = ap.parse_args()

    if a.cmd == "enroll":
        print("enrolling boss voice from %d clip(s)" % len(a.wav))
        vp, used = enroll(a.wav)
        json.dump({"version": 1, "dim": int(vp.shape[1]), "frames": int(vp.shape[0]),
                   "threshold": THRESHOLD, "vectors": vp.round(5).tolist()},
                  open(VP_PATH, "w"))
        print("wrote %s : %d frames x %d coeffs from %d clip(s), threshold %.2f"
              % (VP_PATH, vp.shape[0], vp.shape[1], used, THRESHOLD))

    elif a.cmd == "listen":
        vp = np.array(json.load(open(a.voiceprint))["vectors"], dtype=np.float32)
        print("clip: %s" % os.path.basename(a.wav))
        ok = run_pipeline(a.wav, a.text, vp)
        print("result: %s" % ("EXECUTED" if ok else "IGNORED"))

    else:
        fails = selftest()
        print("\nselftest: %s" % ("all cases pass" if fails == 0 else "%d case(s) FAILED" % fails))
        sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
