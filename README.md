# Pitcrew

**The crew that handles your phone while you drive. Offline. Open source.**

Pitcrew is an Android app that reads your messages aloud, replies by voice, answers or declines calls and
controls your music, hands-free, using small models that run on the phone. Pitcrew has no server: the only thing
it downloads is the models you choose. See [Privacy](#privacy) for what is kept on the phone, which differs
between release and debug builds.

Pitcrew is beta software. Read [Status](#status) before relying on it in a car.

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
| Thinker | Open questions and message summaries (commands never need it) | llama.cpp | Gemma 3 1B (806 MB, optional) |
| Voice | Text to speech | sherpa-onnx with Piper | Piper Amy and Piper Lessac (US English, 67 MB each; see the licence note below). Falls back to the phone's own voice |
| Voice detector | Finds where you stop speaking | sherpa-onnx | Silero VAD (0.6 MB) |
| Wake phrase | Hears the phrase you chose | sherpa-onnx | Moonshine base again (no extra download) |

The recommended crew (Parakeet, Moonshine base, Piper Amy, Silero) is 662 MB. Onboarding downloads it
with one button, and "Customize" opens the Crew screen.

**Model licences.** Models are not shipped with Pitcrew. The app downloads them from the sherpa-onnx project's releases and, for
Gemma, from a third-party copy on Hugging Face. Each has its own licence: Parakeet CC-BY-4.0, Moonshine base and Silero VAD MIT, Gemma 3 1B the
[Gemma Terms of Use](https://ai.google.dev/gemma/terms). The Piper voices are the exception to watch: Lessac was
trained on data licensed for research use only, and Amy was fine-tuned from it. Details and sources are in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Common commands (read messages, reply, answer, decline, play, pause, next, time, stop) are matched by rules in
microseconds, with no model. What the rules do not know is not guessed at: see [eval/README.md](eval/README.md)
for the measurements behind that.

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
| Gemma 3 1B | 13 to 20 tok/s | about 40 tok/s | about 1.5 GB |

The Benchmark screen runs the same tests on your phone, only when you tap, and refuses to start when the
battery is warm.

## Status

All the pieces are built and covered by unit tests. On a phone, the current state is:

| Checked | State |
|---|---|
| Waking by voice | Confirmed in one short session on a Pixel 9a |
| Controlling music | Confirmed in the same session |
| Real phone calls | Not confirmed on this build |
| Use in a car (road noise, the car's Bluetooth) | Not confirmed on this build |

Wake-phrase accuracy over real voices has not been measured; see "Not measured yet" in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Expect rough edges.

## Install

Pitcrew needs Android 10 or later on an arm64 phone. There is no Play Store build.

1. If the repository's **Releases** page has 0.1.0-beta.3 or later, take its APK, a release build signed with the
   project's key. If not, [build it from source](#build-from-source). The APKs released as 0.1.0-beta.1 and
   0.1.0-beta.2 were debug builds, which keep recordings (see [Privacy](#privacy)).
2. Copy the APK to the phone and open it. Android asks to allow installs from your file manager or browser; allow
   it for this install. A release build does not install over a debug build or your own build, because the
   signatures differ: uninstall the old one first, which also deletes its models and recordings.
3. Open Pitcrew. Setup asks for the microphone, notifications, notification access, calls and car
   Bluetooth, one at a time, and explains each. All of them can be skipped; the matching feature is then off.
4. Download a crew on the Crew screen (setup offers a starter crew of about 662 MB, best on Wi-Fi).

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

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. It is a debug build.

`./gradlew assembleRelease` builds the release APK. It is signed if a properties file with `storeFile`,
`storePassword`, `keyAlias` and `keyPassword` exists; `storeFile` may be relative to that file. The file is looked
for at the Gradle property `pitcrew.signingProperties`, then the environment variable
`PITCREW_SIGNING_PROPERTIES`, then `~/.config/pitcrew/signing.properties`. Keep it and the keystore outside the
repository. Without it the build still succeeds and writes an unsigned APK. Code shrinking is off.

`./gradlew test` runs the unit tests of every
module. The app targets arm64-v8a only, so use an arm64 device. [CONTRIBUTING.md](CONTRIBUTING.md) covers code
style, the module layout, and how to add a model.

## Privacy

Speech recognition, the language model and Pitcrew's own voices run on the phone. Pitcrew has no account, no
analytics and no server, and the only network requests it makes itself are the downloads of the models you ask
for, from the addresses in the model manifest; the app lists the servers on its Privacy screen. Two things are
outside Pitcrew: a reply you confirm is sent by your messaging app as usual, and if no Piper voice is installed,
text to be spoken (messages included) goes to the phone's own text-to-speech engine, which follows its own
privacy rules.

**Release builds** write no transcripts, no utterance audio and no log file. Message text, what you say and
Pitcrew's replies are not written to Android's log either; warnings and errors are. The conversation is kept in
memory only. What is stored: your settings, the downloaded models and benchmark timings.

**Debug builds** (anything from `assembleDebug`, including the APKs released as 0.1.0-beta.1 and 0.1.0-beta.2) **save your
transcripts and utterance audio on the phone**: the last 60 things you said, as WAV and text files, and a log that
includes what you said, under `Android/data/dev.pitcrew.app/files/`. A recording session started over adb also
keeps every burst of speech the wake listener heard, which can include other people and the radio. Nothing is
uploaded. Uninstalling the app deletes these files.

Debug builds also accept commands from adb, including one that starts listening. From 0.1.0-beta.3 the source
limits these to adb, so other apps cannot send them. The debug APKs released as 0.1.0-beta.1 and 0.1.0-beta.2 do
not have that limit: any app on the phone can send them those commands. Uninstall those builds.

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
carry their own licences, described under [The crew](#the-crew) and in that file.
