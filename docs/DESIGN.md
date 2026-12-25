# Pitcrew design brief

Pitcrew is voice-first. The screen is a status and confirmation surface, not the main interface.
Every screen shown while driving must be readable in one glance, have one primary action and never
need scrolling.

Conventions in this document:

- **Android for Cars** values come from Google's Android for Cars and Android Auto guidelines.
  Pitcrew is phone-mounted, not a car-projected app, so they apply here by analogy: treat them as the
  bar for anything shown or tapped while driving.
- Anything marked **guideline (unverified)** was not confirmed against a primary source. Check it
  before relying on it. The list is collected under "Open items" at the end.

## 1. Driving rules

From the Android for Cars quality, UX and design-principle pages:

- Touch targets are at least **64dp**, with at least **24dp** between targets and 24dp from the
  screen edge. Use 48dp outside driving contexts.
- In-drive text is at least **24sp**. Icons and markers are at least **36x36dp**.
- Text shown while driving is **1-3 lines and 120 characters** at most.
- Common tasks take **3 taps or fewer**. A task flow must be 5 steps or fewer and should be 2-3.
- The microphone stays visible while it is open, recording stops when the user stops speaking, and
  the app asks for microphone permission before recording.
- A button responds within **2 s**. Launch and content load finish within **10 s**.
- Non-urgent notifications are suppressed during a manoeuvre.
- Never lose the user's place. Offer a resume prompt when it is safe.

From the Android Auto colour guide:

- Contrast is at least **4.5:1** for text and icons.
- Background is black in day and night. White text uses **88 / 72 / 56 %** opacity for hierarchy,
  and **96 %** for all white text in night mode.
- One accent, used sparingly. Everything else is muted.

NHTSA Visual-Manual Driver Distraction Guidelines (2013), **guideline (unverified)**: a single glance
off the road is at most **2 s**, total eyes-off-road time for a task is at most **12 s**, and tasks
that need visual-manual interaction should be done when parked.

## 2. Material 3 and Compose

- Target `androidx.compose.material3:material3:1.5.0` (stable). Later versions on Maven are alphas.
- `ButtonGroup` and `SplitButton` are stable in 1.5.0. Use them for the crew model picker.
- `LoadingIndicator` and `ContainedLoadingIndicator` are experimental and need an opt-in. Do not use
  them. Draw the voice-state orb in-house with Canvas and `animateFloatAsState` or
  `rememberInfiniteTransition`, so the app ships without opt-ins.
- `MaterialShapes`, `toShape` and `toPath` are experimental.
- `LocalMotionScheme` is deprecated in favour of `MaterialTheme.motionScheme`.
- Expressive colour scheme symbol names (`MaterialTheme.expressiveLightColorScheme`,
  `materialExpressTheme`): **guideline (unverified)**. Do not assume a `MaterialExpressiveTheme`
  composable exists. Check the 1.5.0 API surface.
- `FloatingActionButtonMenu` stability: **guideline (unverified)**.
- Wrap the app in `MaterialTheme` with a custom `ColorScheme` built from the tokens in section 8,
  because the teal accent is not part of any dynamic scheme.
- **As built.** The app resolves `material3` **1.5.0** through Compose BOM 2026.12.00 and uses stable APIs only.
  There is no `@OptIn` for an experimental API anywhere in `app/`. The screens use their own headers instead of
  `TopAppBar`, so nothing needs `ExperimentalMaterial3Api`. `ButtonGroup`, `SplitButton`, `LoadingIndicator` and
  the expressive theme are not used. The one deprecation is the value-based `Slider` overload, suppressed at a
  single call site because the `SliderState` replacement could not be confirmed as stable (see section 11).

## 3. Reference patterns

- **Android Auto and Gemini in the car.** Voice is the entry point and the mic stays visible while
  listening. Messages are read aloud, with a short confirmation before sending. Pattern to copy: read
  the sender and the first line, ask "Reply, or next?", read the dictated reply back, ask "Send it?",
  and only then send. The exact "Send it?" wording is **guideline (unverified)**.
- **Google Assistant driving mode.** A large mic control, very short spoken answers, and a screen that
  is mostly blank apart from one card.
- **Waze voice.** One "Say a command" control. Answers are spoken. Voice confirmation before anything
  destructive.
- **ChatGPT and Gemini voice mode.** An orb that moves differently per state. Listening follows mic
  amplitude, thinking is a slow breathing or rotating shimmer, speaking is a wave tied to output
  level. One shape and one colour per state, with a text label under it.
- **Siri Announce Notifications.** Reads incoming messages aloud with a per-app allow-list. Pitcrew
  mirrors this with per-app allow-lists in onboarding and settings.
- **Dicio** (https://github.com/Stypox/dicio-android, GPL-3.0). On-device by default, with Vosk models
  of about 50 MB. A good reference for model download UX and privacy copy. No listening-state orb was
  found in it.

What they share: one dominant element per state, a text label rather than colour alone, one primary
action, and speech that mirrors the visual state.

## 4. Voice state visualisation

States: Idle, Listening, Transcribing, Thinking, Speaking, Awaiting confirmation, Error. The three
non-speaking processing states may share the Thinking look with different labels.

- **Listening.** Orb radius follows mic RMS, smoothed with attack 60 ms and release 200 ms. Throttle
  to 30 fps to save battery.
- **Thinking.** No amplitude. A slow radial shimmer or arc rotation with a 1.2-1.6 s cycle. If the
  model streams tokens, show the first within 300 ms, otherwise switch to a "Thinking" label.
- **Speaking.** A waveform or pulse tied to TTS output frames. Fall back to a fixed 1.0 s sinusoid if
  output levels are not available.
- **Latency tricks.** Play an earcon within 100 ms of push-to-talk release, before transcription
  finishes. Show a partial transcript while the user speaks. Speak a short acknowledgement ("Got it")
  when a message send is queued.
- **Accessibility.** Respect `Settings.Global.ANIMATOR_DURATION_SCALE` and
  `TRANSITION_ANIMATION_SCALE`. With reduce-motion on, replace the orb animation with a static ring
  plus the text label. Give the orb a `contentDescription` and announce changes with
  `LiveRegionMode.Polite`. Haptics mirror the earcons.

## 5. Onboarding and permissions

Pitcrew needs:

- Microphone (`RECORD_AUDIO`).
- Notification listener access (Settings > Notifications > Notification access).
- Calls (`ANSWER_PHONE_CALLS`, `READ_PHONE_STATE`, and a call-screening or dialer role).
- Media control, which goes through the notification listener.
- On Android 13 and later, for sideloaded builds, unlocking restricted settings (App info > three-dot
  menu > Allow restricted settings).

**As built, the order is** Welcome, Pick your crew (starter download), Microphone, Notifications, Notification
access (with restricted-settings help), Calls and contacts, Your car, Done. Where this document and the product
brief differ, the brief wins. Every step is skippable, re-reads its state on resume and never blocks.

Pattern: **one permission per step.** Each step has a one-sentence reason, a "what you lose without
it" line and a skip option. End with a checklist and a status chip per permission (granted, skipped,
needs settings). Deep-link into each system screen where possible. For restricted settings, show a
numbered, illustrated set of steps, because the system path is hard to find.

Trust copy: "Nothing leaves your phone. Speech recognition, the model, and the voice run on this
device. No account, no analytics." Say this only if it is literally true of the shipped build, and tie
it to a Privacy screen that lists exactly which network calls exist (model download only).

## 6. Information architecture

Navigation is a **bottom bar with 4 destinations**: Drive, Crew, Benchmark, Settings. Onboarding is a
one-time full-screen flow. About and Privacy live under Settings. A bottom bar beats a drawer because
the car context needs a predictable thumb-zone target.

1. **Onboarding.** Eight steps, see section 5 for the order. Each step has a title, one sentence of reason, a
   "without it" line, a primary button and a text "Skip" ("Not now"). The restricted-settings help is part of the
   notification access step, shown to everyone, because the system gives no way to tell whether the block applies.
2. **Drive** (home). Section 7.
3. **Crew.** Three main sections, one per crew member: the listener, the thinker and the voice, under a
   "Download recommended crew" banner that shows until the recommended crew is installed. A collapsed "Support crew"
   section holds the voice detector and the wake phrase's model (Moonshine base, the same download as the listener of that
   name). Each header says who is **on duty** (the default), and each model row expands to show licence (linked),
   languages, memory and size. Download, progress, cancel, delete, set default and the RAM warning work as before.
   An Add tab explains that models come from the manifest that ships in the app and are added by pull request (loading a manifest from a URL is not supported, so there is no field for one). Error: "Download failed. Check storage, then retry."
4. **Benchmark.** Runs only when the user taps. One installed model at a time, released after each: a listener
   transcribes a bundled 6.6 s clip (real-time factor), a thinker answers a fixed prompt capped at 64 tokens
   (prefill and decode tokens per second, load time), a voice synthesises a fixed sentence twice, the second time
   timed, without playing it (real-time factor, load time). A run is refused above 40 °C
   battery temperature. Results are small JSON files per model and device, shown with the device name and date.
   Empty: "Run a benchmark to see how fast your crew is on this phone." Buttons: "Run all" and a per-model "Run".
5. **Settings.** Every `PitcrewSettings` field with helper text, grouped as Listening, Messages, Voice and
   thinking, Your car, then Permissions (status and a fix button each), Crew, and About, Privacy and Licences
   pages. "Run setup again" resets only `onboardingComplete`.
6. **About and Privacy.** Version, licences (GPL, Apache, model licences), source link, "What leaves
   your phone: nothing".

Copy tone: short, verb-first, no exclamation marks. "Say a command", "Reply sent", "Nothing leaves
your phone".

## 7. Drive screen

Portrait, one-handed, mounted. Top to bottom:

1. **Status strip**, 32dp high. Chips for listener, thinker and voice, each with the model name in
   monospace. No battery or temperature.
2. **Live transcript**, at most 3 lines, 24sp, on-surface colour, partial text at 56 % opacity. Show
   only the last 120 characters.
3. **Voice-state orb**, about 40 % of the screen height, centred, with a label beneath: "Listening",
   "Thinking", "Speaking", "Ready".
4. **Last action card**, 24dp corners, surface colour. Example: "Read message from Asha", with "Reply"
   and "Stop" buttons 64dp high.
5. **Push-to-talk control**, full width, 96dp tall, in the bottom quarter of the screen, accent teal
   fill, labelled "Hold to talk" / "Release to send". Tap-to-toggle is a setting. The whole bottom
   region is the target, not only the button.
6. **Quick actions row.** Three 64dp circular buttons, 24dp gaps: Read messages, Play/Pause, Next.
   Labels under the icons in 24sp are mandatory.
7. **Session control.** While driving, a 64dp "End drive" pill at the top right. Before driving, a full-width
   80dp "Start driving" button in the place of the push-to-talk control. Starting asks for the microphone first. From the tap
   until the session is live the button is disabled and reads "Starting…", with a progress line ("Loading the crew: 1 of 3
   ready"), the crew chips showing the real loading, and a Cancel. While a call is in progress the push-to-talk control and the
   quick actions give way to a 96dp "End call" button (error colour) under the line "You are on a call. Pitcrew does not listen
   during a call."

**As built.** The status chips are at least 64dp tall and two lines (slot, then model name in monospace), because a 32dp chip
cannot be a touch target. The warning banner's fix button is 64dp too. Tapping a chip opens Crew. The orb takes whatever height is left, so on a 411 x 890 dp
screen nothing scrolls; above font scale 1.3 the screen scrolls instead of clipping. Confirmation replaces the
transcript with the exact message and two 72dp buttons; the card's header ("Send to Rahul?") carries the question,
so the caption under the orb is a state, "Waiting for your OK", and does not repeat it. The chips keep model names to one
line with an ellipsis (a trailing "(English)" or parameter count such as "270M" is dropped), top-aligned, all the same height. The Music quick action says
"pause music" when something is playing and "play music" otherwise. Quick-action labels are 24sp and short ("Texts",
"Music", "Next"). The push-to-talk control also works by double tap for TalkBack, which toggles it.

States:

- **Empty** (no crew installed): the orb is replaced by "Install your crew to start" and a button to
  Crew.
- **Loading** (models loading into memory): orb in the Thinking style, label "Waking the crew".
- **Error:** orb turns error red, label "Could not hear you. Try again." with a Retry button. Never
  show a stack trace.

One colour change per state, big type, no scrolling. The transcript and the last action card are the
only variable-height items.

## 8. Design tokens

Dark is the default theme.

| Role | Dark | Light |
|---|---|---|
| `background` | `#0B0F12` | `#F5F8F7` |
| `surface` | `#151B1F` | `#FFFFFF` |
| `surfaceVariant` | `#1E262B` | `#E9EFEE` |
| `onBackground`, `onSurface` | `#E8EEF0` at 100 / 88 / 72 / 56 % | `#0E1416` |
| `accent` (primary) | `#2DD4BF` | `#0F766E` (about 5.2:1 on white) |
| `onAccent` | `#04110F` | `#FFFFFF` |
| `outline` | `#2E3A41` | `#C5D0CE` |

State colours:

| State | Dark | Light |
|---|---|---|
| Listening | `#2DD4BF` (accent) | `#0F766E` |
| Thinking | `#A78BFA` | `#6D28D9` |
| Speaking | `#38BDF8` | `#0369A1` |
| Error | `#F87171` | `#B91C1C` |
| Idle | outline grey | outline grey |

Every text pair must be at least 4.5:1. Check the light violet and sky against their surfaces during
implementation.

Typography:

- Body and headlines use the system sans (Roboto on most devices). Do not bundle a font in v1.
- Numbers (latencies, model sizes, counts) use `FontFamily.Monospace`. JetBrains Mono (OFL) is an
  option later.
- Scale for driving: display 40sp (Drive status), headline 32sp, title 24sp (the minimum in-drive),
  body 24sp (in-drive), label 16sp (settings only, never on Drive).

Spacing scale: 4, 8, 12, 16, 24, 32, 48, 64 dp. Touch target minimum 64dp in driving contexts, 48dp
elsewhere.

Corner radii: 8dp (chips), 16dp (cards), 24dp (action card and large surfaces), full (pills and the
push-to-talk control).

Elevation: no shadows. Use surface tone steps (`surfaceVariant`). At most one elevated surface per
screen.

Motion:

- Micro (state label fade): 150 ms, `FastOutSlowInEasing`.
- Standard (card enter and exit): 300 ms, spring with damping 0.8 and medium stiffness.
- Orb state morph: 400 ms spring, damping 0.7.
- Reduce motion: 0 ms for position moves, keep colour fades at 150 ms.

## 9. Haptics and earcons

Earcons are under 300 ms, a sine or soft click, mono-compatible, follow media volume and the "earcons
on" setting.

| Moment | Earcon | Haptic |
|---|---|---|
| Push-to-talk press | none | `CLOCK_TICK` (light) |
| Listening starts | rising two-tone, A4 then E5 | `TICK` |
| Listening ends (release) | one soft tick | none |
| Thinking | none (silence is fine, no loops) | none |
| Speaking starts | none (TTS begins) | none |
| Action confirmed (reply sent) | descending two-tone | `CLICK` |
| Error | one low tone, 200 ms | two pulses 120 ms apart, `THUD`-like |

Use `HapticFeedbackConstants` or `VibrationEffect.Composition` primitives on API 30 and later. Never
rely on sound alone: haptics and text labels carry the same state.

## 10. Accessibility checklist

- In-drive text at least 24sp, touch targets at least 64dp, 24dp spacing.
- Contrast at least 4.5:1 for text and icons, in dark and light, for every token pair.
- Every state has a text label, not colour alone.
- The orb has a `contentDescription` for its state, and changes are announced with
  `LiveRegionMode.Polite`.
- Reduce-motion is respected, with a static ring fallback.
- TalkBack reaches every control. Push-to-talk has an accessible alternative (tap-to-toggle) in
  Settings.
- Haptics and earcons mirror state changes and can be turned off.
- Night mode: white text at 96 % on black. No pure white backgrounds in the dark theme.
- At most 3 transcript lines on Drive. No scrolling to reach push-to-talk or the quick actions.
- Any screen seen while driving passes the 2 s glance and 12 s task rules (**guideline
  (unverified)**).
- Each permission is explained before its system prompt, with a skip path.

## 11. Gaps between this brief and the shipped settings

`PitcrewSettings` has no field for these items from sections 5, 6, 9 and 10, so the app does not offer them.
Adding any of them is a change to `core` and to the settings codec in `driving`:

- Earcons on or off, and haptics on or off. Haptics on the push-to-talk press and on Send and Cancel are always on.
- A per-app allow-list for announced messages.
- A tap-to-toggle mode for push-to-talk. TalkBack users get a double-tap toggle without a setting.

## Open items

- `MaterialTheme.expressiveLightColorScheme` and `materialExpressTheme` were not used. The theme is a plain custom
  `ColorScheme`, so they are no longer needed.
- Confirm the NHTSA glance and task values from the primary NHTSA document.
- Confirm the Android Auto reply-confirm wording ("Send it?") from a live Desktop Head Unit run if the
  exact wording matters.
- `FloatingActionButtonMenu` is not used.
- Check whether `SliderState` and `rememberSliderState` are stable in material3 1.5.0 and replace the deprecated
  `Slider` overload in `SettingsRows.kt`.
- Visual checks run on the JVM (`PreviewScreenshotTest`, set `PITCREW_SHOTS` to a directory). Device checks of
  haptics, TalkBack, system dialogs and the light theme on hardware are still to do.
