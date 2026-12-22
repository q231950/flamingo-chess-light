# Plan: a chess clock for Flamingo Chess (Light Phone and iOS)

The owner's request: *"a chess clock feature for both light phone and iOS. The clock should make a
sound when tapping and on iOS there should be haptic feedback."*

This is a plan only. Nothing here is implemented yet. It covers the Light Phone tool (this repo,
`:tool`), the iOS companion app (`q231950/flamingo`), and the server (`q231950/neoneon`), which, under
the recommendation below, does not change.

## 0. Summary of decisions

| # | Decision | Recommendation |
|---|----------|----------------|
| 1 | What the clock is | A two-sided **over-the-board chess clock**: each player has a half of the screen and taps it to end their turn, as with a physical clock. Usable on its own, next to a real board (phase 1). |
| 2 | Local "Local"/"Hot Seat" games | The same clock can be attached to a local game later; completing a move counts as the tap (phase 3). |
| 3 | Online (remote) games | **No clock in v1.** Remote games are correspondence-style (push notifications, games that last days, a backend-free iMessage extension). A clock there would be a separate project that needs server-side time; it's sketched in section 6 for a later decision. |
| 4 | Server | **No neoneon change** for phases 1 to 3. |
| 5 | Sound | A short click on **every accepted tap**, on both platforms, and a separate sound when a flag falls. |
| 6 | Haptics | **iOS:** impact feedback on every tap (`.sensoryFeedback`), a stronger pattern on flag fall. **Light:** optional `vibrator.click()` only if the user's LightOS haptics setting is on; sound is the main feedback there. |
| 7 | Timing | A pure model on a **monotonic clock**, with time injected in tests. It keeps running across screen-off and backgrounding. It is persisted on every tap, and a cold relaunch restores it **paused**. |
| 8 | Time controls | Presets (base + Fischer increment); the last one used is remembered. Custom times and delay modes are out of v1. |
| 9 | Shared rules | One rule set, mirrored in Kotlin and Swift with **the same test fixtures** in both suites, the way `HotSeatGameModelTest` mirrors iOS's `HotSeatGameModelTests`. |

## 1. Grounding: what exists today

### Light Phone tool (`tool/src/main/kotlin/dev/neoneon/flamingo/`)

- Screens are `LightScreen` / `LightViewModel` pairs. Navigation is `navigateTo`, and the SDK draws the
  back button. The tool is locked to portrait (`tool/lighttool.toml`). The screen is 1080x1240 and
  monochrome.
- The home screen is `GamesListScreen`. Its bottom bar has **LOCAL** (`HotSeatScreen`) and **REMOTE**
  (`RemoteGameScreen`). The ellipsis opens `InfoScreen` ("Flamingo Chess": Archive, Settings,
  Feedback, legal), and `SettingsScreen` has Account, Board and Notifications.
- Local play is `HotSeatScreen` + `HotSeatViewModel`, with the rules in plain-Kotlin
  `HotSeatGameModel`. The game is stored as `HotSeatGame` (JSON, LAN move list) under
  `FLAMINGO_HOT_SEAT_GAME` in the tool's DataStore (`DataStoreHotSeatGameStore`). Writes go through one
  unbounded channel. Finished games move to `FLAMINGO_HOT_SEAT_ARCHIVE` (`ArchivedHotSeatGame`,
  `ArchivedOutcome` = `whiteWins | blackWins | draw`).
- Endings are `GameOutcome` (`Checkmate`, `Stalemate`, `Resigned`, `Drawn`) with `.label` for the
  top bar's second line, and `GameOutcome.archived()`.
- Remote play is `GameView` / `GameViewViewModel` over `FlamingoApi` (HTTP) and `LiveTransport` /
  `KtorLiveTransport` (WebSocket frames `{intent, player, lan, fen, n}`).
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
  - `LightAudioUsage.Music` follows **media volume**: with media volume at 0 the click is silent.
    `Alarm` follows alarm volume and is louder and more intrusive.
  - Assets: Light's builder copies `tool/src/main/assets/**`, so a bundled WAV would work too. A
    synthesized click needs no asset and no decoder, so it's preferred.
- **Haptics:** `sealedActivity.vibrator: LightVibrator` (`sdk/ui/.../LightVibrator.kt`) with
  `click()` (45 ms), `vibrate(...)` and waveforms. The user's global LightOS haptics preference is
  exposed as `LocalHapticsEnabled` (what `LightClickable` honours). The `VIBRATE` permission is merged
  from the SDK.
- **Input:** a touchscreen. `LightKeyHandler` exists for hardware keys, but which keys an LPIII sends
  to a tool is unverified (open question Q7).
- **Lifecycle:** `willShow`, `willHide`, `onAppPause`, `onScreenDestroy` on `SimpleLightScreen`.

### iOS (`q231950/flamingo`)

- `FlamingoChessCore` (Swift package, iOS 26 / macOS 26, Swift Testing + `swift-snapshot-testing`)
  holds all UI and logic. The companion app is in `Checkmate/FlamingoChess/`, and the iMessage
  extension in `Checkmate/FlamingoChessMessagesExtension/` is **backend-free**.
- Hot seat: `HotSeat/HotSeatGame.swift`, `HotSeatGameModel.swift` (`@Observable`),
  `HotSeatGameStore.swift` (`UserDefaultsHotSeatGameStore`, key `hot-seat-game` in the App Group
  suite, which must stay off the `game.` prefix and out of `gameIndex`), `HotSeatGameView.swift`. It's
  opened from `ContentView`'s toolbar (`person.2.fill`, `hotSeatButton`).
  `docs/product/features/00008-hot-seat.md` lists **"Clocks"** as explicitly out of scope for v1.
  This plan picks that up.
- `CLAUDE.md` requires **Ports and Adapters**: anything that touches a framework (audio) sits behind
  a protocol in the core and is injected at the composition root.
- **No haptics or UI sounds** in the app today. `AVAudioSession` is used only by
  `SpeechRecognitionManager`, which serializes AVAudio calls on its own queue.
- Feature specs live in `docs/product/features/NNNNN-*.md`. 00014 and 00015 are taken on open
  branches, so this would be **`00016-chess-clock.md`**.

### neoneon

- `FlamingoGame` (`Sources/App/Models/FlamingoGame.swift`): `fen`, `status`
  (`waitingForOpponent | active | checkmate | stalemate | draw | resigned`), seats, archive/delete
  flags, `createdAt`/`updatedAt`. `FlamingoMove` has `timestamp` but no clock data.
  `GameSocketController` relays `SocketAction` intents. `FlamingoMoveRecorder` sets the terminal
  statuses. Contract: `docs/flamingo-api.md`.
- Nothing about time controls exists. None of this changes under the recommendation.

## 2. Scope and UX

### 2.1 Time controls

- Presets as `base + increment` (Fischer). The increment is added to the mover's time when they tap:
  **1+0, 3+0, 3+2, 5+0, 5+3, 10+0, 10+5, 15+10, 30+0**. The default is 10+0, and the last preset used
  is remembered.
- Both sides get the same time. Out of v1: custom times, time odds, Bronstein/US delay, multi-stage
  controls (Q4).

### 2.2 Tapping (standalone clock, phases 1 and 2)

- The screen is split into two halves, one per player. The **top half is drawn rotated 180°** so the
  player across the table reads it upright. White is at the bottom by default, with a swap control
  before starting.
- **Starting:** as on a physical clock, Black starts White's clock. Before the clock has started,
  tapping either half starts the *other* side's time. The first tap plays the tap sound.
- **During play:** only the side whose time is running can tap. A tap stops their time, adds the
  increment, and starts the opponent's. **Every accepted tap plays the tap sound (and on iOS a haptic
  impact).** Taps on the idle half are ignored silently, because a sound on an ignored tap would sound
  like a successful one.
- **Pause:** a pause button on the middle strip (Light: centered text button; iOS: SF Symbol
  `pause.fill`) freezes both clocks. Resuming continues the side that was running. Pausing and
  resuming have no tap sound.
- **Reset:** asks first, as `HotSeatScreen` does with "Reset board?", then returns both sides to the
  preset.
- **Flag fall:** when a side reaches 0 the clock stops, that half shows "FLAG" / "Time" and the
  other half the winner. A distinct **flag sound** plays (and on iOS `.sensoryFeedback(.error)`).
  Taps are ignored until reset.
- **Low time:** under 10 s, display tenths (`0:09.4`). Optional low-time warning sound: open question
  Q5. Default off.
- **Move counter:** each half shows how many times that side has tapped. It's useful over the board
  and costs nothing.

### 2.3 Display

- **Light Phone:** black and white only. The running half is **inverted** (ink background, paper
  digits) and the idle half is plain. That reads at a glance and needs no color. Digits are large and
  tabular (`m:ss`, `h:mm:ss` at 60 min or more). Check whether `LightFont`/`LightText` offer tabular
  figures, or the digits will jitter. Top bar: back, title "Clock", second line the preset ("10 + 5").
- **iOS:** the same layout in SwiftUI, with `.monospacedDigit()`. The running half takes the theme's
  tint (`Theme.appTint`) and the idle one is muted. The display updates through
  `TimelineView(.periodic(from:by:))`: 0.1 s under 10 s, otherwise 0.25 s. Accessibility: each half is
  one button labelled with the side and remaining time ("White, 4 minutes 32 seconds, running").
  Flag fall is announced. Dynamic Type caps the digits to fit. Strings go into the package's
  `Localizable.xcstrings`.

### 2.4 Entry points

- **Light:** a third item **CLOCK** in the games list bottom bar (`GamesListScreen`, next to LOCAL
  and REMOTE). Like LOCAL, it shows whatever the service status says, because the clock never talks to
  the server. If three items don't fit on the bar, the fallback is a "Clock" row in `InfoScreen` (Q6).
- **iOS:** a toolbar button in `ContentView` next to `hotSeatButton` (SF Symbol `timer`,
  accessibility label "Chess Clock"). It's always shown, like the hot seat button. It's companion app
  only, not in the iMessage extension.
- **Preset picker:** a setup pane before the first tap. Light: a list of preset rows like
  `SettingsScreen`'s `SettingsRow`. iOS: a `Picker` in a sheet. It's reachable again only after reset.

### 2.5 Clock in local games (phase 3)

- When starting a Local / Hot Seat game the players may pick "No clock" (default) or a preset.
- **The move is the tap:** completing a move switches the clock. That's `HotSeatGameModel.play` or
  `completePromotion` returning `true` on Light, and `ChessBoardModel.onMoveCompleted` on iOS. The tap
  sound and haptic play then. The board's 0.8 s + 1 s turn animation runs on the *next* player's time,
  as a physical clock would (Q8).
- Flag fall ends the game with a new outcome (section 4.3). Take back restores the clock to the
  snapshot from before the undone move. Reset returns it to the preset. Pause sits in the Game actions
  pane (Light) and the More menu (iOS).

## 3. Sound and haptics

### 3.1 Light Phone

- **Tap sound:** a synthesized click of about 35 ms at about 1.6 kHz with a 3 ms attack and an
  exponential decay. It's generated **once** at `audio.capabilities.sampleRate` (fallback 48000) when
  the ViewModel is created, so a tap costs one `play()`, not a synthesis.
- **Flag sound:** three 150 ms beeps at about 880 Hz with 100 ms gaps, also pre-generated.
- **Playback:** a pool of **2 `LightAudioVoice`s** (`LightAudioUsage.Music`), rotated, so a fast
  second tap doesn't cut the first one short. The pool is created in the ViewModel from
  `DefaultLightAudio(sealedActivity)` and released in `onCleared()`, as the SDK README prescribes.
- **Limits and fallback:**
  1. Media volume 0, or focus denied (e.g. during a call): the click is silent and the tool can't
     tell. **Fallback: `sealedActivity.vibrator.click()` on every tap when the user's LightOS haptics
     preference (`LocalHapticsEnabled`) is on**, so a tap is felt even when it isn't heard. That makes
     haptics opportunistic on Light, not required (Q3).
  2. Every click briefly takes **transient audio focus**, so background music ducks or pauses per
     tap. That's an upstream SDK behaviour. Mention it in the README; don't work around it.
  3. Using `Alarm` usage instead of `Music` would make the click audible with media muted, but loud
     and governed by the alarm volume. Not recommended for taps (Q2).
- **A "Clock sound" toggle** in Settings (default on), so a quiet room can turn it off. It's stored
  like `LastMoveVisibilityStore` (Q1: whether the owner wants this toggle at all).

### 3.2 iOS

- **Haptics (required):** SwiftUI `.sensoryFeedback(.impact(weight: .medium), trigger: clock.tapCount)`
  on the clock view, and `.sensoryFeedback(.error, trigger: clock.flagCount)` on flag fall. It's
  view-level, needs no framework import in the domain, and does nothing on devices without a Taptic
  Engine. (The UIKit equivalent, `UIImpactFeedbackGenerator` with `prepare()`, is only needed if the
  trigger has to fire from outside SwiftUI. It isn't here.)
- **Tap sound (required):** a short bundled `clock-tap.caf` and `clock-flag.caf` in
  `FlamingoChessCore/Sources/FlamingoChessCore/Resources/` (the package already processes
  `Resources`). They play through a new port:

  ```swift
  public protocol ClockSoundPlayer { func playTap(); func playFlag() }
  ```

  with adapter `SystemSoundClockSoundPlayer` (`AudioServicesCreateSystemSoundID` +
  `AudioServicesPlaySystemSound`). It has low latency, needs no `AVAudioSession` management (so it
  can't conflict with `SpeechRecognitionManager`'s session), and **respects the Silent switch**. On
  silent, only the haptic is felt (Q2). If the owner wants the sound even on silent, the adapter
  switches to `AVAudioPlayer` under an `.playback` + `.mixWithOthers` session. That's a change to the
  adapter, not to the domain.
- Injected into the clock view from `ContentView` (composition root). Tests use a recording fake.
- A Settings toggle "Clock sound" in `SettingsView`, mirroring Light (Q1). Haptics follow the
  system's own haptics setting, so there's no toggle of ours.

## 4. Data model and timing

### 4.1 Naming

- Kotlin: `GameClock` (rules), `TimeControl`, `ClockState`, all in `dev.neoneon.flamingo`, **not**
  in `dev.neoneon.chesskit`. chesskit is a port of the chess engine, and its `Clock` is the
  fifty-move counter.
- Swift: `GameClock`, `TimeControl`. Never `Clock`, which would shadow Swift's standard `Clock`
  protocol and ChessKit's position clock.

### 4.2 The model (both platforms, same rules)

```
TimeControl(baseMillis: Long, incrementMillis: Long)       // presets as constants, Codable/@Serializable

GameClock(control, timeSource: () -> Long /* monotonic ms */)
  remaining(side): Long                // computed: stored remaining minus elapsed if running
  running: Side?                       // null = not started / paused / flagged
  phase: NotStarted | Running | Paused | Flagged(side)
  taps(side): Int
  tap(side): TapResult                 // Accepted | Ignored | Flagged — drives sound/haptics
  pause(); resume(); reset()
  checkFlag(): Side?                   // called by the UI tick; flag is also checked inside tap()
  snapshot(): ClockSnapshot            // persistable, monotonic-free
```

- Plain Kotlin / plain Swift: no Android, no SwiftUI, no timers. **Time is injected**, so every rule
  is a JVM / `swift test` unit test, as `HotSeatGameModel` is today.
- The model never ticks by itself. Remaining time is computed as
  `remainingAtLastSwitch - (now - switchedAt)`, so no time is lost or gained between display ticks,
  and display jank can't drift the clock.
- The `tap()` return value is the only thing that triggers sound or haptics, so "a sound on every
  accepted tap, none on ignored ones" is testable in the model and the ViewModel.
- A tap that arrives after the flag has (unseen) fallen returns `Flagged`, not `Accepted`. Time ran
  out before the tap.

### 4.3 Outcome of a flag

- **Standalone clock:** a winner by time is shown. Nothing is recorded or archived.
- **Local game (phase 3):** new `GameOutcome.TimeOut(loser: Piece.Color)` on Light ("White out of
  time"). It maps to `ArchivedOutcome.BlackWins`/`WhiteWins`, so the archive shape doesn't change. The
  iOS `HotSeatGameModel.Outcome` gets the same case.
  FIDE 6.9: if the side with time left **cannot possibly mate**, flag fall is a draw. v1 approximation:
  the opponent of the flagged side has a bare king, K+B or K+N → `Drawn`. That's a new
  `DrawReason`-like case, or a `TimeOut` with `drawn = true` (Q9).

### 4.4 Monotonic time, backgrounding and the lock screen

- **Light:** `SystemClock.elapsedRealtime()`. It's monotonic and **includes deep sleep**, so a clock
  left running while the screen is off is still correct when it comes back. While a side is running,
  the screen asks to stay on (`LocalView.current.keepScreenOn = true` from the clock composable;
  verify LightOS honours it, Q10). If the screen goes off anyway, the clock keeps running, as a real
  clock does.
- **iOS:** `ContinuousClock` (counts through sleep) in the adapter that feeds `timeSource`.
  `UIApplication.shared.isIdleTimerDisabled = true` while running (reset on pause, flag, disappear).
  A backgrounded app keeps the model's `switchedAt` and catches up on return. No background execution
  is needed.
- **Neither platform keeps a timer alive in the background.** A flag that falls while the app is in
  the background is detected on return (`checkFlag()`), and the flag sound plays then. Scheduling a
  local notification or LightOS alert for flag fall is out of scope (Q11).

### 4.5 Persistence

- Persisted on every accepted tap, on pause, and on `onAppPause` / `scenePhase == .background`, as a
  **`ClockSnapshot`**: `{control, whiteRemainingMillis, blackRemainingMillis, running, taps, flagged,
  bottomSide}`. Monotonic readings are **not** persisted, because `elapsedRealtime` restarts at boot.
- **Cold relaunch restores the clock paused**, with the remaining times as of the last snapshot (at
  worst the in-flight move's time is credited back to its player). Never silently charging a player for
  time the app wasn't running is the conservative choice (Q12).
- Light: JSON under **`FLAMINGO_CHESS_CLOCK`** in the tool's DataStore, through a port
  `ChessClockStore` + adapter `DataStoreChessClockStore`, written through one channel like
  `HotSeatViewModel.writes`. Unreadable data is cleared, like `DataStoreHotSeatGameStore`. The last
  preset goes under **`FLAMINGO_CLOCK_PRESET`**.
- iOS: `ChessClockStore` protocol + `UserDefaultsChessClockStore`, key **`chess-clock`** in the App
  Group suite. It **must not** use the `game.` prefix (`clearGamesIfMigrationNeeded` would delete it)
  or join `gameIndex`, for the same reasons `hot-seat-game` doesn't.
- Phase 3, local game: optional fields on `HotSeatGame`: `timeControl: TimeControl? = null` and
  `clockAfterMove: List<ClockSnapshot>? = null` (one per recorded move, for take-back). Optional, so
  old stored games and archives still decode: Kotlin already uses `ignoreUnknownKeys` and defaults;
  Swift needs `decodeIfPresent`.

## 5. Per-repo changes

### 5.1 flamingo-chess-light (`:tool` only; `sdk/`, `plugin/` stay byte-identical to upstream)

New, in `tool/src/main/kotlin/dev/neoneon/flamingo/`:

| File | Contents |
|------|----------|
| `GameClock.kt` | `TimeControl`, presets, `GameClock`, `ClockSnapshot`, `TapResult`, formatting (`formatClock(ms)` → `"4:32"`, `"0:09.4"`, `"1:00:00"`) |
| `ChessClockStore.kt` | `ChessClockStore` port, `DataStoreChessClockStore`, encode/decode like `HotSeatGame.kt` |
| `ClockSounds.kt` | `ClockSounds` port (`tap()`, `flag()`); `LightClockSounds(audio: LightAudio, vibrator: LightVibrator, haptics: () -> Boolean)` with the voice pool; `synthesizeClick` / `synthesizeFlag` as pure functions returning `ShortArray` |
| `ChessClockScreen.kt` | `ChessClockScreen` + `ChessClockViewModel` (`LightScreen`/`LightViewModel`), panes `Setup`, `Clock`, `ConfirmingReset`; `@Preview`s for not started, running, low time, paused, flagged |
| `ClockSoundSetting.kt` | the "Clock sound" toggle store (if Q1 = yes) |

Changed:

| File | Change |
|------|--------|
| `GamesListScreen.kt` | **CLOCK** in the `LightBottomBar` → `navigateTo { ChessClockScreen(it) }` |
| `SettingsScreen.kt` | "Clock sound" `ToggleRow` (if Q1 = yes) |
| Phase 3: `HotSeatGameModel.kt`, `HotSeatScreen.kt`, `HotSeatGame.kt`, `GameOutcome.kt`, `HotSeatArchive.kt` | Optional clock on the local game, `GameOutcome.TimeOut`, `archived()` mapping, clock strip above/below the board, pause in `ActionsPane`, time-control choice on a fresh board |
| `CLAUDE.md`, `README.md` | New "Chess clock" section and rows in "The tool" table; the transient-focus note; README screenshot in `docs/screenshots/` |

No change to `tool/lighttool.toml`: attached audio needs no capability, and `VIBRATE` is merged by the
SDK. Listing `android.permission.VIBRATE` there would only document intent (optional).

### 5.2 flamingo (iOS)

New, in `FlamingoChessCore/FlamingoChessCore/Sources/FlamingoChessCore/Clock/`:

| File | Contents |
|------|----------|
| `GameClock.swift` | `TimeControl`, presets, `GameClock` (`@Observable`, time injected), `ClockSnapshot` (`Codable`), `TapResult`, formatting |
| `ChessClockStore.swift` | `ChessClockStore` protocol + `UserDefaultsChessClockStore` (`chess-clock`) |
| `ClockSoundPlayer.swift` | `ClockSoundPlayer` port + `SystemSoundClockSoundPlayer` adapter |
| `ChessClockView.swift` | Two halves (top rotated 180°), setup sheet, pause/reset, `.sensoryFeedback` triggers, idle-timer handling, accessibility |
| `Resources/clock-tap.caf`, `Resources/clock-flag.caf` | Sounds (short, license-clean; generated, or recorded by the owner) |

Changed:

| File | Change |
|------|--------|
| `Checkmate/FlamingoChess/ContentView.swift` | `clockButton` (`timer`) beside `hotSeatButton`, `navigationDestination` to `ChessClockView(store:sounds:)`; extend the "is something pushed" check that lists `showHotSeat` |
| `Checkmate/FlamingoChess/SettingsView.swift` | "Clock sound" toggle (if Q1 = yes) |
| `Resources/Localizable.xcstrings` | New strings |
| Phase 3: `HotSeat/HotSeatGame.swift`, `HotSeatGameModel.swift`, `HotSeatGameView.swift`, `HotSeatArchive.swift`, `Game View/StatusLine.swift` | Clock on the local game, timeout outcome, clock strip, status line "White out of time" |
| `CLAUDE.md`, `docs/product/features/00016-chess-clock.md` (new spec), `CHANGELOG.md`, release notes | Docs |

### 5.3 neoneon

**No changes** for phases 1 to 3. The clock never leaves the phone.

## 6. Online games: why not now, and what it would take

The recommendation is **no clock on remote games in this feature.** Reasons, from the code:

- Remote games are effectively correspondence chess. Moves arrive by push hours apart
  (`FlamingoPush`, `PushRegistration`), the games list shows "your turn / their turn", and the
  iMessage extension is backend-free and passes the game in message URLs, so it can't keep time at
  all.
- A fair online clock must be **server-authoritative**. Neither client's clock can be trusted, and the
  Light socket carries no history and re-syncs over HTTP after a drop.

If the owner wants timed online games later (Q13), the work is a three-repo wire change:

1. **neoneon:**
   - Migration adding `time_control_base_ms`, `time_control_increment_ms` (nullable = untimed),
     `white_remaining_ms`, `black_remaining_ms`, `turn_started_at` to `flamingo_games`, and
     `clock_ms_after` to `flamingo_moves`.
   - `FlamingoMoveRecorder` charges the mover `now - turn_started_at` **by the server's own receive
     time** and adds the increment.
   - A new status `timeout` (plus the loser), detected lazily on every read/record and by a periodic
     sweep for games nobody touches.
   - `GameDTO` / `MoveDTO` / `SocketAction` carry `whiteMs`, `blackMs`, `serverTime`; the invite
     request (`InviteController.InviteRequest`) carries the time control.
   - Push copy for "ran out of time".
   - All of it documented in `docs/flamingo-api.md` with an ADR.
2. **Both clients:**
   - Show the server's times and interpolate locally between frames.
   - Compensate latency by trusting only the server.
   - Add `timeout` to `GameStatus` (Light `FlamingoModels.kt`, iOS `GameStatus`) **before** the server
     emits it. Unknown statuses read as "not completed" today, so a timed-out game would sit in
     CURRENT GAMES.
   - Pick a time control in `CreateGameScreen` / `CreateGameView`.
   - The iMessage extension stays untimed.
3. **Rollout order:** clients that understand the new fields first, then the server, then the UI.

That's at least as large as this whole plan, so it should be its own decision and plan.

## 7. Testing

### flamingo-chess-light

`./gradlew :tool:testDebugUnitTest` (JVM; `kotlin.test`, as the existing suite), then
`./gradlew check`.

- `GameClockTest`: fixtures shared with iOS. Black's tap starts White. Tapping the idle half is
  `Ignored`. Increment is added to the tapping side. Remaining time is exact under a fake time source.
  Pause and resume charge nothing while paused. Flag at exactly 0. A tap after an unseen flag returns
  `Flagged`. Reset. Snapshot round-trip. Restore comes back paused. Formatting edges (`0:09.9`,
  `0:10`, `59:59`, `1:00:00`).
- `ChessClockStoreTest`: JSON round-trip, unreadable data → `null` and cleared (as `HotSeatGameTest`).
- `ClockSoundsTest`: `synthesizeClick` / `synthesizeFlag` lengths at 44.1/48 kHz, peak within
  `Short` range, envelope starts and ends at about 0 (no click artifacts).
- `ChessClockViewModelTest` (if the ViewModel can be built without Android, as with the hot seat;
  otherwise test through a plain `ChessClockController`): a recording `ClockSounds` fake hears exactly
  one `tap()` per accepted tap, none for ignored taps, one `flag()` at flag fall.
- Phase 3: `HotSeatGameModelTest` additions (move switches clock, take-back restores snapshot,
  timeout outcome, insufficient-material draw), `HotSeatGameTest` (old JSON without clock fields still
  decodes), `GameOutcomeTest` (`TimeOut` label and archived mapping).
- **On device (LPIII or emulator as system app, `docs/system_app`):** the click is audible at normal
  media volume. Latency feels immediate. Music in another tool pauses and resumes. Haptic fallback
  with the LightOS haptics preference on and off. Screen stays on while running. Screen off for 2 min,
  then back: time is correct. Kill the tool: it comes back paused.

### flamingo (iOS)

`cd FlamingoChessCore/FlamingoChessCore && swift test` (Swift Testing), plus the app scheme build.

- `GameClockTests`: the same fixtures as `GameClockTest`.
- `ChessClockStoreTests`: an isolated `UserDefaults(suiteName: UUID().uuidString)` per test, as
  `AppGroupStoreTests` does. The key has no `game.` prefix. The model tests use an
  `InMemoryChessClockStore`, like `InMemoryHotSeatGameStore` in `HotSeatGameModelTests`.
- `ChessClockViewTests`: a fake `ClockSoundPlayer` records calls per accepted tap and flag.
- `ChessClockSnapshotTests`: not started, running, low time, paused, flagged, at default and
  accessibility sizes (repo skill `.claude/skills/record-snapshot-tests`).
- Phase 3: `HotSeatGameModelTests`, `HotSeatGameSnapshotTests`, `StatusLineTests`.
- **On device:** haptic on every tap and on flag (the Simulator has no haptics). Sound with the
  Silent switch on and off. Sound while music plays (it should mix, not stop the music). Idle timer.
  Background/foreground.
- `AccessibilityAuditUITests`: add the clock screen.

### neoneon

Nothing to test for phases 1 to 3. The section 6 work would use `swift test` (SQLite) in
`Tests/AppTests`: `FlamingoMoveRecorderTests`, `GameSocketControllerTests`, and a new timeout sweep
test.

## 8. Phases

| Phase | Repo(s) | Deliverable | Depends on |
|-------|---------|-------------|------------|
| 1 | flamingo-chess-light | `GameClock` + tests, `ChessClockScreen` (sound, haptic fallback), CLOCK entry, persistence, docs | Q1–Q3, Q6 |
| 2 | flamingo | Same on iOS with haptics; spec `00016-chess-clock.md`; same fixtures | Phase 1's fixtures (or done in parallel against one agreed fixture list) |
| 3 | both | Clock attached to Local / Hot Seat games, timeout outcome, archive mapping | Phases 1–2, Q8, Q9 |
| 4 (optional, separate plan) | all three | Timed online games, server-authoritative | Q13 |

Phases 1 and 2 can run in parallel once the fixture list in `GameClockTest` is agreed. Each phase
ships behind no flag: the clock is a new screen and touches no existing flow until phase 3.

## 9. Risks

- **Light audio is fire-and-forget.** Media volume 0 or denied focus gives a silent tap with no
  error. The haptic fallback covers it only when the user's haptics preference is on. Mitigation:
  README/Feedback note, and the on-device test list.
- **Transient focus per tap** interrupts music on the Light. It's upstream SDK behaviour; we can only
  document it.
- **Tap latency on Light.** `LightAudioVoice.play` does a blocking `AudioTrack.write`, so call it off
  the main thread (`Dispatchers.Default`) and keep the PCM tiny. Measure on the device.
- **Screen-on on LightOS** may not be honoured or may be against Light's guidelines
  (`TOOL_GUIDELINES.md`). Without it the screen dims mid-game. Verify early.
- **Three items in the Light bottom bar** may not fit; the fallback entry point is ready (Q6).
- **iOS Silent switch:** by default the tap sound is muted on silent, which the owner may not expect
  (Q2).
- **Rule drift** between Kotlin and Swift. Mitigated by shared fixtures, as the hot seat already does.
- **Phase 3 complexity:** take-back with clocks, and promotion picking time (the picker runs on the
  mover's time, which is correct but worth a test).

## 10. Open questions for the owner

1. **Sound toggle:** should there be a "Clock sound" setting (default on) on both platforms, or is the
   sound always on?
2. **Silent / muted phones:** on iOS, should the tap sound obey the Silent switch (recommended; the
   haptic still plays) or play anyway? On Light, media volume (recommended) or alarm volume?
3. **Light haptics:** is a vibration on Light wanted too (recommended: only as a fallback, honouring
   the LightOS haptics setting), or sound only?
4. **Time controls:** are the presets (1+0 … 30+0) right? Is a custom time, or delay (US/Bronstein),
   needed in v1?
5. **Low-time warning:** a beep at 10 s left, or nothing?
6. **Light entry point:** CLOCK as a third bottom-bar item next to LOCAL / REMOTE, or a row under
   Flamingo Chess (the ellipsis menu)?
7. **Light hardware keys:** should a physical key on the LPIII also tap the clock, if LightOS forwards
   one to tools?
8. **Local games:** should the clock pause during the board's 1.8 s turn animation, or run (like a
   real clock, recommended)?
9. **Flag with insufficient material:** apply the FIDE draw rule (recommended, simple approximation),
   or is flag fall always a loss?
10. **Screen on:** OK to keep the screen awake while a clock runs (both platforms)?
11. **Flag in background:** is detecting a flag only when the app comes back enough, or should a
    notification fire at flag fall?
12. **Relaunch:** is restoring a killed clock as paused (crediting the in-flight move back) right?
13. **Online:** do you want timed online games at some point? If yes, it gets its own plan along the
    lines of section 6, with neoneon first.
