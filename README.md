# Pitcrew

The crew that handles your phone while you drive. Offline. Open source.

Pitcrew is an Android app that reads your messages aloud, replies by voice, answers or rejects calls, and controls your media, using small models that run entirely on the phone. Nothing you say or receive leaves the device.

## The crew

Each job belongs to a crew member, and every crew member can be swapped for another model.

| Crew member | Slot | Job |
|---|---|---|
| The listener | Speech to text | Turns what you say into text |
| The thinker | Small language model | Handles fuzzy requests such as summaries and replies |
| The voice | Text to speech | Speaks the answer back |

## Status

Early development, milestone M0: model manager and the push-to-talk voice loop.

## Build

Requires JDK 21, the Android SDK (platform 37.1), and for the llama.cpp native build the NDK 28.2.13676358 and
CMake 3.31.6 (install them with `sdkmanager`). llama.cpp is a Git submodule:

```sh
git submodule update --init --depth 1
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Run `./gradlew test` for the unit tests.
The app targets arm64-v8a only, so use an arm64 device.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md), including how to add a model.

## License

GNU General Public License v3.0 or later (GPL-3.0-or-later). See [LICENSE](LICENSE).

The Piper voices Pitcrew speaks with need piper-phonemize and espeak-ng, which are GPL-3.0, so the app as a whole is distributed under the GPL. Bundled components and their licences are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Models you download carry their own licences.
