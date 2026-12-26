# Model evaluation on a laptop

Which models Pitcrew ships is decided here, by measurement. Everything scores the app's own Kotlin (`RulesIntentRouter`,
`CallReply`, `WakeMatcher`); the speech and language models run through sherpa-onnx 2.0.4 and llama.cpp at the commit the
app vendors.

**Read this first.** All audio is synthetic. No voice in it is an Indian speaker: the "Indian" voices are a VITS model's
speaker ids that should correspond to VCTK's Indian speakers (the mapping is not verified by ear) and Hindi-trained
Kokoro voices reading English. It is a proxy for comparing models with each other. It is not evidence of how well any of
this works on the owner's voice, in the owner's car. No phone was used: nothing here is phone speed, memory or battery.

## Run it

```sh
export PITCREW_EVAL_WORK=/some/scratch/dir          # downloads and audio go here, never into the repository
uv venv --python 3.12 $PITCREW_EVAL_WORK/venv && . $PITCREW_EVAL_WORK/venv/bin/activate
uv pip install sherpa-onnx==2.0.4 numpy scipy soundfile sentencepiece remotezip onnxruntime model2vec
python eval/audio/fetch_assets.py                   # also needs ffmpeg
python eval/audio/make_wake_set.py
python eval/audio/run_wake.py bursts
python eval/audio/run_wake.py kws 6.0 0.01          # keyword spotter settings: score, threshold
python eval/audio/make_command_audio.py
python eval/audio/run_asr.py greedy hot-1.0 moonshine
python eval/audio/asr_report.py greedy hot-1.0 moonshine

./gradlew :eval:installDist
E=eval/build/install/eval/bin/eval
$E commands --split heldout                                  # rules
$E commands --split heldout --texts $PITCREW_EVAL_WORK/results/asr-hot-1.0.tsv
$E callreplies --split heldout
$E wake --audio $PITCREW_EVAL_WORK/audio --split held --kws a=$PITCREW_EVAL_WORK/results/kws-6.0-0.01.tsv
```

The language-model comparisons need `llama-server` built from `runtime-llama/src/main/cpp/llama.cpp`, one per model:
`llama-server -m MODEL.gguf -c 4096 --port 8081 -np 1`, then `$E commands --gemma URL` (Gemma 3 1B). `--fg URL` runs
the retired FunctionGemma router, which the app no longer uses, to repeat the historical comparison below. The classifiers are `--bank eval/commands/bank.tsv --ngram 0.55/0.1` and, after
`eval dump` and `model2vec_answers.py`, `--clf m2v=FILE:0.8:0.05`.

## The sets

- `commands/commands.tsv`: 509 utterances (318 development, 191 held out) covering every intent, paraphrases,
  Indian-English phrasings, mishearings (including those logged on the phone), speech that is no command and command words
  inside other speech. Split by paraphrase family. `callreplies.tsv`: 104 replies to "Answer?" (62 and 42).
- One author wrote the utterances, the classifier bank and the rules, so held out is not independent in style. Rules,
  thresholds and matcher changes were chosen on development. Held-out tables were printed alongside; the number of correct
  answers and wrong actions on the command text is the only one guarded as a regression test (`HeldOutCommandsTest`).
- Wake: phrases "Hey Pitcrew", "Ok Buddy", "Hey Copilot", "Hey Rocket"; development and held out share no voice, noise
  segment, music track or LibriSpeech speaker. Positives are clean, in car, street and music noise (DEMAND, FMA) at 0 to
  10 dB SNR. Negatives, about 3.1 h per split: LibriSpeech (half in car noise), FMA music, noise alone, conversation.
  30 look-alike sentences ("Okay, but...") are counted separately.

## Understanding what was said

"Wrong" is any action that should not have happened, including a wrong name or text. Held out, on the written text, 191
utterances:

| rules, plus as second opinion | correct | wrong actions | non-commands acted on (of 40) | missed |
|---|---|---|---|---|
| old rules alone | 84.3% | 1 | 1 | 29 |
| before this work (old rules + FunctionGemma) | 71.7% | 47 | 29 | 7 |
| new rules + FunctionGemma | 73.3% | 44 | 29 | 7 |
| new rules + FunctionGemma, probability >= 0.95 | 84.3% | 16 | 8 | 14 |
| new rules + Gemma 3 1B, grammar with `unknown` | 83.8% | 19 | 10 | 12 |
| new rules + Gemma 3 1B, probability >= 0.99 | 85.9% | 1 | 1 | 26 |
| new rules + character n-gram nearest neighbour | 86.4% | 1 | 1 | 25 |
| new rules + Model2Vec potion-base-8M | 86.9% | 1 | 1 | 24 |
| **new rules alone (shipped)** | **85.9%** | **1** | **1** | 26 |

Nearly all of the gain over the app as it was comes from removing FunctionGemma; the new rules add three utterances
(Indian-English phrasings 7 to 8 of 12, mishearings 17 to 19 of 34). Because the rules were written against development,
the classifiers' thresholds were also chosen on development with the old rules in front (the loosest that added no
wrong call or message action and no action on a non-command). Held out, with the new rules, n-gram (0.55/0) and
Model2Vec (0.85) then each added one correct answer. No Gemma probability threshold met that bar.

Development: rules 94.7% with 4 wrong actions, so held out shows how much the rules do not yet know. No second stage
earned its place: at safe thresholds the best added two answers (and Model2Vec would add about 30 MB and a tokenizer).
The one held-out wrong action is "Reply all is a bad idea" read as a reply; a reply is read back before it is sent.
Call replies, held out: 40 of 42, no wrong answer or decline.

The same rules on what Parakeet heard (held out, 314 clips, two voices a row): 74.8% correct, 19 wrong actions. In a
development run (command words at 1.5) 23 of 33 wrong actions were a misheard name, song title or message text, and the
rest a different media or driving command. Messages are read back before they are sent. Call replies on held-out audio:
84.7% of 72, one wrong.

## Listener

Held-out voices, 386 clips. Time is laptop milliseconds with 2 threads, only for comparing rows.

| listener | word error rate | command words heard | clips with an invented command word | ms |
|---|---|---|---|---|
| Moonshine base | 16.6% | 81.7% | 4 | 62 |
| Parakeet v2, greedy | 12.6% | 86.6% | 2 | 269 |
| **Parakeet v2, beam search + command words at 1.0 (shipped)** | **12.1%** | **91.5%** | **3** | 320 |
| score 1.5 | 12.0% | 92.7% | 4 | 264 |
| score 2.0 | 14.0% | 92.7% | 5 | 317 |
| score 3.0 | 36.0% | 93.3% | 80 | 293 |

The `ms` column was timed under other load. Timed back to back on 200 clips, greedy took a median 166 ms and beam
search with the command words 190 ms (about 15% more).

What the words are worth to the whole command, held out (same clips):

| | commands correct (of 314) | wrong actions | wrong on call/message | call replies correct (of 72) |
|---|---|---|---|---|
| greedy | 73.2% | 18 | 9 | 83.3% |
| command words at 1.0 (shipped) | 74.8% | 19 | 10 | 84.7% |

That is within noise for commands. It is shipped for the words themselves (and call replies: 101 to 105 of 110 on
development, the one wrong reply gone), costs no download, and is one constant to turn off.

## Wake phrase

Held out, four phrases, 384 positive clips, sensitivity 0.5.

| policy | heard | false wakes/h | look-alikes woken | Hey Pitcrew | Ok Buddy | Hey Copilot | Hey Rocket |
|---|---|---|---|---|---|---|---|
| before this work (Moonshine, old matcher) | 70.3% | 0.16 | 7.1% | 54.2% | 88.5% | 51.0% | 87.5% |
| Moonshine, new matcher | 70.6% | 0 | 3.8% | 54.2% | 96.9% | 43.8% | 87.5% |
| Parakeet vetoes borderline matches | 65.6% | 0 | 3.3% | 47.9% | 96.9% | 32.3% | 85.4% |
| **Moonshine, Parakeet rescues near misses (shipped)** | **79.2%** | **0** | **4.2%** | **61.5%** | **99.0%** | **64.6%** | **91.7%** |
| either model on every burst | 79.7% | 0 | 4.2% | 62.5% | 99.0% | 65.6% | 91.7% |
| keyword spotter (gigaspeech 3.3M) with spellings, 6.0/0.01 | 64.1% | 0.16 | 2.5% | 63.5% | 83.3% | 41.7% | 67.7% |

No false wake in 3.1 h supports "at most about 1 an hour" at 95% confidence and nothing tighter. The rescue ran Parakeet
on 13% of burst judgements; "either" would run it on all of them.

The keyword spotter was retired earlier without a recorded reason. It was tried again with each phrase's spellings
("Okay buddy", "Hey pit crew", "Hey co-pilot") and ever looser settings, until it woke falsely and heard less again:

| score / threshold | held out: heard | false wakes/h | with a transcription check: heard, false wakes/h |
|---|---|---|---|
| 3.0 / 0.05 | 55.2% | 0.08 | 53.4%, 0 |
| 4.0 / 0.02 | 59.4% | 0.08 | 55.7%, 0 |
| 6.0 / 0.01 (best on development) | 64.1% | 0.16 | 58.6%, 0 |
| 9.0 / 0.005 | 52.1% | 0.32 | 46.1%, 0 |

It misses far more than transcription does (79.2%), and it takes its phrase as BPE pieces, so a typed phrase would also
need a sentencepiece encoder on the phone, and its spellings guessed.

## Licences of the evaluation data

Nothing here is shipped or committed. VCTK (CC BY 4.0), Kokoro-82M (Apache-2.0), DEMAND (CC BY 4.0), LibriSpeech
(CC BY 4.0), FMA (per-track Creative Commons, some non-commercial), Model2Vec potion (MIT).
