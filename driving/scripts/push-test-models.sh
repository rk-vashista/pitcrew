#!/usr/bin/env bash
# Pushes the models and WAVs the driving device tests use to the test app's external files directory.
# Reuses the cache made by runtime-sherpa/scripts/fetch-test-models.py, and takes the FunctionGemma .gguf
# from <cache>/functiongemma-270m-it-q4km/. Install the test APK first so the directory exists:
#
#   ./gradlew :driving:assembleDebugAndroidTest
#   adb install -r -t driving/build/outputs/apk/androidTest/debug/driving-debug-androidTest.apk
#   driving/scripts/push-test-models.sh <cache-dir>
#   adb shell am instrument -w dev.pitcrew.driving.test/androidx.test.runner.AndroidJUnitRunner
#   adb logcat -d -s PitcrewVoiceLoop PitcrewRouter PitcrewService PitcrewBench
set -euo pipefail
cache="${1:?usage: push-test-models.sh <cache-dir>}"
dest=/sdcard/Android/data/dev.pitcrew.driving.test/files/models

adb shell mkdir -p "$dest"
for dir in whisper-tiny-en piper-en-us-amy-medium silero-vad kws-zipformer-gigaspeech-3.3m-int8 functiongemma-270m-it-q4km test_wavs; do
    [ -d "$cache/$dir" ] && adb push "$cache/$dir" "$dest/"
done
adb shell chmod -R a+rwX "$dest"
adb shell "find $dest -name '.done-*' -exec rm {} +"
