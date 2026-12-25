# Architecture

Pitcrew is an on-device voice assistant for driving. Nothing leaves the phone: speech recognition,
the language model and the voice all run locally, and the only network use is downloading models.

## Modules

```
                         ┌──────────┐
                         │   app    │  Compose UI, onboarding, wiring
                         └────┬─────┘
          ┌───────────────┬───┴────────────┬──────────────┐
     ┌────▼────┐     ┌────▼────┐      ┌────▼─────┐   ┌────▼───┐
     │ driving │     │  tools  │      │  models  │   │  core  │ (all depend on core)
     └─┬─┬─┬───┘     └─────────┘      └──────────┘   └────────┘
       │ │ └──────────────┐
  ┌────▼─▼────────┐  ┌────▼──────────┐
  │ runtime-sherpa│  │ runtime-llama │
  └───────────────┘  └───────────────┘
```

| Module | Type | Depends on | Status | Role |
|---|---|---|---|---|
| `core` | pure JVM | coroutines | done | Contracts, plus `RulesIntentRouter`, `CompositeIntentRouter`, `Confirmation` and the wake phrase rules (`WakePhrase`, `WakeMatcher`, `WakePhraseTester`): `Transcriber`, `Reasoner`, `Speaker`, `ModelSlot`, and the assistant, intent and tool contracts in `dev.pitcrew.core.assistant`, `.intent` and `.tools`. No Android. |
| `models` | Android library | `core` | done | Manifest, resumable SHA-256-verified downloads (WorkManager), repository of installed models, per-model locks. |
| `runtime-sherpa` | Android library | `core` | done | `SherpaTranscriber` (Parakeet and other NeMo transducers, Moonshine v2, Whisper, Moonshine v1), `SherpaVad` (Silero), `WakeListener` (the wake phrase), `UtteranceCapture` and `MicRecorder`, `SherpaSpeaker` (Piper) and `SystemSpeaker` fallback, and `SharedMic` (one microphone for everything), on sherpa-onnx 2.0.4. |
| `runtime-llama` | Android library, C++ | `core` | done | `LlamaReasoner` on llama.cpp over JNI, plus the FunctionGemma prompt builder. |
| `tools` | Android library | `core` | done, device checks pending | `PitcrewNotificationListener`, `AnnouncePolicy` and `ConversationTracker` (which messages are announced, and which are new), `MessagesTool` (inline reply through `RemoteInput`), `MediaTool` (active media sessions), `CallTool` (`TelephonyCallback`, `TelecomManager`), `ToolAvailability`, and `createToolbox(context)`. Debug builds add a fake-message receiver. |
| `driving` | Android library | `core`, `models`, `runtime-sherpa`, `runtime-llama` | done, device checks pending | `DrivingAssistantSession` (state machine, confirmation, follow-ups), `ModelIntentRouter`, `DrivingService`, the tile, the car receiver, the headset button and `drivingController(...)`. Receives the tools as a `Toolbox`. |
| `app` | Android application | everything above | done, device checks pending | Onboarding, Drive, Crew, Benchmark, Settings, About, Privacy and Licences (see `DESIGN.md`). `AppContainer` is built in `PitcrewApplication.onCreate`, which creates the driving controller before any activity, tile or receiver runs. |

Rules: `core` has no Android dependency. Runtime modules know nothing about each other. `tools` knows
nothing about `driving`. Only `app` wires concrete classes together. See `CONTRACTS.md`.

## Wake phrase

The wake phrase is free text the user chooses in Settings ("Hey Pitcrew" by default; 2 to 5 words of letters, see
`WakePhrase`). There is no keyword model. A voice-activity detector watches the shared microphone and a small speech
model transcribes each short burst of speech, which is compared with the phrase:

```
 SharedMic frames ──► Silero VAD ──► burst (lead-in 0.3 s, up to 2.5 s judged) ──► Moonshine base ──► WakeMatcher
                       (idle, no audio focus,                                      (own recognizer,         │
                        no mode change)                                             or the listener's)      ▼
                                                                         no match: drop        match: wake (open capture)
                                                                                               or command in the same breath
```

- **Which model.** Moonshine base (MIT, 111 MB). It is also a listener, so the wake phrase has no catalogue entry
  of its own: `CrewModels.WAKE_DETECTOR` names the listener entry and the runtime looks it up there. The
  alternative, a second `wake` entry pointing at the same archive, would install the same 111 MB twice. The price is
  coupling: deleting Moonshine base from Crew turns the wake phrase off, so the delete dialog says so, and the Crew
  screen shows it as the "Wake phrase" row of the support crew. When Moonshine base is also the main listener the very
  same recognizer serves both, otherwise a second one is loaded for the session and freed at its end.
- **Bursts.** `WakeListener` starts a burst when the VAD (threshold 0.5, closes after 0.45 s of silence) hears
  speech and keeps 0.3 s of lead-in. Bursts under 0.45 s of speech are not decoded. A burst of up to 2.5 s is
  decoded whole. A longer one is judged on its first 2.5 s only; on a match the listener keeps collecting until the
  speech ends (at most 12 s) so a command spoken in the same breath is complete, on a miss the rest is skipped
  without being decoded. That bounds the cost of a radio or a conversation to one decode per burst.
- **Matching.** `WakeMatcher` ignores case and punctuation, aligns the phrase to the spoken words (one phrase word
  may be two spoken words and the reverse, so "pitcrew", "pit crew" and "pit-crew" all match) and scores each word
  pair by the better of edit similarity of the letters and edit similarity of a consonant skeleton (blind to vowel
  spelling and to "c"/"k", "ph"/"f"). The phrase must start within the first two words. `wakeWordSensitivity` maps to
  the acceptance threshold: 0 is 0.90, 0.5 is 0.75, 1 is 0.60 (`WakeMatcher.thresholdFor`, the one place that decides).
- **Command in the same breath.** If words follow the phrase, the whole burst is transcribed again by the main listener
  (skipped when that is the model that already did it), the phrase is cut off the front of the better text, and the
  rest goes to `session.submitText`. If the main listener does not hear the phrase, Moonshine's own remainder is used.
  Otherwise `session.onWake(preRollSeconds)` opens a capture whose pre-roll starts just after the phrase, so a command
  begun while the phrase was still being recognised is not cut.
- **Echo and debounce.** While a turn runs (`acceptsWake` is false) the detector is reset and frames are dropped, and
  the microphone is ignored for 0.8 s after, then until the VAD has seen quiet, so Pitcrew's own voice is never judged
  from its middle. After a wake nothing is judged for 1.5 s.
- **Privacy.** Audio stays in memory and is dropped after the decode. Debug logs carry transcripts only through
  `PitcrewLog.user`, which does nothing in a release build.
- **Test it.** `WakePhraseTester` (implemented by `WakePhraseTesterImpl` in `driving`, reached with
  `wakePhraseTester(context)`) captures once for up to 4 s through the shared microphone and `MicLease`, transcribes
  with Moonshine base and reports what was heard and whether it matched. It needs the microphone permission but no
  session; while it runs the session's own detector is held off (`WakeGate`).

## Shared microphone

There is one `AudioRecord` per process. `SharedMic` reads it and publishes 50 ms frames to a hot flow. While idle in a
driving session the wake listener collects the frames; when it fires, the session starts an `UtteranceCapture` on the
same flow (`startFrom`), so nothing is reopened and no second recorder exists. `SharedMic` keeps the last 2 s for
`framesWithPreRoll`. After the wake phrase the capture ignores the first 0.2 s for the VAD so the "listening" tone is not
heard as speech. A `MicLease` counts users (the session, one push-to-talk outside a session, "Test it"), and the
microphone closes when the count reaches zero. `SharedMic` counts frames that are exactly zero and logs, when a
recording ends, how many there were and when the first live frame came: exact zeros mean the system muted the
recording, not that the room was quiet.

## Voice pipeline

```
 push-to-talk ──┐
 headset button ┤                     ┌──────────── rules match ────────────┐
                ▼                     │                                     ▼
 mic ──► MicRecorder ──► SherpaVad ──► Transcriber ──► IntentRouter ──► tools (messages, media, calls)
 (16 kHz,   (50 ms        (Silero,     (Parakeet /    │      ▲                │
  mono)      frames)       trims,       Moonshine)     │      │                ▼
                           ends on                     │      │          action result
                           silence)                    │      └─ model (FunctionGemma) fallback
                                                       ▼
                                          FreeForm ─► Reasoner (Gemma 3 1B) ─► text
                                                                                 │
                                                       Speaker (Piper) ◄─────────┘ (also speaks tool results)
```

1. **Capture.** A push-to-talk press (screen control, headset button or notification action) starts
   `UtteranceCapture`. `MicRecorder` delivers 16 kHz mono float frames of 50 ms and the RMS of the latest frame as
   `level` (the UI smooths it), which becomes `AssistantState.Listening(level)`. The Silero VAD ends the capture early after
   0.8 s of silence following speech, or the release of the control ends it. Limits: 6 s with no speech, 25
   s maximum. Leading and trailing silence is trimmed with 0.5 s padding. If the VAD heard nothing,
   transcription is skipped, because ASR models invent words for silence.
2. **Transcribe.** `Transcriber.transcribe(pcm)` returns text (state `Transcribing`). Long audio is
   chunked inside the runtime.
3. **Route.** `IntentRouter` maps the text to an `Intent`. Rules handle the common commands (play,
   pause, next, read messages, answer, reject, time, stop, repeat, help) without any model. If no rule matches
   with enough confidence, FunctionGemma 270M runs as a function-calling classifier with greedy sampling. An
   utterance that matches nothing becomes `FreeForm`. State is `Thinking`.
4. **Act.** Tool intents call `MessagesTool`, `MediaTool` or `CallTool`. A reply is dictated, read back, and
   goes through `AwaitingConfirmation` before `MessagesTool.reply` is called. `FreeForm` goes to the
   `Reasoner` (Gemma 3 1B) as a short chat turn.
5. **Speak.** The result text goes to `Speaker.speak` (state `Speaking(text)`). Piper synthesises and
   streams PCM to an `AudioTrack` holding transient-may-duck audio focus, so music ducks under the voice. If no
   Piper voice is installed, `SystemSpeaker` uses Android's `TextToSpeech`.

Every `Reasoner` call is independent: no context is remembered between calls. Conversation memory,
if any, is the session's job and is passed in with each call.

### The session

`DrivingAssistantSession` is the state machine (Idle, Listening, Transcribing, Thinking, Speaking,
AwaitingConfirmation, Error). It uses no Android class: the microphone, voice, models, clock and tools
arrive through small interfaces, so `driving/src/test` runs it on virtual time with fakes. One turn runs at a
time; a new push-to-talk, the Talk action or a headset press cancels the turn in flight, including speech.
Announcements (a message, a call) queue until the turn ends, except that a ringing call takes precedence.

- Incoming message, `announceMessages` on, driving mode on: a short settle window collects a burst, then one
  announcement follows (see "Announcements" below). ALWAYS says "Rahul on WhatsApp says: ...", ASK_FIRST says
  "Message from Rahul on WhatsApp. Read it?", SENDER_ONLY says only the sender. Then the follow-up window opens, so
  "reply, I'm ten minutes away" works. The reply is read back and needs a yes.
- Incoming call: "Call from Rahul. Answer?", then "answer" or "decline". If answering is not supported on the phone it says "I can't answer calls on this phone."
- The follow-up window listens for `followUpSeconds` with no wake word and ends silently if nobody speaks.
- **A push-to-talk release belongs to its press.** `pushToTalkDown` takes a press number; the capture it opens carries that
  number, and `pushToTalkUp` ends only a capture opened by the press that is held. A release that arrives late, twice, or
  with nothing held (a wake capture, a follow-up window, a call window) is ignored, and the held press is forgotten when
  the session stops. Before this a release was remembered until the next press, so after one push-to-talk every later
  wake, follow-up, confirmation and call-answer capture ended after 0.1 s.
- **A ringing phone owns the session.** From the moment a call rings until it is answered, declined or gone, every
  utterance, spoken or typed, is a reply to the call (answer, decline, or nothing). The call question stays open for as
  long as it rings (windows of 7 s, at most 90 s), and is asked again only on every other reply that makes no sense. After
  the cap the question lapses but the ringing still owns what is said, and a message waits in the queue until the
  ringing ends: nothing is read out over a ringing phone. Answer and decline are verified against the call state by the
  tool; a failure is said ("I couldn't pick up. Answer on your phone.").
- **In a call** the session says and hears nothing and the microphone is released. The Drive screen and the notification
  show **End call** instead of the talk controls (`DrivingController.endCall`, `DrivingService.ACTION_END_CALL`). It
  runs `CallTool.hangUp()` (the platform's end-call, then the dialer's Hang up button, each checked against the call
  state) only while the phone is off hook, ignores a second tap while the first works, and shows a failure as an error
  ("I couldn't end the call. Use your phone.") rather than hiding it. There is **no voice hang-up**: the call owns the
  microphone, and whether Android hands a third-party recorder any audio during a call is not verified (the debug
  recording diagnostics below are there to settle it). No accessibility service is used.
- The transcript keeps the last 50 turns in memory. Nothing is written to disk.
- Message text, transcripts and prompts are never logged. Debug logs show states and lengths. The one exception is
  Pitcrew's own debug fake-message notifications (`dev.pitcrew.debug.FAKE_MESSAGE`), whose text is test data and
  goes to `PitcrewLog.d`, which does nothing in a release build.

### Announcements

What Pitcrew says about new messages is decided in three places, each of which runs as a plain JVM test.

**1. Which notifications count, and what is new (`tools`).** `NotificationParser` reads a notification into plain data
(`NotificationFacts`). Then:
- `AnnouncePolicy` (small, pure) accepts a notification that is `CATEGORY_MESSAGE`, uses `MessagingStyle`, or has a
  free-text reply action and comes from a known messaging app (WhatsApp and Business, Google and Samsung Messages,
  Telegram, Signal, Instagram, Messenger, Slack, Teams, Discord, or whatever the default SMS app is). It refuses group
  summaries, ongoing and foreground-service notifications, silent channels (importance below default, read from the
  listener's ranking), Pitcrew's own notifications (except the debug `pitcrew_test_messages` channel), and anything
  that is not a message. Inside an accepted notification it drops "Checking for new messages"-style placeholders and
  one-time codes (a 4 to 8 digit code plus a word such as "verification", "OTP", "your code", and Android's own
  redaction phrase). A refused notification is never announced and never shows up in "read my messages".
- `ConversationTracker` remembers which messages of each conversation were already shown, by a hash of timestamp, sender
  and text (never the text), so an updated notification yields only its new messages, in order, and an app that posts
  one notification per message is followed across them. Messages up to the user's own latest reply count as read, and
  the memory survives the user's replies. It is dropped when the last notification of the conversation is dismissed.
  The snapshot taken when the listener connects is remembered but not announced.
- `MessageStore` emits one `IncomingMessage` per new message and lists what is still unread, one entry per message.

**2. Saying it (`driving/announce`).** The session collects the messages that arrive within a settle window (2.5 s, restarted
by each new message, 8 s at most; it is its own job, so pressing Talk does not drop a burst) and queues one
announcement. The existing queue never interrupts a turn, a spoken answer or a pending confirmation: it waits. When it
starts, messages whose notification was dismissed in the meantime are dropped (`MessagesTool.isShowing`).
`AnnouncementPlanner` then turns the batch into a `Plan` (text, an optional yes-or-no `ReadOffer`, and which message
"reply" refers to):

| Batch | ALWAYS | ASK_FIRST | SENDER_ONLY |
|---|---|---|---|
| one message | "Rahul on WhatsApp says: where are you?" | "Message from Rahul on WhatsApp. Read it?" | "Message from Rahul on WhatsApp." |
| several from one person | "Rahul sent 3 messages: hey. where are you? call me." | "3 messages from Rahul on WhatsApp. Read them?" | "3 messages from Rahul on WhatsApp." |
| a group, short | "Family group: 2 new messages. Mum: dinner at eight? Priya: I'll bring dessert." | "Family group: 2 new messages, from Mum and Priya. Read them?" | "Family group: 2 new messages, from Mum and Priya." |
| a group, long | "Family group: 4 new messages, from Mum and Priya. Read them?" | same | "Family group: 4 new messages, from Mum and Priya." |
| several conversations | "New messages from Rahul and the Family group. Read them?" | same | "New messages from Rahul and the Family group." |

`SpeechText` cleans every message first: links become "a link to youtube.com" (or "a link" for shorteners), repeated
emoji vanish (a message of only emoji says one name: "a thumbs up"), phone numbers are read in groups of digits, "[image]",
"Photo", "Voice message" and "Sticker" become "sent a photo", "sent a voice message", a quoted-reply prefix is cut, and
"lol" or "brb" stay as written. A message of more than 25 words or 160 characters (`Brevity`) is long: the chat thinker
(`ThinkerSummarizer`: strict prompt, greedy, at most 40 tokens, 2 s budget including model load) gives a topic, and
Pitcrew says "Rahul sent a long message about <topic>. Want me to read it all?". FunctionGemma is never asked, and with
no chat model, the thinker off, an error or a timeout the heuristic is used: "Rahul sent a long message: <first
sentence, cut at 15 words>…and more. Want me to read it all?". Yes, "read it" or "read it all" reads the whole cleaned
text, capped at about 500 characters; no skips it. A load that outlasts the 2 s keeps going in the background, so the first long
message after start-up may get the heuristic and the next one a summary. Any reply, "reply on my way", still works after
any of these: `lastMessage` is set before the question, and a reply goes through the unchanged confirm flow. After
an announcement that covered several conversations nothing is guessed: "reply" asks "Who should I reply to, Rahul or the
Family group?" and "reply to Rahul ..." works.

**3. On request.** "Read my messages" uses the same cleaning, grouping and summarising, newest conversations first, three at a
time, then "There are more. Keep going?". Only one question is open at a time: a long message asks "Want me to read it all?"
first, and the paging question follows after the answer.
### Device check for announcements

Debug builds only. These post Pitcrew's own test notifications (channel "Test messages", app label "Pitcrew", so
speech says "Rahul on Pitcrew ..."); no other app's notification is touched. They need notification access and
`POST_NOTIFICATIONS` granted to the debug build, `announceMessages` on and `readMessageBody` ALWAYS (the default). Start
driving first. Every command is one line: the remote command is in single quotes, so there are no apostrophes in the
texts, and `-n` names the receiver.

```sh
adb shell am start -n dev.pitcrew.app/dev.pitcrew.driving.debug.DebugStartActivity     # start driving mode
adb logcat -s PitcrewSession PitcrewFakeMessage                                          # what was said, for these test messages only
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --ez clear true --ei id 0'   # reset chat 0 (also id 1, 2)
```

**A burst of three messages, one notification growing by one every 0.4 s.** Expect one announcement about 2.5 s after the
third, not three: "Rahul sent 3 messages: hey. where are you? call me."

```sh
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es texts "hey|where are you?|call me" --ei id 0'
# Only what is new: a fourth message into the same notification. Expect "Rahul on Pitcrew says: also bring water", not the first three again.
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es text "also bring water" --ei id 0 --ez append true'
# The same burst as one notification per message (some apps do this). Same single announcement.
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es texts "hey|where are you?|call me" --ei id 0 --es mode separate'
```

**A group chat.** Short: read straight away, "Family group: 2 new messages. Mum: dinner at 8? Priya: I will bring dessert."
Long: "Family group: 4 new messages, from Mum, Priya and Dad. Read them?", then say "yes" or "read them".

```sh
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es group Family --es senders "Mum|Priya" --es texts "dinner at 8?|I will bring dessert" --ei id 1'
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es group Family --es senders "Mum|Priya|Dad|Mum" --es texts "dinner at 8 on Saturday at the lake house?|I will bring dessert and some drinks for everyone|Dad says he can drive the big car this time|great see you all there" --ei id 1'
```

**Two conversations at once** (send both within 2 s). Expect "New messages from Rahul and the Family group. Read them?"; a
"reply on my way" now asks "Who should I reply to, Rahul or the Family group?".

```sh
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es text "where are you?" --ei id 0'
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es group Family --es senders "Mum|Priya" --es texts "dinner at 8?|I will bring dessert" --ei id 1'
```

**A long message.** With Gemma 3 as the thinker: "Rahul sent a long message about <topic>. Want me to read it all?" With FunctionGemma only, or if
the model is still loading: "Rahul sent a long message: I was thinking we could all meet this weekend at the lake house and then…and more.
Want me to read it all?" Then "yes" (reads it), or "reply sounds good", then "yes" (the confirm flow; the fake notification shows "You: sounds good").

```sh
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es text "I was thinking we could all meet this weekend at the lake house and then drive up to the mountains together if the weather holds up and everyone can get away from work" --ei id 0'
```

**A link and emoji.** Expect "Rahul on Pitcrew says: watch this a link to youtube.com" (the emoji are dropped), and for the
emoji-only message "Rahul on Pitcrew sent a thumbs up." If the shell mangles the emoji, the first still passes.

```sh
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es text "watch this https://youtu.be/dQw4w9WgXcQ 😂😂😂" --ei id 0'
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es text "👍" --ei id 0'
```

**Nothing should be said** for these (they reach the policy, which drops them): a one-time code and a placeholder.

```sh
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Bank --es text "Your verification code is 482913" --ei id 2'
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender WhatsApp --es text "Checking for new messages" --ei id 2'
```

The fake hook cannot show the notification-level rules (a ride-tracking ongoing notification, a shopping promo, a muted
chat, a real app's group summary, the default SMS app), because those depend on the real apps' flags and channels.
Check them with real WhatsApp, Google Messages, a rideshare app and a shopping app.

### Foreground service and audio

`DrivingService` is a foreground service of type `microphone`. `mediaPlayback` is not declared because
Pitcrew plays no media: replies are TTS on the assistant stream, and the headset button needs only an inactive-looking
`MediaSession` that receives key events. If a later device test shows Android will not route the key without it,
add it then. The service checks `RECORD_AUDIO` before `startForeground`, because Android throws without it.
Audio focus is requested by the voice only while it speaks (`GAIN_TRANSIENT_MAY_DUCK`, `USAGE_ASSISTANT`),
which the running service permits. A car Bluetooth device in `carDevices` is selected with
`setCommunicationDevice` at session start and cleared at stop; music may fall back to the headset's call
profile while it is set (to verify with a real car).

### Starting and stopping

`DrivingLifecycle` runs every start and stop under one lock and exposes `active` (live) and `starting` (a start was
accepted and is not live yet). The Start control sets `starting` at once: it is disabled and says "Starting…", the crew chips
show the session's own loading and a line says how many of the installed crew have loaded, and a Cancel gives the start up.
A second tap, from the button, the tile or the car prompt, is ignored while `starting`. Every way out clears it: the service
refused, it could not become foreground, the load or the runtime failed, the service was destroyed, the user stopped, and a
watchdog (60 s) that cancels a start nobody finished and shows "Driving mode is taking too long to start. Try again." A missing
microphone permission is requested by the Start tap and the start continues by itself only if that dialog ends in "allow"; a
permission granted later in system settings never starts a session. Each entry point logs itself in debug builds (tag
`PitcrewUi`: button, tile, car prompt, trampoline, debug start).

The session notification has Talk and Stop, or End call and Stop while a call is up (the text then reads "On a call. Pitcrew is
not listening", and it is re-posted when the call state changes).

### Measured performance (Pixel 9a, arm64)

Real-time factor (RTF) is processing time divided by audio duration; lower is faster.

| Stage | Model | RTF | Load | Resident memory |
|---|---|---|---|---|
| Listener | Parakeet TDT 0.6B v2 int8 (2 threads) | 0.11-0.13 | 3.6 s | about 670 MB more than before it loaded |
| Listener | Moonshine base v2 (2 threads) | 0.12-0.13 | 2.2 s | about 200 MB more |
| Voice | Piper | about 0.11-0.16 | 1.3 s | |

Listener decode times on a Pixel 9a, median of 5 warm runs of read speech, by thread count (Tensor G4; more threads
is slower here, so `SherpaTranscriber` uses 2):

| Clip | Parakeet 2 / 3 / 4 / 6 threads | Moonshine base 2 / 3 / 4 threads |
|---|---|---|
| 2 s | 267 / 252 / 440 / 743 ms | 255 / 285 / 309 ms |
| 4 s | 452 / 526 / 698 / 733 ms | 486 / 494 / 552 ms |
| 7.4 s | 825 / 936 / 1465 / 1509 ms | 783 / 896 / 969 ms |

The first decode after a load is 430-860 ms for 4 s of audio, so `SherpaTranscriber.load` ends with a one-second silent decode to absorb it (the effect of the warm-up is not re-measured yet). Parakeet is far
under the 1.2 s budget for the end-of-speech to text time of a 4 s command, so it is the default listener
(`CrewModels.DEFAULT_LISTENER`). On a 20-thread x86 laptop Moonshine base is about four times faster than Parakeet (116 ms against 441 ms for 4 s at 4
threads), while on the phone the two are level, so the laptop is no proxy for the phone's ordering. Retired: Whisper tiny (RTF about 0.11, 0.7 s load) and Moonshine tiny (RTF about 0.06,
1.2 s load) were measured earlier and are no longer offered.

| Thinker | Decode | Prefill | Resident memory |
|---|---|---|---|
| FunctionGemma 270M | 40-61 tok/s | about 200 tok/s | about 730 MB RSS |
| Gemma 3 1B | 13-20 tok/s | about 40 tok/s | about 1.5 GB RSS |

What this means for the design (estimates derived from the numbers above, not measured end to end):

- Transcribing a 4 s utterance takes about 0.45 s with Parakeet and about 0.5 s with Moonshine base, measured.
- FunctionGemma routing without a cache reads its whole 500-token prompt every time, about 3.3 s of prefill
  on the Pixel 9a plus 0.1 to 0.4 s to decode a short call. The declarations, instruction and worked examples
  are the same on every request, so `LlamaReasoner` keeps them in the KV cache (see "Prompt-prefix cache"
  below) and a request evaluates only its own 15 to 25 tokens: **0.35 s for a call with no arguments and
  0.6 s for one with an argument**, measured through `ModelIntentRouter` on the device. Reading the
  declarations once takes about 3.8 s, done in the background when driving starts. Rules still go first, as
  they answer in a microsecond or so and the model is the fallback.
- Gemma 3 1B decodes at 13-20 tok/s, so a 30-token spoken answer takes 1.5-2.5 s after about 1 s of prefill
  for a small prompt. Stream tokens to the voice by sentence rather than waiting for the full reply.
- Piper speaks faster than real time (RTF 0.11-0.16), so synthesising a sentence finishes well before it has
  been played. Synthesise the next sentence while the current one plays.
- Memory: the two language models together are about 2.2 GB. The speech models were not measured separately.
  The project goal is to keep the models resident for the whole driving session and not cold-start one per
  request, so budget their sum against the device RAM. `minRamMb` in the manifest warns the user, and a
  phone that cannot hold both should be steered to a smaller thinker. How far this holds on a phone with
  less RAM than the Pixel 9a is not measured yet.
- Latency: the goal is about 1.5 s from the end of speech to the start of the reply. A rules-routed command
  fits it (transcription about 0.25 s, then a tool call and the first audio). The FunctionGemma fallback,
  at about 0.4 to 0.7 s with the cache warm, adds that on top of the transcription, and a request that
  arrives while the declarations are still being read (the first seconds of a session) waits for that read
  and is likely to time out at the 2 s budget, so keep the rule set broad. It is an unreliable classifier:
  see "Routing accuracy" below.

Where the numbers come from, once measured: the session's `lastTiming.captureEndToSpeakMillis` runs from the
end of the capture to the moment the voice is asked to speak. It leaves out the 0.7 s of silence the VAD waits
for before it ends a capture, and Piper's time to the first audible sample, so the user-felt delay is about
that plus both. The caller's number and name come from the phone app's call notification (the title), which
needs notification access; `TelephonyCallback` only says the phone is ringing.

### Not measured yet

The phone was not attached while the driving phase was built, so these are written and compile but have not
run: the wake listener's latency, CPU and false wakes on the phone (`WakeListenerBenchTest` measures them), and its recall on the
user's own voice and accent; the voice-loop and model-routing latencies;
the FunctionGemma routing accuracy; the foreground-service start and stop; and everything that needs a real
account, call, car or media app. `driving/scripts/push-test-models.sh` and the README of `runtime-sherpa`
list the commands.

## Diagnostics and evaluation recordings (debug builds only)

None of this exists in a release build, and none of it is logged or uploaded.

- **Recording view.** `AudioRecordingDiagnostics` registers an `AudioRecordingCallback` for the whole session and reads
  `activeRecordingConfigurations` where a capture begins and ends. It logs (tag `PitcrewMic`) how many recordings are active
  and, for each, the source, `isClientSilenced`, the input device type and the sample rate. Android shows other apps'
  recordings without source or device (source `hidden`), so only this app's own recorder carries both. It is the check
  for "does the system silence a third-party recorder during a call", next to `CallMicProbe`, which counts frames that are
  exactly zero. It cannot name the app's own recorder by session id (the `AudioRecord` lives in `runtime-sherpa`), so it
  relies on the source and device being present.
- **Recording session.** `dev.pitcrew.debug.EVAL_START --es label run1` saves, in
  `getExternalFilesDir("debug-eval")/run1`, every captured command as `001.wav` and `001.txt` (and a line in `index.tsv`)
  and, unless `--ez bursts false`, every speech burst the wake listener judged, hit or miss, as `burst-001.wav` and
  `burst-001.txt` with a line in `bursts.tsv` (sequence, time, seconds, `WAKE` or `miss`, score, threshold, kind, the active
  wake phrase, what the wake model heard). Bursts are numbered on their own, capped at 1000 a session, and a burst is never
  the target of a turn's trace notes. `EVAL_MARK --es text "line 7"` puts a line of the script into `index.tsv`,
  `EVAL_STOP` ends it. **Bursts include whatever was said near the phone, other people and the radio included**, so keep the
  session short and delete it afterwards.
- **Deleting.** `dev.pitcrew.debug.RECORDINGS_DELETE --es label run1` deletes one session (stopping it first if it runs);
  `--ez all true` deletes every session and the rolling folder `debug-utterances`. A label is made safe the same way when it
  is created and when it is deleted, so it cannot name a path outside the recordings folder.
- **Where the listener reports.** `core` has `WakeBurstTap` (`dev.pitcrew.core.wake`), a plain holder like `MediaKeyGate`.
  `WakeBurstTap.observer` is set only while a session records bursts; the listener calls
  `WakeBurstTap.report { JudgedBurst(audio, heard, score, threshold, accepted, kind, decodeMillis) }` once for every burst it
  decodes (inline, so it costs nothing when nobody observes). `WakeListener.process` is the call site, right after
  `matcher.evaluate(text)`. Until that call is in place no burst is saved.

## Threading model

- **Main thread.** UI only. All `AssistantSession` commands return quickly and are safe to call from it.
  Flows are `StateFlow` and need no particular dispatcher to collect.
- **Session scope.** The session owns one `CoroutineScope` (a `SupervisorJob`) for the lifetime of the foreground service.
  One turn is one coroutine in it, so `cancel()` cancels a single `Job` and everything it started.
  The session processes one turn at a time. A new push-to-talk press cancels the turn in flight,
  including speech.
- **Microphone.** `MicRecorder` reads `AudioRecord` on `Dispatchers.IO` and exposes a `Flow` of frames. The
  VAD and the utterance collector run on `Dispatchers.Default`.
- **Transcription.** On `Dispatchers.Default`. Decodes are serialised by a mutex, so one recogniser never
  runs two at once. `load` builds the new recogniser first and then swaps it in, closing the old one.
- **Language model.** `LlamaReasoner` runs generation on a single-thread dispatcher
  (`Dispatchers.IO.limitedParallelism(1)`), and a lock protects the native handle, so `release()` cannot free a model
  during generation. Each `chat` or `generate` call returns a cold `Flow<String>` of text chunks; cancelling
  the collector sets a native cancel flag that aborts decoding. Calls are served one at a time. Native build uses
  OpenMP and the thread count in `LlamaConfig` (default 4) should match the performance cores.
- **Speech.** `SherpaSpeaker` synthesises on `Dispatchers.Default` and plays PCM on `Dispatchers.IO`, with a
  mutex so only one utterance speaks at a time. `stop()` interrupts and releases audio focus.
- **Model install.** Downloads run in WorkManager. Installing, deleting and discarding partial downloads of the
  same model are serialised by `ModelLocks` (per model id, internal to `models`). The runtimes do not take that
  lock, so load only models the repository reports as installed.
- **Heavy work never blocks Main.** The three engines compete for the same CPU cores. The turn pipeline is
  sequential on purpose, so they never run at once, apart from synthesising the next sentence while the
  current one plays.

## Android constraints

These come from the Android research behind the design (Android 14 to 17; items marked in the research as
unverified need a device test).

1. **Start every voice session from a user action.** Use a notification action or a visible activity. A media
   key should also qualify under Android 17's rules, but that is unverified and needs a device test with the
   screen off. Never start the microphone foreground service from boot. For a Quick Settings tile, open a
   visible activity first and then start the service, because starting it directly from the tile is unverified.
2. **One session foreground service of type `microphone`.** Request `RECORD_AUDIO` before starting it. Add
   `mediaPlayback` only if Pitcrew plays media itself. This service satisfies Android 17's background-audio rule
   at target SDK 36. The while-in-use requirement arrives with a target SDK 37 bump, so always start the
   service from a user action.
3. **Request audio focus only while the session service runs** (a rule for target SDK 35 and later). Use
   `USAGE_ASSISTANT` with `CONTENT_TYPE_SPEECH` for replies, `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` for
   navigation prompts and `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` so music ducks.
4. **Headset button.** Own the media key session (a media3 `MediaSessionService`) and handle
   `onMediaButtonEvent`. Other apps hold the key target at times; show that state in the UI.
5. **The notification listener is the core permission.** It provides message text, control of other apps'
   media (`getActiveSessions(ComponentName)`) and the key-target query. Deep-link to
   `ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS`. Expect a restricted-settings block on sideloaded builds
   (Settings > Apps > Pitcrew > More > Allow restricted settings), and verify it on a device.
6. **One-time codes are skipped, not spoken.** Android hides a detected code from listeners it does not trust, and
   the announcement rules also drop an unredacted "your verification code is ..." message. Neither is announced or
   read on request, and nothing tries to get around the redaction.
7. **Reply without launching UI.** Find `SEMANTIC_ACTION_REPLY`, fill the `RemoteInput` with
   `addResultsToIntent`, set `setResultsSource`, and send from the session. Use `SEMANTIC_ACTION_MARK_AS_READ`
   for read receipts. Handle pending intents cancelled by a force stop.
8. **Calls.** Announce an incoming call through `TelephonyCallback` (`READ_PHONE_STATE`), the number through
   `CallScreeningService` or the call log, and the name through `READ_CONTACTS`. Answering or ending a call needs
   the dialer role (`InCallService`) or the wearable-companion route. Treat `acceptRingingCall` and `endCall` as
   deprecated: `CallActions` tries each, then the dialer notification's button, and trusts only the call state afterwards.
   Not verified on a device yet.
9. **Driving detection without Google Play services.** A user-started session is the primary trigger. A manifest
   `ACTION_ACL_CONNECTED` receiver (exempt from background limits) posts a tappable "start driving mode"
   notification, but it cannot start the microphone service itself. Do not depend on Activity Recognition, since
   F-Droid builds have no Play services.
10. **Car headset audio routing.** Use `setCommunicationDevice` (SCO or LE Audio) for microphone input and
    `clearCommunicationDevice()` when the session ends. Test with the real headset.
11. **Session notification.** A Live Update (`ProgressStyle` or the standard style, with
    `POST_PROMOTED_NOTIFICATIONS` and `FLAG_ONGOING_EVENT`) fits an active driving session whose state changes.
    Keep it a standard notification, with no `RemoteViews`.
12. **Network and memory.** Model downloads run in WorkManager. Watch Android 17's app memory limiter, since
    on-device models are large: check `ApplicationExitInfo` for `REASON_MEMORY_LIMITER`, and keep resident memory
    in the figures above.
13. **Future target SDK 37.** The while-in-use rule for audio, the background-activity-launch
    `ALLOW_IF_VISIBLE` migration, the `IntentSender.sendIntent` opt-in and the activity-switch opt-in
    (`allowCrossUidActivitySwitchFromBelow`, which can break assistant-launched UIs) change behaviour.
    Starting the session service only from user actions keeps the bump safe.

### Packaging

- `app` sets `jniLibs.useLegacyPackaging = true`. ggml discovers its CPU backend variants
  (`libggml-cpu-android_*.so`, chosen at run time for the phone's Arm features) by scanning
  `nativeLibraryDir`, so the libraries must be extracted to disk.
- `app` drops `libsherpa-onnx-c-api.so` and `libsherpa-onnx-cxx-api.so` (about 8 MB, never loaded) and
  ignores the `espeak-ng-data` assets inside piper-phonemize, since each voice ships its own copy.
- ABI is arm64-v8a only.
- The two JitPack AARs (sherpa-onnx, piper-phonemize) are pinned by SHA-256 in
  `gradle/verification-metadata.xml`. llama.cpp is a Git submodule: run `git submodule update --init --depth 1`.
- Licensing: piper-phonemize and espeak-ng are GPL-3.0-or-later, so Pitcrew is too. See
  `THIRD_PARTY_NOTICES.md`.

## Prompt-prefix cache and the routing prompt

`Reasoner.generate` takes `GenerationOptions.cachePrefix`, the part of the prompt that is identical on every
call, and `Reasoner.prepareFixedPrefix(prefix)` reads it ahead of time (the default does nothing, so
other `Reasoner`s are unaffected). `LlamaReasoner` implements it:

- It tokenises the whole prompt and compares the token ids with what its KV cache holds (`PrefixCache`, plain
  Kotlin, unit-tested). The common head is not evaluated again; the native side checks the claim against the
  cache (`llama_memory_seq_pos_min/max`) and falls back to a full evaluation if they disagree.
- When a call ends, whatever the reason (finished, stop string, cancelled, error), everything after the
  first `retain` prompt tokens is removed with `llama_memory_seq_rm`; with no prefix that is everything.
  So a reply never depends on an earlier call. A different prefix reuses only the tokens before the first
  difference, and `chat()` and a call without a prefix leave the cache empty.
- At least one prompt token is always evaluated, since its logits start the reply. The context keeps the
  full-size sliding-window cache (`swa_full`), so the prefix is never evicted.
- A cancelled prefill keeps the chunks (512 tokens) that were completed. One chunk covers a 500-token
  prefix, so an aborted first read is lost: `ModelIntentRouter` reads the prefix in the background
  (`warmUp()` at session start, and again after a request that timed out) instead of inside the budget.
  `DrivingLifecycle` runs the warm-up once the session is live, on its own scope. A stop cancels it
  straight after the microphone is released, waits for it at most one teardown bound, and only then frees
  the model, which also makes a native call that ignored the cancellation return.
- Numerics: reading the prefix and then the request splits the prompt in two batches where an uncached
  call evaluates it in one, which changes floating-point rounding slightly, and this model's borderline greedy
  choices flip with it (12 of 77 phrasings in a host run). With the split in the same place for both, the
  cached answers were byte-identical to the uncached ones for all 77, after a different request and after a
  cancel in the middle of decoding. So the cache itself is exact; the variation is the model's.

`FunctionGemmaPrompt.buildPrefix(declarations, instruction, examples)` and `userTurn(request, primeCall)`
split the official prompt; `prefix + userTurn(r)` equals `build(...)`. The routing prompt is in
`CommandMapping`: eleven functions, each with a few words of hint in brackets, an instruction line ("Always
call one function that fits ... Never apologize") and five worked examples in call syntax, all in the
developer turn. The model turn is opened with `<start_function_call>call:`, so the model can only continue
with a function name and cannot refuse or chat. Host experiments (same GGUF, x86) found that worked examples
as earlier user/model turns made this model copy the last answers, and that accuracy falls as functions are added.

## Routing accuracy

The 270M FunctionGemma is a weak classifier for casual speech. On 82 phrasings written for the purpose
(host runs of the same model; only a sample was run on the phone) it picks the intended function about
60 percent of the time, and not reliably: borderline cases flip with small numeric changes. That is why
rules come first, and why `CommandMapping.fromCall` maps near misses (a `help` call or an unknown name for an
utterance that mentions messages; `play_music` with a query like "something else" or "this track"; placeholder
arguments such as `from: sender name`). Anything else it cannot name becomes `FreeForm`. Because the call is
primed, the model cannot decline, so for small talk it names something: `CommandMapping.gate` refuses
`answer_call` and `reject_call` unless a call is ringing and `stop_driving` unless the words are about driving
mode ("stop", "I'm home" and "please stop talking" never end it). What is left is harmless when wrong: a skip,
the time, reading messages. Do not add model-routed functions with side effects.

## Models that were retired

The catalogue was trimmed to Parakeet TDT 0.6B v2 and Moonshine base (listeners), FunctionGemma 270M and Gemma 3 1B
(thinkers), Piper Amy and Lessac (voices) and Silero VAD. Whisper tiny and base, Moonshine tiny, the GigaSpeech keyword
spotter, Qwen2.5 1.5B and Llama 3.2 1B are gone. A phone that has them installed is cleaned up when the app starts
(`createModelRepository` runs `RetiredModels.cleanUp`, logged with tag `ModelRetire`): every directory under the models
root whose name is not a catalogue id is deleted and its size counted, stored defaults that name an unknown model
(including the removed `wake` slot) are cleared, and a slot that lost its default gets an installed catalogue model of the
same slot if there is one. Nothing crashes on a stale id: the repository only ever resolves ids through the catalogue.

Defaults are resolved, not remembered: a default the user chose with "Set as default" wins while that model is installed;
otherwise the best installed model does (`CrewModels.DEFAULT_LISTENER` first, then catalogue order). The first model to
finish downloading therefore never locks the slot. Defaults stored before this was tracked count as the user's choice.
A phone whose listener was retired has no listener until a new one is downloaded; the Crew screen then shows "Download
recommended crew" at the top, which is how someone who has already finished onboarding gets back.
