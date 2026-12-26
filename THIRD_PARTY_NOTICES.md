# Third-party notices

Pitcrew is licensed under the GNU General Public License v3.0 or later (see [LICENSE](LICENSE)).
This file lists the components that are compiled into or packaged with the app and the licence each
one is distributed under. Each licence was checked by reading the upstream licence file at the
version Pitcrew pins, not from memory. All of them permit redistribution as part of a GPL-3.0-or-later
work.

## Native code in the APK

| Component | Version | Licence | Upstream | What it is used for |
|---|---|---|---|---|
| llama.cpp and ggml | submodule commit `7b923e60af99239b876f33c192b736623ab573cf` | MIT | https://github.com/ggml-org/llama.cpp (`LICENSE`) | Runs the thinker (language model) on the CPU. Only the library is built; the vendored third-party code under `vendor/` is not compiled in. |
| KleidiAI | v1.32.0, fetched by ggml's CMake build | Apache-2.0 | https://github.com/ARM-software/kleidiai (`LICENSES/Apache-2.0.txt`; every file under `kai/` carries `SPDX-License-Identifier: Apache-2.0`) | Optimised Arm matrix kernels used by ggml. The repository also ships `LICENSES/BSD-3-Clause.txt`, which covers the googletest archive under `third_party/` that only its tests use. It is not built into the app. |
| LLVM OpenMP runtime (`libomp.so`) | from Android NDK 28.2.13676358 | Apache-2.0 with LLVM exceptions. Older parts of the OpenMP runtime are under the legacy LLVM licence, which is dual-licensed University of Illinois/NCSA and MIT, as reproduced in the NDK's `NOTICE.toolchain`. | https://openmp.llvm.org/ | Threading in ggml. |
| sherpa-onnx | v2.0.4 | Apache-2.0 | https://github.com/k2-fsa/sherpa-onnx (`LICENSE`) | Speech to text, voice activity detection and text to speech runtime. |
| ONNX Runtime | 1.28.2 (the build sherpa-onnx v2.0.4 downloads for Android arm64) | MIT | https://github.com/microsoft/onnxruntime (`LICENSE`) | Runs the speech models inside sherpa-onnx. |
| piper-phonemize | v1.6.1 (csukuangfj fork) | GPL-3.0-or-later | https://github.com/csukuangfj/piper-phonemize (`LICENSE.md` is the GPL-3.0 text; the README states "GPL-3.0-or-later (due to espeak-ng dependency)") | Turns text into phonemes for Piper voices. This is the component that makes Pitcrew a GPL work. |
| espeak-ng | csukuangfj fork, commit `ed530aa113046142eb5115cf2fc9157854d0ffe1`, statically linked into piper-phonemize | GPL-3.0-or-later (`COPYING` is the GPL-3.0 text; source headers say "version 3 of the License, or (at your option) any later version"). Parts taken from NetBSD `getopt_long` are 2-clause BSD. | https://github.com/csukuangfj/espeak-ng at the pinned commit (fork of https://github.com/espeak-ng/espeak-ng) | Phonemisation. |

The sherpa-onnx and piper-phonemize AARs are fetched from JitPack. Their SHA-256 digests are pinned in
`gradle/verification-metadata.xml`.

## Libraries in the app (Maven)

| Component | Version | Licence | Upstream |
|---|---|---|---|
| OkHttp | 5.5.1 | Apache-2.0 | https://github.com/square/okhttp |
| Apache Commons Compress | 1.28.0 | Apache-2.0 | https://github.com/apache/commons-compress |
| AndroidX (core, activity, lifecycle, navigation, work, Compose, Material 3) | see `gradle/libs.versions.toml` | Apache-2.0 | https://github.com/androidx/androidx |
| Kotlin and the Kotlin standard library | 2.5.0 | Apache-2.0 | https://github.com/JetBrains/kotlin |
| kotlinx.coroutines | 1.11.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.coroutines |
| kotlinx.serialization | 1.13.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.serialization |

Test-only dependencies (JUnit, MockWebServer, AndroidX Test) are not shipped in the APK.

## Bundled media

| Component | Licence | Origin | What it is used for |
|---|---|---|---|
| Benchmark clip (`app/src/main/assets/benchmark/sample.wav`) | No third-party recording. Synthetic speech, distributed with Pitcrew under its licence | Generated for Pitcrew with the Kokoro v1.0 text-to-speech model (voice `af_heart`), then resampled to 16 kHz. Kokoro's weights are Apache-2.0 (https://huggingface.co/hexgrad/Kokoro-82M, checked 26 December 2026); that licence puts no condition on the audio the model produces, and no part of the model is in the app. Sentence: "The morning train leaves the station at eight o'clock, and the next one follows about twenty minutes later from the same platform." | Timing the listener on the Benchmark screen. |
| Icons (`ic_*.xml` drawables, except the app's own launcher mark) | Apache-2.0 | Material icons by Google (https://github.com/google/material-design-icons). Some were compared with upstream and match exactly; the others were not matched path for path. | Interface and notification icons. |

## Models

Pitcrew does not bundle any model. Models are downloaded by the user from the Crew screen, and each
carries its own licence, which the app shows next to the model:

| Model | Licence shown in the app |
|---|---|
| Parakeet TDT 0.6B v2 (int8) | CC-BY-4.0 (https://creativecommons.org/licenses/by/4.0/). Attribution: "Parakeet TDT 0.6B v2" by NVIDIA (https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2), licensed under CC BY 4.0, converted to int8 ONNX by the sherpa-onnx project (https://github.com/k2-fsa/sherpa-onnx). The model is not modified by Pitcrew. |
| Moonshine base (English, v2) | MIT |
| Silero VAD | MIT |
| Gemma 3 1B | Gemma Terms of Use (https://ai.google.dev/gemma/terms) |
| Piper voices (Amy, Lessac) | Unverified. The app marks them "review before release". The voice licences are not confirmed yet. |

The GPL on Pitcrew's own code does not apply to downloaded models. Read a model's licence before
redistributing it.
