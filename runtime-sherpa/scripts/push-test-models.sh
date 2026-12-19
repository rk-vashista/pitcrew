#!/usr/bin/env bash
# Pushes the cached test models to the instrumented-test app's external files directory, where the
# tests read them without needing any permission. Install the test APK first so the directory exists.
#
# Usage: push-test-models.sh <cache-dir>
set -euo pipefail
cache="${1:?usage: push-test-models.sh <cache-dir>}"
dest=/sdcard/Android/data/dev.pitcrew.runtime.sherpa.test/files/models

adb shell mkdir -p "$dest"
for dir in whisper-tiny-en moonshine-tiny-en piper-en-us-amy-medium silero-vad kws-zipformer-gigaspeech-3.3m-int8 test_wavs; do
    [ -d "$cache/$dir" ] && adb push "$cache/$dir" "$dest/"
done
# Files pushed by the shell are owned by it; make them readable by the test app.
adb shell chmod -R a+rwX "$dest"
adb shell "find $dest -name '.done-*' -exec rm {} +"
