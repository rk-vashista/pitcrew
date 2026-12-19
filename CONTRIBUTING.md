# Contributing to Pitcrew

Thanks for helping. Small, focused pull requests are easiest to review.

## Building

You need:

- JDK 21
- The Android SDK with platform `android-37.1` (`compileSdk` 37.1) installed

llama.cpp is a Git submodule, so fetch it first (a shallow clone is enough):

```sh
git submodule update --init --depth 1
```

```sh
./gradlew assembleDebug        # build the app
./gradlew test                 # unit tests for every module
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Install it on a device
or emulator with `adb install -r`. The app targets arm64-v8a only, so use an arm64 device or image.

CI runs `./gradlew assembleDebug test` on every pull request; both must pass.

## Project layout

| Module | Purpose |
|---|---|
| `core/` | The `Transcriber`, `Reasoner` and `Speaker` interfaces and `ModelSlot`. No dependencies, so logic built on it can be tested with fakes. |
| `models/` | The model manifest, WorkManager downloader (resumable, SHA-256 verified) and repository. |
| `app/` | Compose UI and navigation. |

Planned modules, not created yet:

| Module | Purpose |
|---|---|
| `runtime-sherpa/` | Speech to text, voice activity detection and text to speech on sherpa-onnx. |
| `runtime-llama/` | The language model on llama.cpp (JNI). |
| `driving/` | Driving-mode service, triggers and confirmation flows. |
| `tools/` | Small adapters for media, notifications and calls. |
| `benchmark/` | Tokens per second, speech-to-text real-time factor, per-device results. |

## Licence of contributions

Pitcrew is licensed under the GNU General Public License v3.0 or later (see [LICENSE](LICENSE)).
By submitting a contribution you agree that it is licensed under GPL-3.0-or-later. Do not submit
code you do not have the right to license that way, and do not copy code from projects whose
licence is incompatible with the GPL. If you add a dependency or bundle a file, add it to
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) with its licence, checked against the upstream
LICENSE file at the version you pin.

## Code style

- Kotlin [official style](https://kotlinlang.org/docs/coding-conventions.html).
- Library modules (`core`, `models`, and future ones) use `explicitApi()`: public declarations
  need an explicit `public` and a return type. Prefer `internal` for anything that is not API.
- Document public API with KDoc.
- Keep commits small and focused. Write the subject in the imperative and keep it short, for
  example `Add Whisper small to the manifest`.
- Add or update unit tests with the change.

## Adding a model

Models are listed in a JSON manifest that ships inside the app:
`models/src/main/assets/manifest.json`. Adding a model is a pull request that adds one entry to
its `models` array. No code changes are needed.

### Entry fields

| Field | Meaning |
|---|---|
| `id` | Stable unique id, also the install directory name. Lowercase letters, digits, `.`, `_` and `-`, starting with a letter or digit, at most 64 characters. Never reuse or rename an id that has shipped. |
| `slot` | The crew member it can fill: `listener` (speech to text), `thinker` (language model), `voice` (text to speech) or `vad` (voice activity detection). |
| `name` | Display name, for example `Whisper base (English)`. Must not be blank. |
| `description` | One line shown in the list, for example `Best quality for its size`. Must not be blank. |
| `family` | Model family, for example `whisper`, `gemma` or `piper`. |
| `quantization` | Weight format as the publisher names it, for example `q4_k_m`, `int8` or `fp32`. |
| `languages` | BCP 47 tags the model supports, for example `["en"]` or `["en-US"]`. Use `[]` for a model that is language-independent, such as a voice activity detector. |
| `minRamMb` | Total device RAM, in MB, below which the app warns the user. Must be positive. See below. |
| `license` | SPDX identifier (`MIT`, `Apache-2.0`) or the license's short name (`Gemma Terms of Use`). |
| `licenseUrl` | Optional link to the full license text. Strongly recommended. |
| `files` | Everything to download for this model. At least one file. |

Each entry in `files` has:

| Field | Meaning |
|---|---|
| `path` | Where the file is stored, relative to the model's install directory. No leading `/`, no `..`, no segment starting with `.`, no `:` or `\`, and not ending in `.part`. Paths within a model must be unique. For an archive this is where the archive sits while downloading. |
| `url` | `https` download URL. It must work without logging in or accepting terms on a web page, and should not redirect to plain `http`. Prefer a URL pinned to a commit or release tag over `main`, so the checksum stays valid. |
| `sizeBytes` | Exact size in bytes of the downloaded file (the archive itself, if archived). |
| `sha256` | Lowercase hex SHA-256 of the downloaded file, 64 characters. |
| `archive` | Optional. `"none"` (the default) uses the file as downloaded. `"tar_bz2"` extracts it into the model directory after the checksum is verified. |

### Getting `sizeBytes` and `sha256`

For a file hosted on Hugging Face, ask the tree API. For model repositories:

```sh
curl -s "https://huggingface.co/api/models/<owner>/<repo>/tree/main?recursive=true" \
  | jq '.[] | select(.path == "<file>") | {size, sha256: .lfs.oid}'
```

For dataset repositories use `/api/datasets/...` instead of `/api/models/...`. The `lfs.oid`
field is the file's SHA-256. The top-level `oid` is a git object id, not a SHA-256, so do not use
it. Small files that are not stored in LFS have no `lfs` block; hash those yourself.

For any other host, or to double-check, download the file and measure it:

```sh
sha256sum <file>
stat -c %s <file>      # size in bytes
```

### Multi-file models and archives

List each file the runtime needs as its own entry in `files`. When a model is published as a
single `.tar.bz2` archive, as Piper voices are in the sherpa-onnx releases, set
`"archive": "tar_bz2"`. The `sizeBytes` and `sha256` are those of the archive, not of its
contents. If the archive wraps everything in one top-level directory, that directory is dropped,
so the files end up directly in the model directory. Only regular files and directories are
accepted; archives that contain links or paths escaping the directory are rejected.

### Choosing `minRamMb`

`minRamMb` is compared with the device's total RAM, and the app warns (it does not block) when
the device has less. Pick a value that leaves room for Android and the rest of the crew, not just
the model. The current entries are a guide:

| Kind | Download size | `minRamMb` |
|---|---|---|
| Speech-to-text | 100 to 160 MB | 400 to 600 |
| Language model, 270M parameters, 4-bit | 250 MB | 600 |
| Language model, 1B to 1.5B parameters, 4-bit | 0.8 to 1.1 GB | 1600 to 2200 |
| Piper voice | 67 MB | 500 |
| Voice activity detector | under 1 MB | 200 |

For something new, start from roughly twice the download size for a language model, test on a
real device, and round up.

### License requirements

- The license must allow users to download the model from the URL you give and to use it on their
  own device. If it requires accepting terms before download, the URL cannot be used here.
- State the license accurately in `license`, and link its text in `licenseUrl`. Check the
  model card and the repository you download from, not just the original model: quantised
  re-uploads sometimes carry a different license from the original.
- Do not guess. If you cannot confirm the license, do not add the model.
- Pitcrew does not host any model files; the manifest only points at them. Do not add files
  that you do not have the right to link to.

### Before you open the pull request

1. Download the files from the URLs in your entry and check them against `sizeBytes` and `sha256`.
2. Run the manifest tests:

   ```sh
   ./gradlew :models:testDebugUnitTest
   ```

   `ManifestParserTest` parses the bundled manifest through the same validation the app uses
   (unique ids, https URLs, well-formed checksums, safe paths). It must pass. It also asserts the
   number of models and archives in the manifest, so update those counts in
   `bundled manifest is valid and covers every slot` when you add an entry.
3. Install the debug APK and download your model from the Models tab if you can.

In the pull request, say where each model came from and which license applies.
