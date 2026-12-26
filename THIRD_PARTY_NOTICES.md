# Third-party notices

Pitcrew is licensed under the GNU General Public License v3.0 or later (see [LICENSE](LICENSE)).
This file lists the components that are compiled into or packaged with the app and the licence each
one is distributed under, and the licences of the models the app can download.

What was checked, on 26 December 2026: for the components in the two tables below, the upstream licence
file at the pinned version, with two exceptions. AndroidX was read from its main branch, and for the libraries
in the "those pull in" row only the licence GitHub reports for each repository was looked at. All of these
licences permit redistribution as part of a GPL-3.0-or-later work. What was not checked: the third-party code that the
prebuilt sherpa-onnx and ONNX Runtime libraries link into themselves is not listed or reviewed here, and
remarks about individual files inside a component (for example the BSD parts of espeak-ng) were carried over
from an earlier review. For the models, see the Models section, which says what is confirmed and what is not.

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
| Libraries those pull in: Okio, Guava ListenableFuture, Commons IO, Commons Codec, JSpecify, JetBrains annotations | as resolved by Gradle | Apache-2.0 | https://github.com/square/okio, https://github.com/google/guava, https://github.com/apache/commons-io, https://github.com/apache/commons-codec, https://github.com/jspecify/jspecify, https://github.com/JetBrains/java-annotations |

Test-only dependencies (JUnit, MockWebServer, AndroidX Test) are not shipped in the APK.

## Bundled media

| Component | Licence | Origin | What it is used for |
|---|---|---|---|
| Benchmark clip (`app/src/main/assets/benchmark/sample.wav`) | No third-party recording. Synthetic speech, distributed with Pitcrew under its licence | Generated for Pitcrew with the Kokoro v1.0 text-to-speech model (voice `af_heart`), then resampled to 16 kHz. Kokoro's weights are Apache-2.0 (https://huggingface.co/hexgrad/Kokoro-82M, checked 26 December 2026); that licence puts no condition on the audio the model produces, and no part of the model is in the app. Sentence: "The morning train leaves the station at eight o'clock, and the next one follows about twenty minutes later from the same platform." | Timing the listener on the Benchmark screen. |
| Icons (`ic_*.xml` drawables, except the app's own launcher mark) | Apache-2.0 | Material icons by Google (https://github.com/google/material-design-icons). Some were compared with upstream and match exactly; the others were not matched path for path. | Interface and notification icons. |

## Models

Pitcrew does not bundle any model. Models are downloaded by the user from the Crew screen, and each
carries its own licence, which the app shows next to the model. Checked on 26 December 2026:

| Model | Licence | What was found |
|---|---|---|
| Parakeet TDT 0.6B v2 (int8) | CC-BY-4.0 (https://creativecommons.org/licenses/by/4.0/) | Confirmed on the publisher's model card, https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2. Attribution: "Parakeet TDT 0.6B v2" by NVIDIA, licensed under CC BY 4.0, converted to int8 ONNX by the sherpa-onnx project (https://github.com/k2-fsa/sherpa-onnx). Pitcrew does not modify it. |
| Moonshine base (English) | MIT | Confirmed in the LICENSE file inside the downloaded archive and at https://github.com/moonshine-ai/moonshine/blob/main/LICENSE (English models are MIT). The publisher's card, https://huggingface.co/moonshine-ai/moonshine-base, also says MIT. |
| Silero VAD | MIT | Confirmed at https://github.com/snakers4/silero-vad/blob/master/LICENSE. |
| Gemma 3 1B | Gemma Terms of Use (https://ai.google.dev/gemma/terms, dated 1 April 2026) | Confirmed as the licence of https://huggingface.co/google/gemma-3-1b-it. The terms include use restrictions and conditions on redistribution. Pitcrew does not redistribute the model: the app downloads it from a third-party copy, https://huggingface.co/unsloth/gemma-3-1b-it-GGUF, which does not ask the user to accept the terms first, while Google's own page does. By using Gemma you agree to those terms. |
| Piper Lessac (US English) | Research use only | The model card in the downloaded archive says the voice was trained on the Blizzard 2013 Lessac data. That data's licence, https://www.cstr.ed.ac.uk/projects/blizzard/2013/lessac_blizzard2013/license.html, allows use "exclusively for Research Purposes" and excludes commercial use. Whether it binds a voice trained on the data has not been settled. |
| Piper Amy (US English) | Unverified | The model card in the downloaded archive says it was fine-tuned from the Lessac voice (see above) and points to https://github.com/MycroftAI/mimic3-voices for the dataset licence. That repository is CC-BY-SA-4.0 but lists no voice called Amy. The newer card at https://huggingface.co/rhasspy/piper-voices describes a different base model, so it does not describe the file Pitcrew downloads. |

The GPL on Pitcrew's own code does not apply to downloaded models. Read a model's licence before
using it beyond personal trial, and before redistributing it.
