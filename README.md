# Boss Voice — a voice-locked assistant for Android

An always-listening Android assistant. You say **"Hey Siri"**, it checks that the
voice is *yours* (the enrolled owner), understands an English or Hinglish
command, runs it on the phone, and answers out loud.

Only the enrolled voice gets through. A different speaker — even one saying the
exact same words — is refused.

```
"Hey Siri, torch on"
   wake word  ->  voice gate (score 0.92 >= 0.72) -> TORCH_ON -> torch on, spoken reply
```

---

## What is in this package

| Folder | What it is |
|---|---|
| `BossVoice/` | The Android Studio project (Kotlin, framework APIs only, no libraries). Build it into an APK on your PC. |
| `demo/` | The same pipeline in Python, runnable on a laptop. Proves the voice gate, the wake word and the English/Hinglish parser before you touch Android. |
| `README.md` | This file. |

---

## 1. Run the demo first (2 minutes, no Android needed)

```bash
cd demo
python3 voice_gate.py selftest          # synthetic boss vs intruder check
python3 test_parser.py                  # 53 command phrases, English + Hinglish
```

`selftest` prints:

```
  speaker                 score  gate    expected result
  boss, new take          0.829  BOSS    accept   PASS
  boss, new take 2        0.789  BOSS    accept   PASS
  another male (133Hz)    0.527  REJECT  reject   PASS
  another male (120Hz)    0.573  REJECT  reject   PASS
  another female (214)    0.502  REJECT  reject   PASS
  silence                 0.000  REJECT  reject   PASS
```

Those "voices" are generated signals, not recordings of people — the self-test
checks the maths and the logic, not real-world accuracy.

To try it on a real voice, record three 3-second WAV files (16 kHz mono, or any
rate — the script resamples) of yourself, then:

```bash
python3 voice_gate.py enroll --wav me1.wav me2.wav me3.wav
python3 voice_gate.py listen --wav test.wav --text "hey siri torch on"
```

`listen` prints each stage: wake word, gate score, parsed command, and the
Android call the app would make. Use a *different* person's clip to watch the
gate refuse it.

---

## 2. Build the Android app

1. Install **Android Studio** (Hedgehog or newer) with a JDK 17.
2. **File → Open** → select the `BossVoice` folder. Let Gradle sync (it downloads
   Gradle 8.2 and AGP 8.2.2 the first time — needs internet).
3. Connect your phone with USB debugging on, then **Run**.

`minSdk 26` (Android 8.0) · `targetSdk 34` · no third-party libraries.

### On the phone, in this order

1. **Grant permissions** — microphone, phone, contacts, SMS, camera,
   notifications. Microphone is the one that matters; the rest enable individual
   commands.
2. **Register my voice** — three 3-second samples. Speak normally, in a quiet
   room, same distance from the phone you will use later.
3. *(optional)* **Allow screen lock** — device admin, for "lock the phone".
4. **Start listening** — a notification appears: *Boss Voice is listening*.
5. Say **"Hey Siri"** … then your command. Or in one breath:
   **"Hey Siri, torch on"**.

The app starts again after a reboot once you have unlocked the phone.

### Strictness slider

Lower = easier to pass (more false accepts). Higher = stricter (more refusals,
safer). Default **0.72**. Enrol, then test: say a command, then have someone else
say the same one. If your own voice is refused, lower it by 0.03; if another
voice gets in, raise it.

---

## 3. Commands

English and Hinglish both work. Wake word can be at the start or you can answer
the follow-up prompt after saying only "Hey Siri".

| You say | It does |
|---|---|
| torch on / torch chalu karo / turn off the flashlight | Flashlight |
| wifi on / switch off my wifi / bluetooth chalu karo | Opens the system panel (Android 10+ blocks silent toggles) |
| volume up / awaz badhao / volume 6 / mute | Media volume |
| brightness up / down | Screen brightness (needs "modify system settings") |
| call mom / mom ko call karo | Calls a contact |
| send message to Rahul saying I am late | SMS |
| whatsapp Priya message coming home | WhatsApp chat with prefilled text |
| play music / pause / next song / play lofi on youtube | Media keys, YouTube search |
| set alarm for 6 30 / alarm lagao 7 baje | Alarm |
| set a timer for 10 minutes | Timer |
| take a photo / record video / open camera | Camera |
| lock the phone | Screen lock (device admin) |
| battery kitna hai / what time is it / aaj ki date batao | Spoken answer |
| read my notifications | Last few notification titles (needs notification access) |
| open whatsapp / instagram kholo | Launches an installed app by name |
| navigate to India Gate | Maps |
| search best phone under 20000 | Web search |
| weather / mausam | Weather search |
| help / what can you do | Lists commands |
| stop / so jao | Stops listening |

### Adding a command

`CommandParser.kt` is an ordered list of `Rule(Regex, "NAME") { args }` — add a
line, add a `when` branch in `DeviceController.kt`, done. Add the same line to
`demo/command_parser.py` if you want it covered by the parser tests.

---

## 4. How the voice lock works

`Voiceprint.kt` (and `demo/mfcc.py`) do the same thing:

1. 16 kHz mono audio, 25 ms frames every 10 ms, pre-emphasis, Hamming window.
2. 512-point FFT → power spectrum → 26 mel filters (20 Hz–7.6 kHz) → log → DCT
   → 19 cepstral coefficients per frame (c0 dropped: it is loudness).
3. Per-frame mean removal (CMN) and per-coefficient normalisation, then each
   frame is scaled to unit length.
4. **Enrolment** keeps up to 400 of those frames as your voiceprint.
5. **Verification** scores the loudest 3.5 s of what it just heard: for every
   test frame, take the best 3 matches among your enrolled frames, average, then
   average over frames. Above the threshold → it is you.

What this is: a fast, offline, dependency-free gate that works well on clean
speech. What this is **not**: bank-grade biometrics. Expect it to be fooled by a
very good impression or a recording of you, and to be less reliable in a noisy
room or when you have a cold. Two honest upgrades:

- **Better accuracy:** swap step 2–5 for an ECAPA-TDNN speaker-embedding ONNX
  model (≈20 MB) run with `onnxruntime-android`; keep the same `enrolled` /
  `score` interface.
- **Anti-spoofing:** add a replay check (the phone's own speaker audio is
  mono and band-limited) and a PIN fallback for when your voice is refused.

Android's own **Voice Unlock / Voice Match** is not exposed to third-party apps,
so no app can use the phone's built-in voiceprint — this is why the app computes
its own.

---

## 5. Known limits (read before you rely on it)

- **Speech recognition needs the internet** — this build uses Android's
  `SpeechRecognizer`, which goes through Google's service and needs the Google
  app installed. For fully offline, replace the recognizer with Vosk
  (`vosk-android`, small English model ≈ 40 MB); the rest of the pipeline stays.
- **The recognizer and the audio tap share the microphone.** On most phones both
  work at once; a few devices refuse the second client. If the gate score is
  always 0, that is the cause — the log line will say `too quiet`.
- **"Hey Siri" is Apple's trademark.** Fine as a private wake word on your own
  phone. Do not publish it on the Play Store with that phrase or with Siri-like
  branding — pick your own wake word before shipping it to anyone else. Changing
  it is one regex in `CommandParser.kt` (`WAKE`) plus the phrase in the
  notification.
- **Always-on listening costs battery.** The foreground service keeps the mic
  open; expect a few percent per hour. Android 14 shows a green mic dot — that is
  this app.
- **Screenshot** needs an AccessibilityService, which this project does not
  include; the app says so instead of pretending.
- **Wi-Fi / Bluetooth / airplane mode** cannot be switched silently by any
  third-party app since Android 10; the app opens the right panel.
- Commands that spend money, message people or lock the phone run immediately on
  your voice. If that feels risky, gate those names behind a spoken PIN.

---

## 6. Files

```
BossVoice/app/src/main/java/com/bossvoice/assistant/
  AssistantService.kt   foreground service, recognizer loop, gate, dispatch
  Voiceprint.kt         MFCC frames, enrolment, scoring, storage
  AudioTap.kt           parallel 16 kHz ring buffer (recognizer gives no audio)
  CommandParser.kt      English + Hinglish grammar
  DeviceController.kt   what each command actually does
  Speaker.kt            spoken replies (hi-IN / en-IN)
  MainActivity.kt       permissions, enrolment, strictness, start/stop
  Prefs.kt  VoiceCommand.kt  BootReceiver.kt  AdminReceiver.kt  NotifListener.kt

demo/
  mfcc.py               same voiceprint maths in Python
  command_parser.py     same grammar in Python
  voice_gate.py         enroll / listen / selftest
  test_parser.py        53-case parser regression
  audio/                one sample clip (TTS credits ran out mid-run; record
                        your own for real enrolment)
```

---

## 7. Put this on GitHub and build the APK there

The layout in this folder is already what CI needs: the Gradle project sits at
the repo root and the workflow is in `.github/workflows/android.yml`.

With git:

```bash
git init -b main
git add -A
git commit -m "Boss Voice: voice-locked Android assistant"
git remote add origin https://github.com/<your-user>/<your-repo>.git
git push -u origin main
```

Without git: on the repository page use **Add file → Upload files** and drag the
unzipped folder in (drop the `app`, `demo`, `gradle`, `.github` folders plus the
root files together).

Then open the **Actions** tab:

- the `Build APK` workflow runs on every push to `main`, or press **Run workflow**
  to start it by hand;
- it installs JDK 17, the Android SDK and Gradle 8.2, runs
  `gradle assembleDebug`, and uploads the APK;
- open the finished run and download the **boss-voice-debug-apk** artifact, unzip
  it, and copy `app-debug.apk` to the phone (allow "install unknown apps" for your
  file manager).

That APK is debug-signed with a key the CI runner generates, which is fine for
your own phone. Publishing on the Play Store needs your own signing key and a
release build.
