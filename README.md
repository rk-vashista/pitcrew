# Pitcrew

**The crew that handles your phone while you drive. Offline. Open source.**

Pitcrew is an Android app that reads your messages aloud, replies by voice, answers or declines calls and
controls your music, hands-free, using small models that run entirely on the phone. Nothing you say or receive
leaves the device. The only network use is downloading the models you choose.

<!-- TODO: add a demo GIF here (a message arrives, "reply, I'm ten minutes away", "yes", sent). -->
*Demo GIF: coming soon.*

## Features

- **Hands-free from the first tap.** Tap Start once, or use the Quick Settings tile or the "Start driving mode"
  notification that appears when your car's Bluetooth connects. After that you do not touch the screen.
- **Your own wake phrase.** "Hey Pitcrew" by default, or any two to five words you like ("OK Crew", "Hey Copilot").
  While a driving session runs, a voice detector and a small speech model listen on the phone for it; "Test it" in
  Settings shows what was heard. You can turn it off and use hold-to-talk instead.
- **Steering-wheel and headset button.** A media-key press starts a listen, so the button on the wheel or your
  headset works as push-to-talk.
- **Follow-ups without repeating the wake word.** After Pitcrew reads a message or asks a question, the
  microphone stays open for a few seconds (you choose how many), so "reply, I'm ten minutes away" just works.
- **Confirm before send.** A reply is read back and sent only after you say yes or tap the big Send button.
  Anything unclear, a long silence or a new command discards the draft. Pitcrew never sends on a guess.
- **Messages, calls and music.** Reads incoming messages from WhatsApp, Messages and other apps that post
  reply-able notifications, announces and answers or declines calls, and plays, pauses or skips music in whatever
  player you use.
- **On-device.** Speech recognition, the language model and the voice all run on the phone's CPU. No account,
  no analytics, no cloud.
- **Free software.** GPL-3.0-or-later. Read every line.

## The crew

Each job belongs to a crew member, and every crew member can be swapped for another model on the Crew screen.
Models are downloaded on demand, checked against a SHA-256, and stored in the app's private storage.

| Crew member | Job | Runtime | Models you can choose |
|---|---|---|---|
| Listener | Speech to text | sherpa-onnx | Parakeet TDT 0.6B (482 MB, most accurate, recommended), Moonshine base (111 MB, fast; also hears the wake phrase). Both English |
| Thinker | Fuzzy requests and chat; turns unclear commands into actions | llama.cpp | FunctionGemma 270M (253 MB, recommended), Gemma 3 1B (806 MB, optional, smarter) |
| Voice | Text to speech | sherpa-onnx with Piper | Piper Amy and Piper Lessac (US English, 67 MB each). Falls back to the phone's own voice |
| Voice detector | Finds where you stop speaking | sherpa-onnx | Silero VAD (0.6 MB) |
| Wake phrase | Hears the phrase you chose | sherpa-onnx | Moonshine base again (no extra download) |

The recommended crew (Parakeet, Moonshine base, FunctionGemma, Piper Amy, Silero) is 915 MB. Onboarding downloads it
with one button, and "Customize" opens the Crew screen.

Common commands (read messages, reply, answer, decline, play, pause, next, time, stop) are matched by rules in
microseconds, with no model. The thinker is only asked when the rules are unsure, so most requests answer fast.

### Measured on a Pixel 9a

Real-time factor (RTF) is processing time divided by audio length; lower is faster. Numbers are from
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), measured on a Pixel 9a (arm64).

| Stage | Model | RTF | Load |
|---|---|---|---|
| Listener | Parakeet TDT 0.6B (int8) | about 0.11 to 0.13 | 3.6 s |
| Listener | Moonshine base | about 0.12 | 2.2 s |
| Voice | Piper | about 0.11 to 0.16 | 1.3 s |

| Thinker | Decode | Prefill | Resident memory |
|---|---|---|---|
| FunctionGemma 270M | 40 to 61 tok/s | about 200 tok/s | about 730 MB |
| Gemma 3 1B | 13 to 20 tok/s | about 40 tok/s | about 1.5 GB |

The Benchmark screen runs the same tests on your phone, only when you tap, and refuses to start when the
battery is warm.

## Status

All the pieces are built and covered by unit tests, but the whole driving flow has not yet been checked end to
end on a phone: wake-phrase accuracy on real voices, calls, a real car's Bluetooth and a real music app are the open items. See
"Not measured yet" in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Expect rough edges.

## Install

Pitcrew needs Android 10 or later on an arm64 phone. There is no Play Store build.

1. Open the latest successful run under the repository's **Actions** tab and download the
   `pitcrew-debug-apk` artifact (a zip containing `app-debug.apk`). Signed builds will appear under
   **Releases** when there is one.
2. Copy `app-debug.apk` to the phone and open it. Android asks to allow installs from your file manager or
   browser; allow it for this install.
3. Open Pitcrew. Setup asks for the microphone, notifications, notification access, calls and car
   Bluetooth, one at a time, and explains each. All of them can be skipped; the matching feature is then off.
4. Download a crew on the Crew screen (setup offers a starter crew of about 460 MB, best on Wi-Fi).

### Notification access and "restricted settings"

Reading messages and controlling music need **notification access**, which Android treats as a special
permission rather than a normal one. On an app installed from a file, Android blocks it at first and the toggle
is greyed out. To unlock it:

1. Settings > Apps > Pitcrew.
2. Tap the three-dot menu at the top right, then **Allow restricted settings**.
3. Settings > Notifications > Device and app notifications (or "Notification access"), and turn on Pitcrew.

Pitcrew's setup screen walks through this too. The wording of the menus differs by manufacturer.

## Build from source

You need:

- JDK 21
- The Android SDK with platform `android-37.1`
- NDK `28.2.13676358` and CMake `3.31.6` for the llama.cpp native build (install both with `sdkmanager`)

llama.cpp is a Git submodule, so fetch it first (a shallow clone is enough):

```sh
git clone https://github.com/rk-vashista/pitcrew.git
cd pitcrew
git submodule update --init --depth 1
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. `./gradlew test` runs the unit tests of every
module. The app targets arm64-v8a only, so use an arm64 device. [CONTRIBUTING.md](CONTRIBUTING.md) covers code
style, the module layout, and how to add a model.

## Privacy

Everything runs on the phone. Pitcrew has no account, no analytics and no server. The only network request it
makes is downloading a model file you asked for, from the URL in the model manifest, and the app lists it on the
Privacy screen. Message text, transcripts and spoken replies are never written to logs in release builds, and
the transcript is kept in memory only. Your settings, the downloaded models and benchmark timings are the only
things stored.

## Documentation

- [docs/DESIGN.md](docs/DESIGN.md): the design brief, screens and tokens.
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): modules, the voice pipeline, threading and Android constraints.
- [docs/CONTRACTS.md](docs/CONTRACTS.md): how the session, router, tools and UI fit together.
- [CONTRIBUTING.md](CONTRIBUTING.md): building, code style and adding a model.

## Licence

GNU General Public License v3.0 or later (GPL-3.0-or-later). See [LICENSE](LICENSE).

The Piper voices Pitcrew speaks with need piper-phonemize and espeak-ng, which are GPL-3.0, so the app as a whole
is distributed under the GPL. Components and their licences are listed in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), which the app shows on its Licences page. Models you download
carry their own licences, and the Piper voice licences are still being confirmed.
