# Plan: a chess clock for Flamingo Chess (Light Phone and iOS)

The owner's request: *"a chess clock feature for both light phone and iOS. The clock should make a
sound when tapping and on iOS there should be haptic feedback."*

Phase 1 (the Light Phone) is implemented on `feature/chess-clock`; where it had to differ from the
first draft of this plan, the plan below says so ("Implemented as"). It covers the Light Phone tool (this repo,
`:tool`) and the iOS companion app (`q231950/flamingo`). The server (`q231950/neoneon`) does not
change at all.

## Scope

**The clock is a standalone feature for two people playing on a real, physical board.** It is never
combined with the digital board:

- no clock in Local / Hot Seat games,
- no clock in online (remote) games,
- no clock in the iMessage extension,

not in this plan and not as a later phase. The clock doesn't know the position or the moves. It
keeps two times, switches them when tapped, and shows who ran out of time. The players decide the
result.

## 0. Summary of decisions

| # | Decision | Choice |
|---|----------|--------|
| 1 | What the clock is | A two-sided **over-the-board chess clock**: each player has a half of the screen and taps it to end their turn, as with a physical clock. Standalone only (see Scope). |
| 2 | Server | **No neoneon change.** The clock never leaves the phone. |
| 3 | Sound | A short click on **every accepted tap**, a distinct beep at 10 s left, and a flag sound, on both platforms. A **"Clock sound"** setting (default on) turns all of them off. |
| 4 | Haptics | **iOS:** impact on every tap, a stronger pattern on flag fall, independent of the sound setting. **Light:** a separate **"Clock vibration"** setting, default **on** (it was off until the owner revised decision 3); a vibration on every tap, still subject to the LightOS haptics setting. |
| 5 | Timing | A pure model on a **monotonic clock**, with time injected in tests. The clock **stops whenever it isn't in front of the players**: as soon as the phone sleeps or the app/tool leaves the foreground, and on iOS also when the app goes `.inactive` (Control Center, Notification Center, incoming-call screen). Time never runs out unseen. |
| 6 | Resume | Coming back (including after a kill and relaunch) shows a **resume screen**: both remaining times, whose turn it is, a prominent **Continue** and a smaller **Reset**. |
| 7 | Time controls | Presets (base + Fischer increment); the last one used is remembered. No custom times or delay modes in v1. |
| 8 | Shared rules | One rule set, mirrored in Kotlin and Swift with **the same test fixtures** in both suites, the way `HotSeatGameModelTest` mirrors iOS's `HotSeatGameModelTests`. |

## 1. Grounding: what exists today

### Light Phone tool (`tool/src/main/kotlin/dev/neoneon/flamingo/`)

- Screens are `LightScreen` / `LightViewModel` pairs. Navigation is `navigateTo`, and the SDK draws the
  back button. The tool is locked to portrait (`tool/lighttool.toml`). The screen is 1080x1240 and
  monochrome.
- The home screen is `GamesListScreen`. Its bottom bar has **LOCAL** (`HotSeatScreen`) and **REMOTE**
  (`RemoteGameScreen`). The ellipsis opens `InfoScreen` ("Flamingo Chess": Archive, Settings,
  Feedback, legal), and `SettingsScreen` has Account, Board and Notifications.
- Patterns the clock reuses (it doesn't touch these features): `DataStoreHotSeatGameStore` (JSON in
  the tool's DataStore, unreadable data cleared, writes through one channel in the ViewModel),
  `HotSeatScreen`'s "Reset board?" confirmation, `BoardSettingsScreen` as a settings sub-screen,
  `LastMoveVisibilityStore` / `DataStoreNotificationsSettingStore` for stored settings.
- **Name clash:** `dev.neoneon.chesskit.Clock` already exists. It holds the half-move and full-move
  counters for the fifty-move rule. The new type must not be called `Clock` (see "Naming" below).
- **No sound or haptics** in the tool today.

### Light SDK capabilities (upstream; we don't change `sdk/`)

- **Audio:** `DefaultLightAudio(sealedActivity)` → `LightAudio.newVoice(usage, sampleRate)` →
  `LightAudioVoice.play(pcm: ShortArray)` (`sdk/client/.../audio/LightAudioVoice.kt`). It plays short
  mono 16-bit PCM through a static `AudioTrack`. A voice is monophonic, and `play()` restarts it, so a
  small pool of voices allows overlap (`examples/audio-demo/.../ToneScreen.kt` does exactly this,
  with `ToneSynthesis.kt` making a sine with a 5 ms envelope). Attached playback needs no capability in
  `lighttool.toml`; only detached playback needs one (`detached-audio`).
- **Audio limits that matter here:**
  - Each `play()` requests **transient audio focus** (`AUDIOFOCUS_GAIN_TRANSIENT`), so music playing
    in another tool pauses briefly on every tap. We can't change this from `:tool`.
  - `play()` **reports nothing**. If focus is denied or the `AudioTrack` fails, it only logs. The tool
    can't tell whether the click was heard.
  - `LightAudioUsage` offers only `Music` and `Speech` (media volume), `Alarm` (alarm volume) and
    `VoiceCall`. **None follows the ringer volume**, which decision 2 now asks for, so the clock
    doesn't use `LightAudioVoice` (see 3.1).
  - A tool can't reach `AudioManager` (`getSystemService` is blocked by the plugin's source
    checks), so it can't read the ringer mode or volume. It doesn't need to: a stream that the
    ringer governs is muted by Android itself.
  - Assets: Light's builder copies `tool/src/main/assets/**`, so a bundled WAV would work too. A
    synthesized click needs no asset and no decoder, so it's preferred.
- **Haptics:** `sealedActivity.vibrator: LightVibrator` (`sdk/ui/.../LightVibrator.kt`) with
  `click()` (45 ms), `vibrate(...)` and waveforms. The user's global LightOS haptics preference is
  exposed as `LocalHapticsEnabled` (what `LightClickable` honours). The `VIBRATE` permission is merged
  from the SDK.
- **Input:** on-screen taps only. Hardware keys are not used (decision 7).
- **Lifecycle:** `willShow`, `willHide`, `onAppPause`, `onScreenDestroy` on `SimpleLightScreen`.

### iOS (`q231950/flamingo`)

- `FlamingoChessCore` (Swift package, iOS 26 / macOS 26, Swift Testing + `swift-snapshot-testing`)
  holds all UI and logic. The companion app is in `Checkmate/FlamingoChess/`. The iMessage extension
  in `Checkmate/FlamingoChessMessagesExtension/` gets nothing from this plan.
- Patterns the clock reuses: `HotSeat/HotSeatGameStore.swift` (`UserDefaultsHotSeatGameStore`, key
  `hot-seat-game` in the App Group suite, off the `game.` prefix and out of `gameIndex`), and
  `ContentView`'s toolbar `hotSeatButton` (`person.2.fill`).
  `docs/product/features/00008-hot-seat.md` lists **"Clocks"** as out of scope for hot seat. That
  stays true: the clock is its own feature, not part of hot seat.
- `CLAUDE.md` requires **Ports and Adapters**: anything that touches a framework (audio) sits behind
  a protocol in the core and is injected at the composition root.
- **No haptics or UI sounds** in the app today. `AVAudioSession` is used only by
  `SpeechRecognitionManager`, which serializes AVAudio calls on its own queue.
- Feature specs live in `docs/product/features/NNNNN-*.md`. 00014 and 00015 are taken on open
  branches, so this would be **`00016-chess-clock.md`**.

## 2. Scope and UX

### 2.1 Time controls

- Presets as `base + increment` (Fischer). The increment is added to the mover's time when they tap:
  **1+0, 3+0, 3+2, 5+0, 5+3, 10+0, 10+5, 15+10, 30+0**. The default is 10+0, and the last preset used
  is remembered.
- Both sides get the same time. Not in v1 (maybe later): custom times, time odds, Bronstein/US delay,
  multi-stage controls.

### 2.2 Tapping

- The screen is split into two halves, one per player. The **top half is drawn rotated 180°** so the
  player across the table reads it upright. White is at the bottom by default, with a swap control
  before starting.
- **Starting:** as on a physical clock, Black starts White's clock. Before the clock has started,
  tapping either half starts the *other* side's time. The first tap plays the tap sound.
- **During play:** only the side whose time is running can tap. A tap stops their time, adds the
  increment, and starts the opponent's. **Every accepted tap plays the tap sound** (subject to the
  Clock sound setting), on iOS a haptic impact, and on Light a vibration if Clock vibration is on.
  Taps on the idle half are ignored silently, because a sound on an ignored tap would sound like a
  successful one.
- **Pause:** a pause button on the middle strip (Light: centered text button; iOS: SF Symbol
  `pause.fill`) stops the clock and shows the resume screen (2.5), the same one shown after the
  phone sleeps or the app leaves the foreground. Pausing and continuing have no tap sound.
- **Reset:** asks first, as `HotSeatScreen` does with "Reset board?", then returns both sides to the
  preset and back to the setup pane.
- **Low-time warning:** when a side's remaining time first drops to **10 s**, one short beep plays,
  distinct from the tap click. **Once per player per game**: an increment that lifts the side back
  above 10 s doesn't re-arm it. It's governed by a **"Low-time warning"** setting (default on), and
  also by the Clock sound setting and, on iOS, the Silent switch. Under 10 s the display shows tenths
  (`0:09.4`).
- **Flag fall:** when a side reaches 0 the clock stops, and that half shows "Time" (the side that
  ran out). Nothing more: the clock doesn't know the board, so it declares no winner or draw; the
  players decide. A distinct **flag sound** plays (subject to Clock sound), and on iOS
  `.sensoryFeedback(.error)`. Taps are ignored until reset.
- **Move counter:** each half shows how many times that side has tapped. It's useful over the board
  and costs nothing.

### 2.3 Display

- **Light Phone:** black and white only. The running half is **inverted** (ink background, paper
  digits) and the idle half is plain. That reads at a glance and needs no color. Digits are large and
  tabular (`m:ss`, `h:mm:ss` at 60 min or more). `LightText(monospace = true)` sets the `tnum`
  font feature, which gives tabular figures. Top bar: back, title "Clock", second line the preset ("10 + 5").
- **iOS:** the same layout in SwiftUI, with `.monospacedDigit()`. The running half takes the theme's
  tint (`Theme.appTint`) and the idle one is muted. The display updates through
  `TimelineView(.periodic(from:by:))`: 0.1 s under 10 s, otherwise 0.25 s. Accessibility: each half is
  one button labelled with the side and remaining time ("White, 4 minutes 32 seconds, running").
  The low-time warning and flag fall are announced. Dynamic Type caps the digits to fit. Strings go
  into the package's `Localizable.xcstrings`.
- **Screen awake:** while the clock is running the screen stays on, on both platforms. Paused,
  stopped or flagged, the phone sleeps normally.

### 2.4 Entry points

- **Light:** a **"Clock"** row in the Flamingo Chess ellipsis menu (`InfoScreen`, alongside Archive,
  Settings and Feedback). Not in the games list bottom bar. Like LOCAL, it's shown whatever the
  service status says, because the clock never talks to the server.
- **iOS:** a toolbar button in `ContentView` next to `hotSeatButton` (SF Symbol `timer`,
  accessibility label "Chess Clock"). It's always shown, like the hot seat button. Companion app
  only.
- **Preset picker:** a setup pane before the first tap. Light: a list of preset rows like
  `SettingsScreen`'s `SettingsRow`. iOS: a `Picker` in a sheet. It's reachable again only after reset.

### 2.5 Stopping and the resume screen

- **The principle: the clock stops whenever it isn't in front of the players.**
- **The clock stops as soon as** the phone goes to sleep, or the app/tool leaves the foreground
  (switching to another app or tool counts), or the clock screen itself is left (back button). On
  iOS it also stops when the app becomes **`.inactive`**: pulling down Control Center or
  Notification Center, or an incoming-call screen. The running side's time is charged up to that
  moment, then the clock is paused and persisted. Time can therefore never run out unseen, and
  **no notifications are needed**.
- **When the clock comes back** (foreground or `.active` again, returning to the clock screen, or a
  relaunch after the app or tool was killed) and a game was in progress, it shows the **resume screen**:
  - each player's current remaining time,
  - whose turn it is right now (the side whose time runs on Continue),
  - a prominent **Continue** button, which starts that side's time again,
  - a smaller **Reset** button (asks first, as in 2.2).
- The resume screen is the same one the Pause button leads to.
- A clock that was never started reopens on the time-control picker (setup pane); a clock with a
  flag fall reopens on the result (the flagged display) with only Reset.
- After a crash or force-quit while running, the time used on the current turn is credited back to
  that player (4.4).

## 3. Sound and haptics

### 3.1 Light Phone

- **Tap sound:** a synthesized click of about 35 ms at about 1.6 kHz with a 3 ms attack and an
  exponential decay. It's generated **once** at `audio.capabilities.sampleRate` (fallback 48000) when
  the ViewModel is created, so a tap costs one `play()`, not a synthesis.
- **Low-time beep:** one tone of about 200 ms at about 1 kHz, clearly different from the click,
  also pre-generated.
- **Flag sound:** three 150 ms beeps at about 880 Hz with 100 ms gaps, also pre-generated.
- **Playback, on the ring stream (decision 2, revised):** the **ringer volume** governs every clock
  sound. Each sound is a static `AudioTrack` of the tool's own (`android.media`, no Context needed),
  built with `AudioAttributes` usage **`USAGE_NOTIFICATION_RINGTONE`** (content type sonification),
  the usage Android maps to `STREAM_RING`. Not `USAGE_NOTIFICATION`: that maps to
  `STREAM_NOTIFICATION`, which Android may set apart from the ringer. The PCM is written into each
  track once, so a sound costs a stop, a rewind (`reloadStaticData`) and a `play()`, with
  `PERFORMANCE_MODE_LOW_LATENCY` asked for.
  - **Rotation kept, rebuilds gone:** two tracks take turns with the click, so a fast second tap
    doesn't cut the first short; the warning and the flag have a track each (four in all), so no
    track is ever rebuilt or rewritten between sounds. (With the SDK's voices, a third voice shared
    the warning and flag and rebuilt its `AudioTrack` whenever the buffer length changed.) The
    rotation is `RotatingClockSounds`, plain Kotlin and tested; `LightClockSounds` builds the tracks
    on one background thread when the ViewModel is created, plays them on that same thread in order,
    and releases them in `onCleared()`.
  - **No audio focus is requested.** A clock tick is a short sonification, mixed over whatever else
    plays, so music in another tool no longer pauses on every tap (the SDK voice's
    `AUDIOFOCUS_GAIN_TRANSIENT` did that).
  - **Ringer silent or vibrate:** Android mutes the ring stream, so the clock is silent, as it is
    at ringer volume 0. Clock vibration still applies (it's its own setting).
  - The sample rate still comes from the SDK: `audio.capabilities.sampleRate`.
- **Vibration:** a **"Clock vibration"** setting, default **on** (decision 3, revised). Every
  accepted tap calls `sealedActivity.vibrator.click()` while it's on and the user's LightOS haptics
  preference (`LocalHapticsEnabled`) is on. On by default so a tap is still felt with the ringer
  silent or on vibrate.
- **Limits:**
  1. Ringer volume 0, silent or vibrate mode, or a track that failed to build: the click is silent
     and the tool can't tell. With Clock vibration on (the default) and LightOS haptics on, the tap
     is still felt.
  2. Ringtone-usage audio is the ringer's: Do Not Disturb may mute it as it mutes calls, and Android
     may play it on the speaker as well as on connected headphones, as it does a ringtone. Both are
     the platform's policy; check them on the device.
- **Settings:** a **"Clock"** row in `SettingsScreen` leading to a `ClockSettingsScreen` (like
  `BoardSettingsScreen`) with three toggles: **Clock sound** (default on), **Low-time warning**
  (default on), **Clock vibration** (default on). Stored like `DataStoreNotificationsSettingStore`,
  with absent keys reading as the defaults.

### 3.2 iOS

- **Haptics (always on):** SwiftUI `.sensoryFeedback(.impact(weight: .medium), trigger: clock.tapCount)`
  on the clock view, and `.sensoryFeedback(.error, trigger: clock.flagCount)` on flag fall. It's
  view-level, needs no framework import in the domain, does nothing on devices without a Taptic
  Engine, and follows the system's own haptics setting, so there's no toggle of ours. Haptics play
  whatever the Clock sound setting or the Silent switch say.
- **Sounds:** bundled `clock-tap.caf`, `clock-warning.caf` and `clock-flag.caf` in
  `FlamingoChessCore/Sources/FlamingoChessCore/Resources/` (the package already processes
  `Resources`). They play through a new port:

  ```swift
  public protocol ClockSoundPlayer { func playTap(); func playLowTime(); func playFlag() }
  ```

  with adapter `SystemSoundClockSoundPlayer` (`AudioServicesCreateSystemSoundID` +
  `AudioServicesPlaySystemSound`). It has low latency, needs no `AVAudioSession` management (so it
  can't conflict with `SpeechRecognitionManager`'s session), and **respects the Silent switch**:
  on silent, only the haptic is felt (decision 2).
- The Clock sound and Low-time warning settings are applied in the domain (the model or the view's
  controller decides whether to call the port), so the adapter stays dumb and the rules are tested.
- Injected into the clock view from `ContentView` (composition root). Tests use a recording fake.
- **Settings:** a "Clock" section in `SettingsView` with **Clock sound** (default on) and
  **Low-time warning** (default on). No vibration toggle on iOS.

## 4. Data model and timing

### 4.1 Naming

- Kotlin: `GameClock` (rules), `TimeControl`, `ClockSnapshot`, all in `dev.neoneon.flamingo`,
  **not** in `dev.neoneon.chesskit`. chesskit is a port of the chess engine, and its `Clock` is the
  fifty-move counter.
- Swift: `GameClock`, `TimeControl`. Never `Clock`, which would shadow Swift's standard `Clock`
  protocol and ChessKit's position clock.

### 4.2 The model (both platforms, same rules)

```
TimeControl(baseMillis: Long, incrementMillis: Long)       // presets as constants, Codable/@Serializable

GameClock(control, timeSource: () -> Long /* monotonic ms */)
  remaining(side): Long                // computed: stored remaining minus elapsed if running
  phase: NotStarted | Running(side) | Paused(toMove: side) | Flagged(side)
  taps(side): Int
  tap(side): TapResult                 // Accepted | Ignored | Flagged — drives tap sound/haptics
  pause()                              // charges the running side up to now, then Paused(toMove)
  resume()                             // Continue: Paused(toMove) -> Running(toMove)
  reset()
  tick(): List<ClockEvent>             // called by the UI tick: LowTime(side) once per side, Flag(side)
  snapshot(): ClockSnapshot            // persistable, monotonic-free
  GameClock.restore(snapshot, ...)     // always comes back Paused (or NotStarted / Flagged)
```

- Plain Kotlin / plain Swift: no Android, no SwiftUI, no timers. **Time is injected**, so every rule
  is a JVM / `swift test` unit test, as `HotSeatGameModel` is today.
- The model never ticks by itself. While running, remaining time is computed as
  `remainingAtLastSwitch - (now - switchedAt)` on the monotonic source, so no time is lost or gained
  between display ticks, and display jank can't drift the clock.
- `tap()` and `tick()` return values are the only things that trigger sound or haptics, so "a sound
  on every accepted tap, none on ignored ones, one warning per side" is testable in the model and
  the ViewModel.
- The low-time warning is a per-side flag (`lowTimeWarned`) set the first time `remaining(side)`
  is at or below 10 s while that side runs. It's part of the snapshot, so a resume doesn't re-warn.
- A tap that arrives after the flag has (unseen) fallen returns `Flagged`, not `Accepted`. Time ran
  out before the tap.

**Details settled in phase 1** (Kotlin `GameClockTest`; iOS should match them):

- Sides are `ClockSide.White` / `ClockSide.Black` (`opponent`), serialized `"white"` / `"black"`.
- The starting tap is not a move: it adds no increment and doesn't count in `taps`. Only a tap
  that ends the running side's turn counts and gets the increment.
- Taps while paused or flagged are `Ignored`. After a flag, `tick()` reports nothing more.
- `pause()` that finds the running side at 0 flags it instead (no `Paused` with 0 left).
- `reset(control = current)` keeps `bottomSide`; `swapSides()` works only before the start.
- `restore` of a snapshot that doesn't hold together (running/paused without `toMove`, flagged
  without `flagged`) comes back `NotStarted` with the snapshot's control.
- `formatClock` rounds **down** (`599_999` → `9:59`, `10_999` → `0:10`, `9_999` → `0:09.9`,
  `0` → `0:00.0`), uses ASCII digits whatever the locale, and switches to tenths strictly below
  10 s.
- Preset labels read `"10 + 5"` (minutes, then increment seconds).

### 4.3 Monotonic time, stopping and screen-on

- **Light:** `SystemClock.elapsedRealtime()` as the time source while running. While a side runs,
  the screen asks to stay on (verify LightOS honours it). *Implemented as* Compose's
  `Modifier.keepScreenOn()` on the clock pane while a side runs: `LocalView.current` is a
  `:lint-rules` error (`LightSdkLocalView`) in tools. **`onAppPause` and `willHide` call `pause()`** and persist; that covers
  sleep (power button), leaving the tool, and navigating back. Verify on device that `onAppPause`
  fires on screen-off.
- **iOS:** `ContinuousClock` in the adapter that feeds `timeSource`.
  `UIApplication.shared.isIdleTimerDisabled = true` while running, false on pause, flag and
  disappear. On **any `scenePhase` other than `.active`**, i.e. **`.inactive`** (Control Center,
  Notification Center, incoming-call screen, and on the way to the background) **and `.background`**
  (locking the phone, switching apps), and on `onDisappear`, the view calls `pause()` and persists.
  Pausing an already paused clock is a no-op, so `.inactive` followed by `.background` is harmless.
  Returning to `.active` shows the resume screen, as on any other return. No background execution,
  no notifications.
- Because the clock is paused before the app goes away, nothing has to be credited or caught up on
  return; the resume screen just shows the paused times.

### 4.4 Persistence

- Persisted on every accepted tap, on pause/stop, on flag and on reset, as a **`ClockSnapshot`**:
  `{control, whiteRemainingMillis, blackRemainingMillis, phase, toMove, taps, lowTimeWarned,
  flagged, bottomSide}`. Monotonic readings are **not** persisted, because `elapsedRealtime` restarts
  at boot.
- **A relaunch restores to the resume screen**, with the times as they were when the clock stopped.
  If the process died without a stop callback (crash, force-kill while running), the last snapshot
  is the last tap's, so the in-flight turn's time is credited back to its player; that's the only
  case where time is lost, and it favours the player.
- Light: JSON under **`FLAMINGO_CHESS_CLOCK`** in the tool's DataStore, through a port
  `ChessClockStore` + adapter `DataStoreChessClockStore`, written through one channel like
  `HotSeatViewModel.writes`. Unreadable data is cleared, like `DataStoreHotSeatGameStore`. The last
  preset goes under **`FLAMINGO_CLOCK_PRESET`**; settings under `FLAMINGO_CLOCK_SOUND`,
  `FLAMINGO_CLOCK_LOW_TIME_WARNING`, `FLAMINGO_CLOCK_VIBRATION` (absent = default).
- iOS: `ChessClockStore` protocol + `UserDefaultsChessClockStore`, key **`chess-clock`** in the App
  Group suite. It **must not** use the `game.` prefix (`clearGamesIfMigrationNeeded` would delete it)
  or join `gameIndex`, for the same reasons `hot-seat-game` doesn't. Settings via `@AppStorage` keys
  `clock-sound` and `clock-low-time-warning`, both defaulting to true.

## 5. Per-repo changes

### 5.1 flamingo-chess-light (`:tool` only; `sdk/`, `plugin/` stay byte-identical to upstream)

New, in `tool/src/main/kotlin/dev/neoneon/flamingo/`:

| File | Contents |
|------|----------|
| `GameClock.kt` | `TimeControl`, presets, `GameClock`, `ClockSnapshot`, `TapResult`, `ClockEvent`, formatting (`formatClock(ms)` → `"4:32"`, `"0:09.4"`, `"1:00:00"`) |
| `ChessClockStore.kt` | `ChessClockStore` port, `DataStoreChessClockStore`, encode/decode like `HotSeatGame.kt` |
| `ClockSounds.kt` | `ClockSounds` port (`tap()`, `lowTime()`, `flag()`); `LightClockSounds(audio: LightAudio)` with its ring-stream tracks, rotated by `RotatingClockSounds` (*revised:* first through the SDK's voice pool); `synthesizeClick` / `synthesizeWarning` / `synthesizeFlag` as pure functions returning `ShortArray` |
| `ClockSettings.kt` | `ClockSettings(sound, lowTimeWarning, vibration)` with defaults on/on/on (*revised:* vibration was off), `ClockSettingsStore` port + DataStore adapter |
| `ClockSettingsScreen.kt` | Settings → Clock: the three toggles, drawn like the Notifications toggle row |
| `ChessClockController.kt` | *Added in implementation:* the screen's rules as plain Kotlin (panes, sounds, vibration gate, writes), so they're JVM tests; see `ChessClockViewModelTest` in 6 |
| `ChessClockScreen.kt` | `ChessClockScreen` + `ChessClockViewModel` (`LightScreen`/`LightViewModel`), panes `Setup`, `Clock`, `Resume`, `ConfirmingReset`; pause on `onAppPause`/`willHide`; vibration via `vibrator.click()` gated on the setting and `LocalHapticsEnabled`; `@Preview`s for not started, running, low time, resume, flagged |

Changed:

| File | Change |
|------|--------|
| `InfoScreen.kt` | A "Clock" row → `navigateTo { ChessClockScreen(it) }` |
| `SettingsScreen.kt` | A "Clock" row → `ClockSettingsScreen` |
| `CLAUDE.md`, `README.md` | New "Chess clock" section and rows in "The tool" table; the standalone-only scope; the ringer-volume note; README screenshot in `docs/screenshots/` |

No change to `GamesListScreen`, the hot seat, or the remote game code. No change to
`tool/lighttool.toml`: attached audio needs no capability, and `VIBRATE` is merged by the SDK.

### 5.2 flamingo (iOS)

New, in `FlamingoChessCore/FlamingoChessCore/Sources/FlamingoChessCore/Clock/`:

| File | Contents |
|------|----------|
| `GameClock.swift` | `TimeControl`, presets, `GameClock` (`@Observable`, time injected), `ClockSnapshot` (`Codable`), `TapResult`, `ClockEvent`, formatting |
| `ChessClockStore.swift` | `ChessClockStore` protocol + `UserDefaultsChessClockStore` (`chess-clock`) |
| `ClockSoundPlayer.swift` | `ClockSoundPlayer` port + `SystemSoundClockSoundPlayer` adapter |
| `ChessClockView.swift` | Two halves (top rotated 180°), setup sheet, resume screen, pause/reset, stop on `scenePhase` `.inactive` and `.background`, `.sensoryFeedback` triggers, idle-timer handling, accessibility |
| `Resources/clock-tap.caf`, `Resources/clock-warning.caf`, `Resources/clock-flag.caf` | Sounds (short, license-clean; generated, or recorded by the owner) |

Changed:

| File | Change |
|------|--------|
| `Checkmate/FlamingoChess/ContentView.swift` | `clockButton` (`timer`) beside `hotSeatButton`, `navigationDestination` to `ChessClockView(store:sounds:)`; extend the "is something pushed" check that lists `showHotSeat` |
| `Checkmate/FlamingoChess/SettingsView.swift` | "Clock" section: Clock sound, Low-time warning |
| `Resources/Localizable.xcstrings` | New strings |
| `CLAUDE.md`, `docs/product/features/00016-chess-clock.md` (new spec), `CHANGELOG.md`, release notes | Docs |

Nothing in the hot seat code, the game view, or the iMessage extension changes.

### 5.3 neoneon

**No changes.** The clock never leaves the phone.

## 6. Testing

### flamingo-chess-light

`./gradlew :tool:testDebugUnitTest` (JVM; `kotlin.test`, as the existing suite), then
`./gradlew check`.

- `GameClockTest`: fixtures shared with iOS. Black's tap starts White. Tapping the idle half is
  `Ignored`. Increment is added to the tapping side. Remaining time is exact under a fake time source.
  `pause()` charges the running side up to the pause and nothing afterwards; `resume()` restarts the
  side to move. Low-time event fires once at 10 s, once per side, not again after an increment lifts
  the side above 10 s, and not again after a snapshot round-trip. Flag at exactly 0. A tap after an
  unseen flag returns `Flagged`. Reset. Snapshot round-trip. **Restore from a running snapshot comes
  back `Paused` with the right side to move and the stored times.** Formatting edges (`0:09.9`,
  `0:10`, `59:59`, `1:00:00`).
- `ChessClockStoreTest`: JSON round-trip, unreadable data → `null` and cleared (as `HotSeatGameTest`).
- `ClockSettingsTest`: **defaults with nothing stored are sound on, low-time warning on, vibration
  on**; each toggle round-trips.
- `ClockSoundsTest`: `synthesizeClick` / `synthesizeWarning` / `synthesizeFlag` lengths at 44.1/48 kHz,
  peak within `Short` range, envelope starts and ends at about 0 (no click artifacts), warning differs
  from the click. *Added with the ring stream:* the click alternates between its two tones, the
  warning and the flag keep theirs, `release()` frees each tone once and silences the rest, and the
  attributes are the ringtone usage (not media, not notification).
- `ChessClockViewModelTest` (if the ViewModel can be built without Android, as with the hot seat;
  otherwise test through a plain `ChessClockController`; *implemented as* `ChessClockControllerTest`,
  since `viewModelScope` needs a main dispatcher and the tool has no coroutines-test dependency), with a recording `ClockSounds` and vibrator
  fake:
  - exactly one `tap()` per accepted tap, none for ignored taps, one `lowTime()` per side, one
    `flag()` at flag fall;
  - with Clock sound off, no sounds at all; with Low-time warning off, no `lowTime()`;
  - vibration only when Clock vibration is on (the default) **and** the LightOS haptics flag is on;
  - **stop on background:** `onAppPause` / `willHide` while running pauses, persists, and the
    running side's time stops decreasing under the fake clock;
  - **resume screen:** a new ViewModel built over a store holding a running-then-stopped snapshot
    opens on the `Resume` pane with both times and the side to move; Continue runs that side;
    Reset (after confirming) returns to `Setup`. A not-started snapshot opens on `Setup`, a flagged
    one on the flagged display.
- **On device (LPIII or emulator as system app, `docs/system_app`):** the click, the warning beep and
  the flag follow the **ringer volume**: audible at normal ringer volume, silent at ringer volume 0
  and with the ringer on silent or vibrate (vibration still felt then), and unaffected by the media
  volume. Latency feels immediate, also on the first tap after opening the clock. Music playing in
  another tool keeps playing under the clicks, with no pause. Note what Do Not Disturb and connected
  headphones do to the sounds. A fresh install vibrates on taps; vibration with Clock vibration
  on/off and the LightOS haptics preference on/off. Screen stays on while running. **Power button while running: the clock stops;
  waking shows the resume screen with the same times. Switching tools: same. Kill the tool: it
  relaunches to the resume screen.** Confirm `onAppPause` fires on screen-off.

### flamingo (iOS)

`cd FlamingoChessCore/FlamingoChessCore && swift test` (Swift Testing), plus the app scheme build.

- `GameClockTests`: the same fixtures as `GameClockTest`.
- `ChessClockStoreTests`: an isolated `UserDefaults(suiteName: UUID().uuidString)` per test, as
  `AppGroupStoreTests` does. The key has no `game.` prefix. Restore of a running snapshot comes back
  paused. The model tests use an `InMemoryChessClockStore`, like `InMemoryHotSeatGameStore` in
  `HotSeatGameModelTests`.
- `ClockSettingsTests`: **defaults are Clock sound on and Low-time warning on** with an empty suite.
- `ChessClockViewTests` / controller tests: a fake `ClockSoundPlayer` records calls per accepted
  tap, low-time and flag, and none with Clock sound off; an `.inactive` scene phase and a
  `.background` scene phase each pause and persist (and `.inactive` then `.background` pauses once,
  charging no extra time); returning to `.active` shows the resume screen; a store holding a stopped
  game opens on the resume screen, Continue runs the side to move, Reset returns to setup; a
  never-started store opens on the picker, a flagged one on the result with only Reset.
- `ChessClockSnapshotTests`: setup, running, low time, resume screen, flagged, at default and
  accessibility sizes (repo skill `.claude/skills/record-snapshot-tests`).
- **On device:** haptic on every tap and on flag (the Simulator has no haptics), including with the
  Silent switch on and Clock sound off. Sound with the Silent switch on (silent) and off (audible).
  Sound while music plays (it should mix, not stop the music). Idle timer on while running, off when
  paused. Lock the phone / switch apps while running: the clock stops and returns to the resume
  screen. **Pull down Control Center, pull down Notification Center, take an incoming call while
  running: the clock stops each time and the resume screen shows on return.** Kill from the app
  switcher: relaunch shows the resume screen.
- `AccessibilityAuditUITests`: add the clock screen and the resume screen.

### neoneon

Nothing to test; nothing changes.

## 7. Phases

| Phase | Repo | Deliverable |
|-------|------|-------------|
| 1 | flamingo-chess-light | `GameClock` + tests, `ChessClockScreen` (sounds, optional vibration, resume screen, stop on pause), Clock row in Flamingo Chess, Settings → Clock, persistence, docs |
| 2 | flamingo | The same on iOS with haptics, Settings section, spec `00016-chess-clock.md`, same fixtures |

Phases 1 and 2 are independent and can run in parallel once the fixture list for `GameClockTest` /
`GameClockTests` is agreed. Neither touches an existing flow beyond a new menu row / toolbar button
and new settings, so neither needs a feature flag.

## 8. Risks

- **Light audio is fire-and-forget.** Ringer volume 0, silent or vibrate mode, or a track that failed
  to build gives a silent tap with no error. Clock vibration (on by default) covers it while LightOS
  haptics are on. Mitigation: README note, and the on-device test list.
- **The ring stream is LightOS's to route.** That `USAGE_NOTIFICATION_RINGTONE` follows the ringer
  volume is Android's mapping; LightOS could in principle remap it, and Do Not Disturb or headphones
  may treat it as a ringtone (muted, or on the speaker too). Verify on the device.
- **Bypassing the SDK's audio.** The clock plays through `android.media.AudioTrack` directly, since
  the SDK has no ringer-governed usage. It passes the plugin's source checks and `:lint-rules`;
  if Light later restricts direct `AudioTrack` use, the fallback is `LightAudioUsage.Alarm` or a
  ringer usage added to the SDK.
- **Tap latency on Light.** The PCM is written into each track once, so a tap is a rewind and a
  `play()`, run off the main thread on one background thread. Measure on the device.
- **Screen-on on LightOS** may not be honoured or may be against Light's guidelines
  (`TOOL_GUIDELINES.md`). Without it the screen times out mid-game, which (by design) stops the clock
  and shows the resume screen: annoying, but never unfair. Verify early.
- **Stop detection on Light.** The stop relies on `onAppPause` / `willHide` firing on screen-off and
  tool switches. If one doesn't fire in some path, the clock would keep counting in the model while
  unseen. Verify on device; if a gap shows up, also pause from the composable's lifecycle
  (`Lifecycle.Event.ON_STOP`).
- **A crash or force-kill while running** loses the in-flight turn's time (credited back to the
  player), since the last snapshot is from the last tap. Accepted.
- **A glance at Control Center stops the iOS clock.** By design (the clock stops whenever it isn't
  in front of the players), but a player may be surprised once; the spec should say so.
- **iOS Silent switch** mutes all clock sounds; the haptic is the only feedback then. That's the
  chosen behaviour, but worth a line in the spec so it isn't reported as a bug.
- **Rule drift** between Kotlin and Swift. Mitigated by shared fixtures, as the hot seat already does.

## 9. Decisions (the owner's answers)

1. **Sound setting:** a "Clock sound" on/off setting on both platforms, default on.
2. **Silent / muted phones:** on iOS the clock sounds respect the Silent switch; the haptic still
   plays when silent. On Light the sounds follow the **ringer volume** (revised; first media
   volume), so they're silent with the ringer on silent or vibrate.
3. **Light vibration:** a separate "Clock vibration" setting on Light, default **on** (revised;
   first off). It vibrates on every tap and still honours the LightOS haptics setting. iOS haptics are unchanged:
   an impact on every tap, a stronger pattern at flag fall.
4. **Time controls:** presets 1+0, 3+0, 3+2, 5+0, 5+3, 10+0, 10+5, 15+10, 30+0. No custom times or
   delay modes in v1 (maybe later).
5. **Low-time warning:** one beep at 10 s left, once per player per game, distinct from the tap
   click. A "Low-time warning" setting, default on. It obeys the Clock sound setting and the iOS
   Silent switch.
6. **Light entry point:** a row in the Flamingo Chess ellipsis (…) menu, not a bottom-bar item.
7. **Hardware keys:** none; on-screen taps only.
8. **Screen on:** the screen stays awake while the clock is running, on both platforms; normal
   sleep when paused or finished.
9. **Backgrounding and relaunch:** the clock stops as soon as the phone sleeps or the app/tool leaves
   the foreground (switching apps counts). Time can never run out in the background, and no
   notifications are needed. Coming back, including after a kill and relaunch, shows a resume screen
   with each player's remaining time, whose turn it is, a prominent Continue and a smaller Reset.
   State is persisted so a killed app restores to that screen with the times as they were when it
   stopped.
10. **Scope:** standalone only. No clock in Local / Hot Seat games, remote games or the iMessage
    extension, now or later. The clock doesn't know the board; at flag fall it shows which side ran
    out of time and the players decide the result. No neoneon changes.
11. **iOS `.inactive`:** Control Center, Notification Center and the incoming-call screen (which put
    the app in `.inactive` without reaching `.background`) also stop the clock, exactly like
    `.background`, with the same resume screen on return. The principle: the clock stops whenever
    it isn't in front of the players.
12. **Never-started clock:** reopens on the time-control picker.
13. **Flagged clock:** reopens on the result, with only Reset.
14. **Crash or force-quit while running:** the time used on the current turn is credited back to
    that player (the last snapshot is the last tap's).

## 10. Possibly later (not v1, not a phase)

A future idea only, recorded so it isn't lost. It stays within the standalone real-board scope: it
would show the same over-the-board clock, never a digital game.

- **iOS Live Activity as the clock.** Show the clock on the Lock Screen and in the Dynamic Island
  via ActivityKit: both remaining times at a glance and whose turn it is, and maybe tapping from the
  Lock Screen through App Intents interactive buttons.
- **The tension to resolve then:** v1 stops the clock when the phone sleeps or the app leaves the
  foreground (decisions 9 and 11). A Live Activity is only meaningful if that rule is revisited, e.g.
  a running Live Activity keeps the clock going while it's visible. Otherwise it could just show the
  paused state.
- It would need a **widget extension target** in the iOS app. The Light Phone has no equivalent, so
  it would be iOS-only.
