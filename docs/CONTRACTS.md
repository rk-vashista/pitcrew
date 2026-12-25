# Contracts

How the session, router, tools and UI fit together. Everything below lives in `core` (pure JVM, no
Android), so the two sides of the next phase can build against it in parallel and test against fakes.

```
            app (UI)                          driving + tools
  ┌────────────────────────┐        ┌──────────────────────────────────┐
  │ Compose screens        │ state  │ DrivingSession : AssistantSession│
  │  render:               │◄───────│   mic, VAD, Transcriber          │
  │   state, transcript,   │        │   IntentRouter (rules → model)   │
  │   crewStatus           │ calls  │   Reasoner, Speaker              │
  │  send: pushToTalk*,    │───────►│   uses ▼                         │
  │   cancel, confirm,     │        │ Toolbox: MessagesTool, MediaTool,│
  │   submitText           │        │   CallTool, ToolAvailability     │
  └────────────────────────┘        └──────────────────────────────────┘
        depends on core only for these types; wired once, in app
```

## Packages

| Package | Contents |
|---|---|
| `dev.pitcrew.core.assistant` | `AssistantSession`, `DrivingController`, `AssistantState`, `Turn`, `TurnRole`, `PendingAction`, `ActionSummary`, `ActionKind`, `CrewStatus`, `CrewMember`, `LoadState` |
| `dev.pitcrew.core.intent` | `Intent`, `IntentRouter`, `RouteResult`, `RouteSource`, `RouterContext`, `RulesIntentRouter`, `CompositeIntentRouter`, `Confirmation` |
| `dev.pitcrew.core.settings` | `PitcrewSettings`, `MessageReadMode`, `CarDevice`, `SettingsStore` |
| `dev.pitcrew.core.tools` | `Tool`, `Toolbox`, `ToolResult`, `FailureReason`, `Requirement`, `ToolAvailability`, `MessagesTool`, `IncomingMessage`, `MediaTool`, `NowPlaying`, `CallTool`, `IncomingCall` |

Everything is documented with KDoc in the source. Read the files; this page only explains how they fit.

## Who owns what

- **UI engineer (`app/`)** consumes `AssistantSession` and `ToolAvailability`. Never imports `driving`
  or `tools` classes except in the single wiring point (see below).
- **Driving engineer (`driving/`, `tools/`)** implements `AssistantSession`, `IntentRouter`,
  `MessagesTool`, `MediaTool`, `CallTool` and `ToolAvailability`. `tools` depends only on `core`.
  `driving` receives a `Toolbox` and never touches notification or telephony APIs.
- Both may add to `core`, but only additively: new `PendingAction` cases, new fields with defaults. A
  change to an existing signature needs agreement from both, because it breaks the other side.

## The session

`AssistantSession` is the only thing the UI talks to. It exposes three `StateFlow`s and a handful of
commands.

- `state: StateFlow<AssistantState>` is one value at a time. Normal turn: `Idle` → `Listening(level)`
  → `Transcribing` → `Thinking` → `Speaking(text)` → `Idle`. `AwaitingConfirmation(prompt, action)`
  sits between `Thinking` and the action. `Error(message, recoverable)` can follow anything.
  `Listening.level` is the only high-frequency value, at audio-frame rate (50 ms frames, so about 20 Hz). The UI
  smooths it and throttles drawing (see `DESIGN.md`).
- `transcript: StateFlow<List<Turn>>` is the conversation, oldest first. `Turn.id` is a stable list
  key. Roles are `USER`, `ASSISTANT` and `SYSTEM_EVENT` (an incoming call, say). A turn that did
  something carries an `ActionSummary`, which the Drive screen shows as the "last action" card.
- `crewStatus: StateFlow<CrewStatus>` says which listener, thinker and voice are `LOADED`, `LOADING`,
  `MISSING` (nothing installed for the slot) or `FAILED`, with display names. `CrewStatus.Empty` is
  the initial value. The status strip and the "Install your crew" and "Waking the crew" states
  come from it.
- Commands are non-blocking, except `start()`, which suspends while models load. `pushToTalkDown()` /
  `pushToTalkUp()` follow the control, `cancel()` abandons the turn, `confirm(accepted)` answers an
  `AwaitingConfirmation`, and `submitText(text)` injects an utterance with no microphone.

### Confirmation

Anything with a side effect that is hard to undo, such as sending a reply, goes through
`AwaitingConfirmation(prompt, action)`. `action` is a `PendingAction`, plain data such as
`SendReply(messageKey, app, conversation, text)`, not a lambda. The user answers by voice or with
`confirm(true/false)`. The **session** interprets spoken yes and no while it is in
`AwaitingConfirmation`; the router is not consulted for them, so `Intent` has no yes or no case. The UI
only needs to render the prompt and offer two large buttons.

## The router

`IntentRouter.route(utterance, context)` returns a `RouteResult(intent, confidence, source)`. `source`
is `RULES` (patterns, no model) or `MODEL` (the function-calling model). The expected implementation
tries rules first and calls the model only when no rule matches. It never throws: anything it cannot
map becomes `Intent.FreeForm(text)`, which the session sends to the `Reasoner` as a normal chat turn.

`RouterContext` carries what the phone is doing so short commands resolve: a ringing `incomingCall`
("answer"), `lastMessageRead` ("reply"), `mediaPlaying` and `nowPlaying` ("pause", "play"), and
`unreadCount`. The session builds it from the tools before each call. Every field has a neutral
default, so tests can write `RouterContext(mediaPlaying = true)`.

`Intent` clashes in name with `android.content.Intent`. Use an import alias in Android code.

### The router implementations

- `RulesIntentRouter` (core, pure JVM, microseconds) matches many phrasings of every intent after
  lower-casing, removing punctuation and cutting fillers ("um", "please", "can you", the wake phrase). A
  clear match is `STRONG` (0.95) or `MEDIUM` (0.8). Anything unclear returns `FreeForm` with confidence 0,
  or a `WEAK` (0.5) guess for words that only mean something in a state: "answer" with no call ringing,
  "read it" with nothing unread. The text of a reply, a message or a music query is taken from the
  original wording, so "Reply, I'm ten minutes away." gives `Reply("I'm ten minutes away")` exactly.
- `CompositeIntentRouter(rules, model, threshold = 0.7)` returns the rules result when it is confident and
  not `FreeForm`, otherwise asks the model. A model that also gives up keeps the rules' guess if it was a real command.
- `ModelIntentRouter` (driving) uses the thinker: FunctionGemma through `FunctionGemmaPrompt` with eleven
  declarations, worked examples and a model turn that already opens a call (the declarations and examples are a
  cached prompt prefix, see `GenerationOptions.cachePrefix`), or one line of a tiny text grammar for a chat model.
  Greedy decoding, a 2 s budget, and `FreeForm` on timeout, error, no model or `useThinker` off. `warmUp()` loads
  the model and reads the prefix when driving starts. The manifest labels FunctionGemma
  and Gemma 3 both "gemma", so the choice goes by model id. When FunctionGemma is installed it routes
  and a chat model, if installed, answers `FreeForm`; with only FunctionGemma, `FreeForm` answers
  "I can't help with that one yet." Both load lazily and stay loaded.
- `GenerationOptions.cachePrefix` (optional, `null` by default) and `Reasoner.prepareFixedPrefix(prefix)` (default
  no-op) are additive: a `Reasoner` may keep an unchanging prompt start in its model state so that later calls
  evaluate only what follows. A call with a different prefix, or none, behaves as before.
- `Intent.Stop` means "end driving mode", from "stop driving mode", "I'm home" and similar. A bare "stop" is
  never `Stop`: with music playing it pauses, otherwise it falls through. Pressing Talk interrupts speech.
- `Confirmation.parse(text, verb = "send")` reads a yes or no. `YES` needs a clear affirmative and nothing
  but polite words ("yes please send it"), `NO` is any clear negative including "don't send it", and
  anything else, or a mix like "no, send it", is `UNKNOWN`, which the session treats as "ask again, never act".

`Intent.SendMessage(contact, text)` (a new message, not a reply) has no tool in the first version,
because Android offers no generic way to start a message to an arbitrary app. The session should
answer that it can only reply for now, or reply if the contact has a replyable unread message.

## The tools

`Toolbox(messages, media, calls, availability)` is what `driving` receives. Each tool interface is
small, and none of them throws for expected problems:

- Actions return `ToolResult`: `Success` or `Failure(reason, message)`, with `reason` one of
  `PERMISSION_MISSING`, `NOT_FOUND`, `NOT_SUPPORTED` or `FAILED`. The session decides what to say.
- `MessagesTool` has `unread()`, `reply(messageKey, text)` and `markRead(messageKey)`, plus an
  `incoming` flow for announcing new messages as they arrive. `IncomingMessage.canReply` is false when
  the notification has no inline reply action. One `IncomingMessage` is one message: a notification that carries
  three new messages emits three, oldest first, with the same `key`, and `unread()` lists one entry per message (not
  one per notification, and not the thread's older history). `IncomingMessage.conversationId` (a defaulted field)
  is the same for every message of one chat. `isShowing(key)` (default true) says whether a notification is still on
  the shade, so a queued announcement can be dropped once the user has read it elsewhere. Only message
  notifications from messaging apps reach any of this (see "Announcements" in `ARCHITECTURE.md`): promos,
  ongoing and silent notifications, group summaries, one-time codes and "checking for new messages" placeholders do not.
- `MediaTool` has `play`, `pause`, `next`, `previous`, `nowPlaying`, `isPlaying`, plus
  `playFromSearch(query)` for `Intent.MediaPlayQuery` and `changeVolume(change)` for `Intent.Volume` (up, down, mute,
  unmute on the music stream, checked afterwards: a refused or swallowed change is a failure with a sentence to say).
- `CallTool` has `ringing()`, `answer()`, `reject()` and `hangUp()`, plus a `ringingChanges` flow for announcing a
  call the moment it starts and a `phases` flow (`CallPhase` IDLE, RINGING, OFFHOOK). `answer()` and `reject()` try
  the platform's own call, then the dialer notification's Answer or Decline button, and check the call state after each
  (off hook, or no longer ringing, within 1.5 s). `hangUp()` ends a call that is off hook the same way (the platform's
  end-call, then the dialer's Hang up button, verified by the phone going idle); it is what End call presses, and no
  intent reaches it. While a call rings, every utterance is a reply to the call and nothing else is routed or spoken. While a call is off hook the session says and listens to nothing, the
  runtime closes the microphone, and the wake phrase is paused until the phone is idle again.
- `ToolAvailability.missing: StateFlow<Set<Requirement>>` lists what the user still has to grant:
  `NOTIFICATION_ACCESS`, `READ_PHONE_STATE`, `ANSWER_PHONE_CALLS`, `READ_CONTACTS`. Each `Tool` also
  declares `requires`. The permission checklist in onboarding and Settings is driven from this flow.
  Microphone permission is not here: the app asks for it before starting the session.
- A tool that cannot work (permission missing) returns an empty list or null for reads and
  `Failure(PERMISSION_MISSING, …)` for actions. The session should tell the user, once, and point to
  Settings, instead of failing silently.

### Confirmation, in the session

An intent that only the language model suggested and that is hard to take back (next, previous, stop driving mode,
answer, decline) is not run at once: the session asks "Skip to the next track?" and acts on a yes. A clear new command
instead of a yes drops the guess unrun. Rules-routed commands are not asked. While a call rings none of this applies: only
answer and decline are read.


`submitText`, speech and the wake word all reach one function, so typed and spoken commands behave the
same. A reply is sent only after a `PendingAction.SendReply` the user confirmed, and `MessagesTool.reply` is
called from exactly one place in the session. The draft is discarded, never sent, when the user says no,
says something unclear twice, gives a clear new command, presses Cancel, or does not answer for 20 s.
A follow-up utterance that is only the last words of Pitcrew's own question ("send it", "read it",
"answer") is ignored, because a car speaker's tail can reach the microphone just after the question and
the bare verb would otherwise count as a yes. So a driver confirms with "yes"; "no", "cancel" and "decline" work as usual.
While a reply waits for yes or no the state stays `AwaitingConfirmation` (so the prompt and its two buttons
stay on screen) even while the microphone listens for the answer. A reply with no text ("reply") asks
"What should I say?" and takes the next utterance as the text; "cancel" or "never mind" abandons it.

## Wiring

The `app` module is the only place that knows the concrete classes:

1. `tools` provides a `Toolbox` implementation built from an Android `Context`.
2. `driving` provides the `DrivingController` (and through it the `AssistantSession`), built with
   `drivingController(context, DrivingDependencies(models, settings, tools))`. See "Driving controller".
3. `app` builds both once (a small container object held by the `Application`) and gives the UI an
   `AssistantSession` and a `ToolAvailability`.

`AppContainer` is built eagerly in `PitcrewApplication.onCreate`, so the driving controller exists before any
activity, tile or receiver runs. Tests and `@Preview`s use fakes that live in `app/src/test` or build their UI
state directly; the production path has none.

## Driving controller

`DrivingController` owns the driving session lifecycle, one per process. `session` is the live
`AssistantSession` (usable for text and debug even when not driving), `active` is true while the foreground
service, mic and wake word are running, and `startDriving()` / `stopDriving()` switch the mode.
`starting` is true from the moment a start was accepted until the session is live or the start failed (every failure path
clears it, and a minute-long watchdog does too), and a second `startDriving()` is ignored meanwhile. `callInProgress` is true
while a phone call is off hook during a session, and `endCall()` ends it through `CallTool.hangUp()`, only then; a
failure shows as `Error` on the session state. There is no voice route to it.
`startDriving()` must be called while the app is visible or from a user-initiated entry point
(notification action, tile), because Android forbids starting the microphone from the background. If it is
refused, or `RECORD_AUDIO` is missing, `session.state` becomes `Error(message, recoverable)` and `active` stays false.

```kotlin
// driving
public class DrivingDependencies(val models: ModelRepository, val settings: SettingsStore, val tools: Toolbox)
public fun drivingController(context: Context, deps: DrivingDependencies): DrivingController
public fun drivingController(context: Context): DrivingController   // after the first call; else IllegalStateException
// tools
public fun createToolbox(context: Context): Toolbox
```

**Wire it in `Application.onCreate`**, before anything else, and build each dependency once:

```kotlin
val models = createModelRepository(this)
val settings = createSettingsStore(this)
val tools = createToolbox(this)
val driving = drivingController(this, DrivingDependencies(models, settings, tools))
// AppContainer keeps them all; the UI gets driving.session and tools.availability
```

Android can start the notification actions, the Quick Settings tile and the car-connection receiver in a
fresh process with no activity, and `Application.onCreate` is the one place that always runs first. A
component that finds no controller does nothing: the service stops itself, the tile shows "unavailable". The
controller is a process singleton, so the first call wins and later calls ignore `deps`. `driving` does not
depend on `tools`: it takes the `Toolbox` it is given.

What the session shows in `crewStatus`: the listener and voice are `LOADING` while a session starts and
`LOADED` once in memory. Before a session starts, and after it stops (models unloaded), an installed model
is still `LOADED` with `detail = "Not loaded"`, so `CrewStatus.isReady` reads "ready to go" and the UI
does not show "Install your crew" for a crew that is installed. The thinker loads in the background once driving
starts, or on first use, and is `LOADED` with `detail = "Loads on first use"`, or `MISSING` with `detail = "Turned off"` when `useThinker`
is off. A missing voice falls back to the phone's own text-to-speech (`name = "Phone voice"`).

`ModelRepository` gives `driving` what it needs to load models: `modelDir(id)` returns the install
directory only when the model is fully installed (null otherwise, `IllegalArgumentException` for an
unknown id), and `defaultModel(slot)` returns the model the crew uses for a slot, or null when nothing of that slot is
installed: the user's own choice while it is installed, otherwise the best installed model (`CrewModels.DEFAULT_LISTENER`
first, then catalogue order). The slots are `LISTENER`, `THINKER`, `VOICE` and `VAD`; there is no wake slot. The wake
phrase is heard by the listener entry `CrewModels.WAKE_DETECTOR` (Moonshine base), found by id.

The wake phrase has its own small contract in `core`: `WakePhrase` (validation: 2 to 5 words, letters only, up to 20
letters each; `normalize`, `problem`, `Suggestions`), `WakeMatcher(phrase, sensitivity).match(text)` (tolerant
matching, returns the score and what followed the phrase) and `WakePhraseTester.test(phrase, sensitivity)` (one 4 s
listen for "Test it": `Heard`, `NoSpeech`, `ModelMissing` or `Failed`). `driving` provides the tester through
`wakePhraseTester(context)`.

Class names the UI needs for settings intents and onboarding checks:

| Component | Class |
|---|---|
| Notification listener | `dev.pitcrew.tools.notifications.PitcrewNotificationListener` |
| Quick Settings tile | `dev.pitcrew.driving.tile.DrivingTileService` |
| Foreground service | `dev.pitcrew.driving.service.DrivingService` (actions `START`, `TALK`, `STOP`, `END_CALL`) |
| Tile trampoline activity | `dev.pitcrew.driving.tile.DrivingTrampolineActivity` |
| Car Bluetooth receiver | `dev.pitcrew.driving.car.CarConnectionReceiver` |

### Manifest and permissions

Declared by the libraries and merged into the app; the app declares only what it adds itself.

| Permission | Declared by | Request at run time? |
|---|---|---|
| `RECORD_AUDIO` | `runtime-sherpa`, `driving` | Yes, before the first session. `startDriving()` reports an error state without it. |
| `POST_NOTIFICATIONS` | `driving` | Yes (Android 13+), or the session notification and the car prompt are hidden. The service still runs. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE` | `driving` | No |
| `BLUETOOTH_CONNECT` | `driving` | Yes (Android 12+), when the user picks car devices. Without it the receiver gets nothing. |
| `VIBRATE` | `driving` | No |
| `READ_PHONE_STATE` | `tools` | Yes, to announce calls (`Requirement.READ_PHONE_STATE`) |
| `ANSWER_PHONE_CALLS` | `tools` | Yes, to answer or decline by voice (`Requirement.ANSWER_PHONE_CALLS`) |
| `READ_CONTACTS` | `tools` | Optional: the caller's name instead of the number (`Requirement.READ_CONTACTS`) |
| Notification access | `tools` (the listener) | Not a permission: the user turns it on in system settings. Deep-link with `ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS`. Needed for messages, media control and the caller's name (`Requirement.NOTIFICATION_ACCESS`) |

Components: `DrivingService` (`foregroundServiceType="microphone"` only; `mediaPlayback` is not declared because Pitcrew plays
no media and the headset-button `MediaSession` does not need it), `DrivingTileService`,
`DrivingTrampolineActivity` (transparent, no history), `CarConnectionReceiver` (`ACL_CONNECTED` and
`ACL_DISCONNECTED`), and `PitcrewNotificationListener`.

### Entry points and what they do

| Entry | Does |
|---|---|
| App Start button | `startDriving()` while the app is visible. Asks for the microphone first if it is off and continues once allowed; disabled and "Starting…" until live (with Cancel) |
| Drive screen, End call | Replaces hold-to-talk and the quick actions while a call is up: `endCall()` |
| "Start driving mode" notification (saved car connects, `promptOnCarConnect`) | Its action starts `DrivingService` directly (a notification tap may start the microphone) |
| Quick Settings tile | Stop is direct. Start opens `DrivingTrampolineActivity`, which starts the session while visible and finishes |
| Session notification | Persistent, with Talk and Stop, the state ("Listening for 'Hey Pitcrew'") and a tap that opens the app. During a call: End call and Stop, and "On a call. Pitcrew is not listening" |
| Wake word, headset button, Talk action, app hold-to-talk, follow-up window | Start a listen. Follow-ups reopen the microphone for `followUpSeconds` after a question or a message, with no wake word |
| "Stop driving mode", Stop action, tile, car disconnect (`stopOnCarDisconnect`) | `stopDriving()`: microphone closed, wake word freed, models unloaded, car audio route cleared |

### Debug-only tools (debug builds, no effect on release)

```sh
# Fake messages: Pitcrew posts its own MessagingStyle notifications (channel "Test messages", the only one of
# Pitcrew's own that is announced), with a working inline reply that only shows "You: ..." and sends nothing.
# Name the receiver with -n (an implicit broadcast may not reach a manifest receiver), and wrap the whole remote
# command in single quotes so the device shell sees the double quotes (keep apostrophes out of the texts).
adb shell 'am broadcast -n dev.pitcrew.app/dev.pitcrew.tools.debug.FakeMessageReceiver -a dev.pitcrew.debug.FAKE_MESSAGE --es sender Rahul --es text "where are you?"'
#   more: --es texts "a|b|c" (a burst, "|" separated)  --es senders "Mum|Priya" (who wrote each, repeats)
#         --es group Family  --ei id 2  --es mode update|batch|separate  --ei gap 400  --ez append true  --ez clear true
#   the exact commands for a burst, a group, a long message and a link with emoji are in ARCHITECTURE.md ("Device check").
adb shell am start -n <package>/dev.pitcrew.driving.debug.DebugStartActivity [--es mode stop]
adb shell am broadcast -a dev.pitcrew.debug.SAY --es text "read my messages"
adb shell am broadcast -a dev.pitcrew.debug.WAKE         # as if the wake phrase was heard
adb shell am broadcast -a dev.pitcrew.debug.WAV --es path /sdcard/Android/data/<package>/files/cmd.wav   # next utterance
adb shell am broadcast -a dev.pitcrew.debug.STATUS       # logcat tag PitcrewDebug
adb shell am broadcast -a dev.pitcrew.debug.LOGPATH      # where the rotating debug log is
adb shell am broadcast -a dev.pitcrew.debug.EVAL_START --es label run1 [--ez bursts false] [--ei maxBursts 500]   # recording session
adb shell am broadcast -a dev.pitcrew.debug.EVAL_MARK --es text "script line 7"
adb shell am broadcast -a dev.pitcrew.debug.EVAL_STOP
adb shell am broadcast -a dev.pitcrew.debug.RECORDINGS_DELETE --es label run1     # or --ez all true
adb shell am broadcast -a dev.pitcrew.debug.CALL_MIC_PROBE --ez on false          # skip the 3 s microphone look when a call goes off hook
```

The recording session saves commands and (unless `--ez bursts false`) every wake burst the listener judged, with the active
phrase, in the app's own external files folder; nothing is logged or uploaded. See "Diagnostics and evaluation recordings" in
`ARCHITECTURE.md`. In `core`, `dev.pitcrew.core.wake.WakeBurstTap` is the holder the listener reports judged bursts to.

The notification listener still needs the user to grant notification access before it sees the fake message.

## Settings

`PitcrewSettings` is one immutable value holding everything the user can change. `SettingsStore` keeps
it: `settings: StateFlow<PitcrewSettings>` is the latest value (defaults on a fresh install), and
`update { it.copy(...) }` replaces it. Updates are applied one at a time to the latest value, so two
callers cannot overwrite each other. `driving` provides the implementation,
`createSettingsStore(context)`, which keeps every field in a private `SharedPreferences` file. `app`
builds it once, next to the session, and gives the same instance to the UI and to `driving`.

Ranges are checked when a `PitcrewSettings` is constructed, so an invalid value never exists: building
one with a bad number throws `IllegalArgumentException` inside `update`, which then changes nothing. The
ranges are exposed as `PitcrewSettings.SensitivityRange` (0 to 1), `SpeechRateRange` (0.7 to 1.5) and
`FollowUpRange` (0 to 30 seconds, where 0 turns the follow-up window off), so sliders need no copy of
them. Stored values that are out of range or unreadable are clamped or reset to the default on load. `wakePhrase` is
checked the same way: constructing a `PitcrewSettings` with an invalid phrase throws, and the codec tidies the spaces of a
stored phrase and falls back to "Hey Pitcrew" when the key is missing (a store from before it existed) or the text is no
longer valid. The Settings text field keeps its draft to itself and commits only a valid phrase.

`driving` reads every field and reacts to changes while a session runs, so no restart is needed. The UI
edits every field and renders the same flow. Only `driving` implements the store, and only `app` builds
it.

| Field | Default | Meaning | `driving` uses it to |
|---|---|---|---|
| `wakeWordEnabled` | `true` | Listen for the wake phrase | Run or stop the wake listener |
| `wakePhrase` | `"Hey Pitcrew"` | What wakes Pitcrew: 2 to 5 words of letters, no digits or punctuation, single spaces | Build the `WakeMatcher`; the notification text names it |
| `wakeWordSensitivity` | `0.5` | 0 to 1, higher wakes more easily | Map to the matcher threshold, 0.90 down to 0.60 (`WakeMatcher.thresholdFor`) |
| `announceMessages` | `true` | Read incoming messages aloud | Subscribe to `MessagesTool.incoming` |
| `readMessageBody` | `ALWAYS` | `ALWAYS`, `ASK_FIRST` (say the sender, ask "read it?"), `SENDER_ONLY` | Decide what an announcement says |
| `followUpSeconds` | `6` | Listen window after Pitcrew speaks, 0 to 30 | Keep the mic open without a wake word |
| `speechRate` | `1.0` | Voice speed, 0.7 to 1.5 | Set the speaking rate |
| `preferSystemVoice` | `false` | Android TTS instead of Piper | Choose the `Speaker` |
| `useThinker` | `true` | Allow the language model for fuzzy requests | Skip the `Reasoner` when false |
| `carDevices` | empty | Bluetooth devices that count as "the car" | Match connect and disconnect events |
| `promptOnCarConnect` | `true` | Post "Start driving mode" on connect | Decide whether to post the notification |
| `stopOnCarDisconnect` | `true` | End the session when the car disconnects | Decide whether to stop the session |
| `onboardingComplete` | `false` | First-run setup is finished | Nothing required. `app` uses it to choose the start screen |

`CarDevice.address` is the identity of a device and `name` is only for display. `CarDevice.useMicrophone` (default
false) says the car's Bluetooth microphone is used for commands while it is connected; it is stored apart from the
device list (`car_devices_mic`, a set of addresses), and a first-run migration turns it on for saved devices that are
real car kits (`CarKit`). `PitcrewSettings.reservedPhraseNoticeSeen` records that the Drive banner about a reserved wake
phrase was dismissed. Another assistant's hotword (`WakePhrase.reservedBy`) is refused only when chosen in Settings; a
saved one still loads. Adding a field means
adding it to `PitcrewSettings` with a default and to the settings codec in `driving`, which keeps old
installs working.

## Rules both sides keep

- `core` stays pure JVM. No `android.*` imports there.
- Flows are `StateFlow` where the UI needs the latest value, and nothing the UI collects may require
  a particular dispatcher.
- A debuggable build also mirrors `PitcrewLog` to a rotating file (2 MB x 2) in `getExternalFilesDir("debug-log")`;
  `adb shell am broadcast -a dev.pitcrew.debug.LOGPATH` prints where. A caller's number or name goes through `Redact`.
- No `PendingAction`, `Turn` or `IncomingMessage` text is written to logs in release builds. Message
  contents are private. Log sizes and timings only.
- Spoken text is short: the UI shows at most 120 characters (see `DESIGN.md`), so the session should
  produce short replies and long message bodies should be summarised or truncated when read.
