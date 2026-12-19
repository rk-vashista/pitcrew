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
| `dev.pitcrew.core.intent` | `Intent`, `IntentRouter`, `RouteResult`, `RouteSource`, `RouterContext` |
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
  the notification has no inline reply action.
- `MediaTool` has `play`, `pause`, `next`, `previous`, `nowPlaying`, `isPlaying`, plus
  `playFromSearch(query)` for `Intent.MediaPlayQuery`.
- `CallTool` has `ringing()`, `answer()` and `reject()`, plus a `ringingChanges` flow for announcing a
  call the moment it starts.
- `ToolAvailability.missing: StateFlow<Set<Requirement>>` lists what the user still has to grant:
  `NOTIFICATION_ACCESS`, `READ_PHONE_STATE`, `ANSWER_PHONE_CALLS`, `READ_CONTACTS`. Each `Tool` also
  declares `requires`. The permission checklist in onboarding and Settings is driven from this flow.
  Microphone permission is not here: the app asks for it before starting the session.
- A tool that cannot work (permission missing) returns an empty list or null for reads and
  `Failure(PERMISSION_MISSING, …)` for actions. The session should tell the user, once, and point to
  Settings, instead of failing silently.

## Wiring

The `app` module is the only place that knows the concrete classes:

1. `tools` provides a `Toolbox` implementation built from an Android `Context`.
2. `driving` provides an `AssistantSession` implementation built from a `Context`, the `models`
   repository, and that `Toolbox`. The exact constructor is the driving engineer's choice.
3. `app` builds both once (a small container object held by the `Application`) and gives the UI an
   `AssistantSession` and a `ToolAvailability`.

Until `driving` exists, the UI engineer writes a `FakeAssistantSession` in `app` that scripts
state changes (a timer-driven turn, a confirmation, an error) and drives every screen from it. Until
`tools` exists, the driving engineer writes fake tools in `driving/src/test`. Both fakes are
disposable and are not part of `core`.

## Driving controller

`DrivingController` owns the driving session lifecycle, one per process. `session` is the live
`AssistantSession` (usable for text and debug even when not driving), `active` is true while the foreground
service, mic and wake word are running, and `startDriving()` / `stopDriving()` switch the mode.
`startDriving()` must be called while the app is visible or from a user-initiated entry point
(notification action, tile), because Android forbids starting the microphone from the background.

`driving` provides `public fun drivingController(context: Context): DrivingController`. It is a process
singleton: the notification action, the tile and the UI all get the same instance. It builds its own
`ModelRepository`, `SettingsStore` and `Toolbox` from the app's instances through a small
`DrivingDependencies` that `driving` defines. `app` gets the controller through `AppContainer`, which
passes its own repository, store and toolbox in, and hands the UI `controller.session`.

`ModelRepository` gives `driving` what it needs to load models: `modelDir(id)` returns the install
directory only when the model is fully installed (null otherwise, `IllegalArgumentException` for an
unknown id), and `defaultModel(slot)` returns the installed default for a slot, or null.

Class names the UI needs for settings intents and onboarding checks:

| Component | Class |
|---|---|
| Notification listener | `dev.pitcrew.tools.notifications.PitcrewNotificationListener` |
| Quick Settings tile | `dev.pitcrew.driving.tile.DrivingTileService` |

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
them. Stored values that are out of range or unreadable are clamped or reset to the default on load.

`driving` reads every field and reacts to changes while a session runs, so no restart is needed. The UI
edits every field and renders the same flow. Only `driving` implements the store, and only `app` builds
it.

| Field | Default | Meaning | `driving` uses it to |
|---|---|---|---|
| `wakeWordEnabled` | `true` | Listen for "Hey Pitcrew" | Run or stop the keyword spotter |
| `wakeWordSensitivity` | `0.5` | 0 to 1, higher wakes more easily | Map to the keyword threshold |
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

`CarDevice.address` is the identity of a device and `name` is only for display. Adding a field means
adding it to `PitcrewSettings` with a default and to the settings codec in `driving`, which keeps old
installs working.

## Rules both sides keep

- `core` stays pure JVM. No `android.*` imports there.
- Flows are `StateFlow` where the UI needs the latest value, and nothing the UI collects may require
  a particular dispatcher.
- No `PendingAction`, `Turn` or `IncomingMessage` text is written to logs in release builds. Message
  contents are private. Log sizes and timings only.
- Spoken text is short: the UI shows at most 120 characters (see `DESIGN.md`), so the session should
  produce short replies and long message bodies should be summarised or truncated when read.
