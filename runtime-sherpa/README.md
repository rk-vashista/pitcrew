# runtime-sherpa

On-device speech for Pitcrew, built on [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 2.0.4.

| Class | Does |
|---|---|
| `SherpaTranscriber` | `Transcriber` for Whisper and Moonshine v1; the family is detected from the files in the model directory |
| `SherpaSpeaker` | `Speaker` for Piper voices, with ducking audio focus and streaming playback |
| `SystemSpeaker` | `Speaker` fallback that uses Android's `TextToSpeech` |
| `MicRecorder` | 16 kHz mono microphone frames as a `Flow<FloatArray>`, plus an RMS `level` |
| `UtteranceCapture` | Push-to-talk capture that ends on release or on silence (Silero VAD) and returns trimmed PCM |

## How the native libraries get in

The sherpa-onnx Android AAR (58 MB, four ABIs) is not committed. It comes from JitPack as
`com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v2.0.4`. Note the dotted group: the plain
`com.github.k2-fsa:sherpa-onnx` coordinate is the desktop JVM build with no Android code.
The repository in `settings.gradle.kts` is limited to the two JitPack groups we use.

JitPack builds on demand, so the bytes are pinned in `gradle/verification-metadata.xml`. That file
trusts every other artifact and checks only the two JitPack AARs. A wrong hash fails the build. The
sherpa-onnx hash is the digest GitHub shows for the upstream `sherpa-onnx-2.0.4.aar` release asset;
the JitPack file is byte-identical.

The library keeps only `libsherpa-onnx-jni.so` and `libonnxruntime.so` for arm64-v8a. The app must
also set `ndk { abiFilters += "arm64-v8a" }` (it does).

Because the AAR bundles no model data, the only extra weight is the two native libraries (about 29 MB
uncompressed).

## Piper needs an external phonemizer

sherpa-onnx 2.x ignores the `espeak-ng-data` folder in a voice archive. With no frontend, Piper
returns zero samples. Two ways to give it phonemes were measured on a Pixel 9a:

- A lexicon (`lexicon-en-us.txt`, 6 MB): works, but unknown words are skipped silently, so "Pitcrew"
  and most names vanish from the speech.
- `piper-phonemize` (espeak-ng, JitPack, 12 MB AAR): speaks every word.

`SherpaSpeaker` uses piper-phonemize and points it at the voice's own `espeak-ng-data`, so the manifest
needs no extra file. A voice with a `lexicon*.txt` and no `espeak-ng-data` still works.

The piper-phonemize AAR also carries its own copy of `espeak-ng-data` as assets (about 12 MB).
Those are never read, so the app should drop them:

```kotlin
// app/build.gradle.kts, inside android { }
androidResources {
    ignoreAssetsPattern = "!espeak-ng-data:!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~"
}
```

## Instrumented tests

The tests run on a device and read models from the test app's external files directory.

```sh
runtime-sherpa/scripts/fetch-test-models.py ~/pitcrew-test-models      # download, verify, extract
./gradlew :runtime-sherpa:assembleDebugAndroidTest
adb install -r -t runtime-sherpa/build/outputs/apk/androidTest/debug/runtime-sherpa-debug-androidTest.apk
runtime-sherpa/scripts/push-test-models.sh ~/pitcrew-test-models
adb shell am instrument -w dev.pitcrew.runtime.sherpa.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s PitcrewBench:I      # load times and real-time factors
```

Run it through `am instrument` rather than `connectedAndroidTest`: Gradle uninstalls the test APK
afterwards, which deletes the pushed models. Nothing in the tests is audible.
