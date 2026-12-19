# runtime-sherpa

On-device speech for Pitcrew, built on [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 2.0.4.

| Class | Does |
|---|---|
| `SherpaTranscriber` | `Transcriber` for NeMo transducers (Parakeet, `modelType = "nemo_transducer"`), Moonshine v2 (`encoder_model.ort` and `decoder_model_merged.ort`), Whisper and Moonshine v1; the family is detected from the files in the model directory. Two threads, which measured fastest on the Pixel 9a |
| `SherpaSpeaker` | `Speaker` for Piper voices, with ducking audio focus and streaming playback |
| `SystemSpeaker` | `Speaker` fallback that uses Android's `TextToSpeech` |
| `MicRecorder` | 16 kHz mono microphone frames as a `Flow<FloatArray>`, plus an RMS `level` |
| `UtteranceCapture` | Push-to-talk capture that ends on release or on silence (Silero VAD) and returns trimmed PCM. `startFrom` reads a `SharedMic` instead of opening the microphone |
| `SharedMic` | One `AudioRecord` published as a hot flow of frames, so the wake listener and the capture share it |
| `WakeListener` | Wake phrase detection without a keyword model: Silero VAD finds short bursts of speech on the `SharedMic` frames, a transcriber (Moonshine base) transcribes each, and `WakeMatcher` from `core` compares the text with the user's phrase. Handles a command in the same breath, echo, debounce and long bursts; `WakeStats` counts bursts, decodes and decode time |

## How the native libraries get in

The sherpa-onnx Android AAR (58 MB, four ABIs) is not committed. It comes from JitPack as
`com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v2.0.4`. Note the dotted group: the plain
`com.github.k2-fsa:sherpa-onnx` coordinate is the desktop JVM build with no Android code.
The repository in `settings.gradle.kts` is limited to the two JitPack groups we use.

JitPack builds on demand, so the bytes are pinned in `gradle/verification-metadata.xml`. That file
trusts every other artifact and checks only the two JitPack AARs. A wrong hash fails the build. The
sherpa-onnx hash is the digest GitHub shows for the upstream `sherpa-onnx-2.0.4.aar` release asset;
the JitPack file is byte-identical.

The AAR also carries `libsherpa-onnx-c-api.so` and `libsherpa-onnx-cxx-api.so` (8 MB), which the Kotlin
API never loads. Packaging options set in a library do not reach the app, so the app must drop them
and set the ABI filter (see "What the app must configure").

## Piper needs an external phonemizer

sherpa-onnx 2.x ignores the `espeak-ng-data` folder in a voice archive. With no frontend, Piper
returns zero samples. Two ways to give it phonemes were measured on a Pixel 9a:

- A lexicon (`lexicon-en-us.txt`, 6 MB): works, but unknown words are skipped silently, so "Pitcrew"
  and most names vanish from the speech.
- `piper-phonemize` (espeak-ng, JitPack, 12 MB AAR): speaks every word.

`SherpaSpeaker` uses piper-phonemize and points it at the voice's own `espeak-ng-data`, so the manifest
needs no extra file. A voice with a `lexicon*.txt` and no `espeak-ng-data` still works.

**Licence: piper-phonemize is GPL-3.0-or-later** (it embeds espeak-ng, also GPL-3.0-or-later). Pitcrew is
GPL-3.0-or-later for this reason. To drop the GPL dependency, delete `PiperPhonemizer.kt`, the
`piper.phonemize` dependency and the JitPack group, and install `lexicon-en-us.txt` (6 MB, from the
sherpa-onnx `tts-models` release) in each Piper voice; `SherpaSpeaker` already uses a lexicon when a
voice has no `espeak-ng-data`. The cost is that words missing from the lexicon, such as names, are skipped.

## What the app must configure

```kotlin
// app/build.gradle.kts, inside android { }
defaultConfig { ndk { abiFilters += "arm64-v8a" } }

// piper-phonemize bundles espeak-ng-data as assets that are never read: the voice's own copy is used.
androidResources {
    ignoreAssetsPattern = "!espeak-ng-data:!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~"
}

// Unused wrappers inside the sherpa-onnx AAR.
packaging {
    jniLibs {
        excludes += setOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
    }
}
```

Measured on release builds: the module adds 47.2 MB without these settings and 30.1 MB with them
(`libonnxruntime.so` 22.2 MB, `libsherpa-onnx-jni.so` 7.0 MB, `libpiper-phonemize-jni.so` 0.5 MB, stored
uncompressed so they can be mapped directly).

## Instrumented tests

The tests run on a device and read models from the test app's external files directory.

```sh
runtime-sherpa/scripts/fetch-test-models.py ~/pitcrew-test-models      # download, verify, extract
./gradlew :runtime-sherpa:assembleDebugAndroidTest
adb install -r -t runtime-sherpa/build/outputs/apk/androidTest/debug/runtime-sherpa-debug-androidTest.apk
runtime-sherpa/scripts/push-test-models.sh ~/pitcrew-test-models
adb shell am instrument -w dev.pitcrew.runtime.sherpa.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s PitcrewBench:I      # load times and real-time factors (ASRBENCH, WAKEBENCH)
```

`AsrBenchTest` times a listener on the phone (`-e models parakeet-tdt-0.6b-v2-int8,moonshine-base-en -e threads 2,3,4`;
it needs `test_wavs/bench.wav`, any read speech of 7 s or more) and logs load time, resident memory and the median
decode time of 2 s, 4 s and full clips (`ASRBENCH` lines).

`WakeListenerBenchTest` runs the wake listener with the real Silero and Moonshine base in real time. Its positive samples
are the Piper voice saying the phrase, because there is no recording of a person: it measures the time from the end of the
phrase to the wake, the CPU on silence and on 27 s of continuous read speech, and the false wakes on twelve sentences that
are not the phrase. It checks the plumbing and the false-trigger rate, not recall on an accent. Lines start `WAKEBENCH`.

`SherpaSpeaker.synthesize`, `SherpaSpeaker.Pcm` (with `at16k()`) and `playbackVolume` are public so other
modules' device tests can make test audio and play silently.

Run it through `am instrument` rather than `connectedAndroidTest`: Gradle uninstalls the test APK
afterwards, which should delete the pushed models (not tested). Nothing in the tests is audible.
