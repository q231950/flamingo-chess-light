# CLAUDE.md

This is a fork of Light Phone's `light-sdk` scaffolding. Everything upstream (`sdk/*`,
`plugin`, `lint-rules`, `builder`, `examples`) is **theirs** — the work that happens here
is in the one module we own:

| Module | Ours? | Contents |
|--------|-------|----------|
| `:tool` | yes | The Flamingo Chess Light Phone III tool, package `dev.neoneon.flamingo`, plus the chess engine in `dev.neoneon.chesskit` (board, legality, FEN/SAN/LAN/PGN parsers — see `docs/chesskit.md`) |
| `:sdk:*`, `:plugin`, `:lint-rules`, `:builder` | no | Upstream scaffolding; keep byte-identical to `light/main` |

Users see the tool as `Flamingo Chess` — its launcher `label` in `tool/lighttool.toml`, renamed
from `Chess` because that title was already taken. `README.md` is the tool's own page, not
upstream's SDK readme; its screenshots live in `docs/screenshots/`.

The tool is locked to portrait: `orientation = "portrait"` in `tool/lighttool.toml` (the only
value upstream's plugin accepts) makes the generated manifest set
`android:screenOrientation="portrait"` on the activity, so the screen never rotates. That is
unrelated to the board-turning `orientation` in `HotSeatGameModel` (see Hot seat below).

Flamingo Chess spans three repositories, and a change to the wire contract is a
three-repo change:

| Repo | What lives there |
|------|------------------|
| `q231950/light-sdk` (this one) | The Light Phone III tool and its chess engine |
| `q231950/neoneon` | The Vapor backend at `https://neoneon.dev` — `docs/flamingo-api.md` is the contract |
| `q231950/flamingo` | iOS: iMessage extension, companion app, `FlamingoChessCore` |

## Git

Use [Conventional Commits](https://www.conventionalcommits.org/). Work in this repo is
scoped `(tool)` — e.g. `feat(tool): highlight the king in check`.

## Build and test

```bash
./gradlew check          # every module must compile and every test must pass
./gradlew :tool:test     # tool unit tests only (engine tests included)
./gradlew :tool:testDebugUnitTest --tests 'dev.neoneon.chesskit.*' # engine tests (incl. perft)
./gradlew :tool:assembleDebug
```

### What Light's builder sees

A submission is built by Light's `builder/`, which copies **only** `tool/build.gradle.kts`,
`tool/lighttool.toml` and `tool/src/main/{kotlin,java,res,assets}/**` into a clean copy of
upstream `light-sdk` and builds `--offline` against a Gradle cache warmed by upstream's own
`:tool`. Our `settings.gradle.kts`, version catalog, plugin edits and any extra modules are
thrown away. So:

- Never make the tool depend on another module, a catalog entry, or a plugin change of ours.
  A new library must already be in upstream's catalog *and* reachable from `:sdk:client`, or
  Light has to add it first.
- `git diff light/main --stat -- . ':!tool' ':!docs' ':!CLAUDE.md' ':!README.md'` should stay
  empty. When merging `light/main`, keep our `README.md`.
- `serverPackage` is committed as `com.lightos`; flip it to `com.thelightphone.sdk.emulator`
  locally for the emulator (building with `-DlightSdk.allowAltServerPackage=true`, or the
  plugin fails the build), and don't commit that.
- The Ktor WebSockets plugin ships in `ktor-client-core`; `ktor-client-websockets` is an empty
  stub and must not come back.

`compileSdk 36`, `minSdk 34`, JVM target 17 (set in the root `build.gradle.kts`).
Debug and release both sign with the shared `lightsdk-dev` keystore.

Test on a real Light Phone III, or on an Android emulator running the LightOS emulator app
as a system app (see `docs/system_app`) — push notifications and special permissions only
work there. An LPIII-ish AVD is 1080×1240, 3.92", API 34, no Play Services.

## Platform constraints

LightOS deliberately restricts which Android APIs and third-party libraries a tool may
use, and `:lint-rules` enforces part of that (`RestrictedApi` is an error in `:tool`).
Kotlin + Compose + Coroutines + MVVM only. Before reaching for a library, check that it is
allowed — the safe set is what `:sdk:client` already exposes plus what `tool/build.gradle.kts`
already declares (Room/KSP, lifecycle-viewmodel-compose). Ktor — WebSockets included — comes
through `:sdk:client`.

LightOS has no system navigation. Move between screens with `navigateTo` from `LightScreen`;
the SDK supplies the back button. Screens come in `LightScreen` / `LightViewModel` pairs.

## The tool

`tool/src/main/kotlin/dev/neoneon/flamingo/`

| File | Responsibility |
|------|----------------|
| `ToolEntryPoint` | `@EntryPoint` — keeps the push endpoint registered with neoneon, and turns pushes into notifications — see Push notifications below |
| `FlamingoPush` | The push body, `shouldNotify` (skip the game on screen), `shouldPost` (and only while notifications are on), `OpenGame`, `ToolContext`, `PostedNotification` |
| `NotificationsToggle` / `NotificationsSettingStore` (port) / `DataStoreNotificationsSettingStore` (adapter) | Settings → Notifications: off by default, the permission asked only on turning it on, the text under the toggle (`NotificationsSetting.kt`) |
| `PushRegistrar` / `PushDeviceApi` (port) / `PushRegistrationStore` (port) / `DataStorePushRegistrationStore` (adapter) | Registering, swapping and dropping the UnifiedPush endpoint on the server (`PushRegistration.kt`) |
| `GamesListScreen` / `GameListRow` / `GamesListSections` | The tool's home: the player's games, split into CURRENT GAMES and PAST GAMES (see Games list below), and what their status means |
| `ListSections` | `SectionHeading` / `SectionNote`, shared by the Games list and the archive |
| `RemoteGameScreen` / `CreateGameScreen` / `JoinByPhraseScreen` / `LightCodeInput` | REMOTE in the Games bottom bar: invite-code create and join, OTP-style per-letter entry |
| `SharePhrase` | Sharing the invite code from inside a game |
| `GameView` / `ChessBoard` | The board, its ViewModel, and rendering (a newspaper diagram — hatched dark squares on newsprint, iOS's piece set (see The pieces) — check highlight, last move framed (dashed from, solid to), selection framed in ink, targets dotted in light grey) |
| `GameActions` / `GameOutcome` | Draw offer/answer/decline, resign, the delete confirmation's text, and how a game ended |
| `Rematch` / `RematchOfferScreen` | Rematch offers on finished remote games: `Rematch` (the wire DTO), the action-pane table (`pickRematchAction`), the label, stale-read merging (`newerRematch`), error messages; the accept / dismiss screen — see Rematch below |
| `GamePanes` | Promotion picker, action row and centered message, shared by `GameView` and `HotSeatScreen` |
| `HotSeatScreen` / `HotSeatGameModel` | "Local": two players on one phone, offline — see Hot seat below |
| `HotSeatGame` / `HotSeatGameStore` (port) / `DataStoreHotSeatGameStore` (adapter) | The one stored hot seat game |
| `HotSeatArchive` / `HotSeatArchiveStore` (port) / `DataStoreHotSeatArchiveStore` (adapter) | Finished hot seat games saved to the archive |
| `ArchiveScreen` / `ArchiveState` / `HotSeatReplayScreen` | The archive, reached from Flamingo Chess — see Archive below — and an archived local game's replay |
| `ReplayLog` | Move history, numbered by half-move to match the backend |
| `FlamingoApi` / `FlamingoModels` | Ktor HTTP client against `https://neoneon.dev/flamingo` |
| `LiveTransport` (port) / `KtorLiveTransport` (adapter) | The live WebSocket |
| `PlayerIdentity` | One player ID per installation, in DataStore, plus its server registration and cached display name |
| `PlayerKeyStore` / `SignedRequestPayload` | The AndroidKeyStore signing key, and the canonical payload every signed request agrees on |
| `AccountScreen` | This install's display name — view and rename, reached from Flamingo Chess → Settings |
| `SettingsScreen` | Settings, reached from Flamingo Chess: Account (`ACCOUNT_SETTINGS_DETAIL` under it), Board (with `BOARD_SETTINGS_DETAIL` under it, so the row reads as a way in), Clock (`CLOCK_SETTINGS_DETAIL`), and the Notifications toggle (`LightIcons.TOGGLE_STATE_ON` / `TOGGLE_STATE_OFF`, drawn like LightOS's own toggle rows) |
| `BoardSettingsScreen` / `LastMoveVisibility` | Settings → Board: last-move marking (`Hidden` / `Latest` / `OpponentOnly`) |
| `InfoScreen` | Titled "Flamingo Chess" (it was Info), behind the ellipsis in the Games top bar: Clock, Archive, Settings, Feedback, and the legal docs |
| `ChessClockScreen` / `ChessClockController` / `GameClock` | Flamingo Chess → Clock: the standalone over-the-board chess clock — see Chess clock below |
| `ChessClockStore` (port) / `DataStoreChessClockStore` (adapter) | The one stored clock (`FLAMINGO_CHESS_CLOCK`) and the last preset used (`FLAMINGO_CLOCK_PRESET`) |
| `ClockSounds` (port) / `LightClockSounds` (adapter) | The clock's click, low-time beep and flag sound, synthesized PCM on ring-stream `AudioTrack`s (ringer volume), rotated by `RotatingClockSounds` |
| `ClockSettingsScreen` / `ClockSettings` / `ClockSettingsStore` (port) / `DataStoreClockSettingsStore` (adapter) | Settings → Clock: Clock sound (on), Low-time warning (on), Clock vibration (on) |
| `FeedbackScreen` / `Feedback` | Flamingo Chess → Feedback: a short description of Flamingo Chess (in a scroll view) and plain, non-interactive text inviting feedback, suggestions or questions by email to flamingo@neoneon.dev (no `mailto:` link; the Light Phone has no mailto support), then a plain-text note (`Feedback.TIP`) asking people to consider a tip if the tool sparks joy or solves a problem, pointing to the Ko-fi link (flamingochess) on the Flamingo Chess page in the Light Phone tools library (no URL; the Light Phone cannot open links and has no in-app purchases). Text lives in `Feedback`, which `FeedbackTest` pins |

Keep the transport behind the `LiveTransport` port — `KtorLiveTransport` is the only thing
that should know about Ktor websockets. The iOS side mirrors this split
(`LiveTransport` / `URLSessionLiveTransport`), so the two clients stay comparable.

## Games list

The live list (`GET /flamingo/games?archived=false`) holds running and finished games alike;
`GamesListScreen` splits it locally, as iOS's `ContentView` does: **CURRENT GAMES** first, then
**PAST GAMES**, on one scroll (`GamesListSections.kt`).

- **The rule is `Game.isCompleted`**, mirroring iOS's `GameStatus.isCompleted`: completed ⇔ the
  server's `status` is exactly `checkmate`, `stalemate`, `draw` or `resigned` — the statuses a seat
  may archive. `waitingForOpponent`, `active`, a wrong-case or an unknown status are current.
  Repetition / fifty-move / too-few-pieces draws stay `active` on the server, so they stay current
  here and on iOS.
- Each section keeps the server's `updatedAt`-descending order. Both sections show once there is a
  game, an empty one with its note; no games at all is still `EmptyGamesNote`.
- The words are iOS's; the headings' casing is the Light platform's (upper-case small labels, like
  the archive's REMOTE GAMES). The SDK has no section component for tools, so `SectionHeading` /
  `SectionNote` (`ListSections.kt`) are ours.
- Not ported from iOS: re-reading the list on a push, opening a past game as a replay (every game
  opens `GameView`), the seat-relative "You won" / "You lost" (rows keep `statusLabel`), swipe
  actions and pull to refresh.

## Rematch

From a finished remote game either player can offer a rematch, colours switched; the opponent has
24 hours to accept, and accepting creates a new game, active from the start position. The server
side is neoneon's `docs/rematch-plan.md` and `docs/flamingo-api.md` ("Rematch", "Rematch pushes",
"Live socket → Rematch frames"), its phases 1–3; this is the plan's "Changes needed in the apps →
Light Phone".

- **State lives on the game:** `Game.rematch` (`Rematch`, the server's `RematchDTO`) and
  `Game.rematchOfGameID`, both optional so older servers decode, plus `gameOrigin` (iMessage games
  can't be rematched). An `offered` whose `expiresAt` has passed reads as expired
  (`Rematch.effectiveStatus`).
- **The actions pane** (`GameView` → `RematchRows`, first in the pane) follows the contract's table
  through `pickRematchAction`: **Rematch**; **Rematch Offered** (greyed) + **Withdraw Rematch**;
  **Accept rematch**; **Go to rematch**. Greyed "Rematch" while the game is on or can't be
  rematched. Finished means the server's finished (`isRecordedByServer`), as for archiving.
- **Three signed calls** (`FlamingoApi.offerRematch` / `acceptRematch` / `withdrawRematch`), empty
  body, signed like delete; `RematchResult` (game, rematchGame). A refusal is a `RematchRefusal`
  with the server's `code`, turned into a short message by `rematchErrorMessage(status, code,
  call)` — `no_open_offer` reads differently for an accept (the offer was withdrawn) and a
  withdraw (none open; the screen re-reads, so an accepted one shows Go to rematch).
  `offer_changed` and a 409 without a code (reused nonce) are retried once, after a re-read and
  with a fresh nonce (`retryingOnceIfChanged`). `GameViewViewModel.RematchUpdate` tracks one call
  at a time.
- **The words are fixed for every client:** **Rematch Offered** (`REMATCH_OFFERED_LABEL`) and
  **Withdraw Rematch** (`WITHDRAW_REMATCH_LABEL`), casing included.
- **Take the state from responses and frames, never a re-fetch:** `GET /flamingo/games/:id` is
  cached for 5 s. Every read goes through `newerRematch`, which keeps whichever view changed last.
- **A new game opens in the old one's place.** `GameView`'s result is a `NewGameDestination`:
  "Go to rematch", or an accept (or an offer that met the opponent's) handing back `rematchGame`,
  goes back to the list it came from (games list or archive), which opens it, so back from the
  rematch lands on the list.
- **Finished games stay connected.** The rematch frames come on the finished game's socket, so
  `GameView.connect` no longer skips finished games. Returning to the foreground or a dropped
  socket on a finished game re-reads only the rematch state (`refreshRematch`), so the replay
  position survives.
- **Frames** (`rematchOffer | rematchAccept | rematchWithdrawn | rematchExpired`, with the whole
  `rematch`) are sent to the actor's own connection too: they replace the state, and only the
  *opponent's* offer raises `Notifications.RematchPrompt` (DISMISS / ACCEPT) and only their accept
  raises `Notifications.RematchAccepted` (LATER / PLAY). Our own echo just updates the state.
- **Dismiss is client-only**: it closes the prompt or screen, nothing is sent or stored, and the
  prompt comes back every time the game is opened while the offer is open.
- **The "Rematch Offered" label** (`GameListRow`, so the games list and the archive) shows for
  both players while the offer is open, at full contrast under the greyed status line. The server
  bumps `updatedAt` on an offer, so the game tops its section (PAST GAMES; sections still follow
  `isCompleted`). Nothing is archived or unarchived.
- **Pushes:** `rematchOffer`, `rematchAccept` and `rematchExpired` notify like the other kinds
  (`rematchAccept` is skipped while the game it rematches is on screen). `rematchWithdrawn` posts
  nothing and cancels the notification only if it is that game's offer
  (`shouldCancelOnWithdrawal`). A tap on a Light notification can't open anything of ours, so the
  stand-in for "tapping the offer opens the accept / dismiss screen" is: when the games list shows
  while the notification is an open rematch offer (`PostedNotification.rematchOffer`), it opens
  `RematchOfferScreen`, built from the push alone (name, colour, deadline), so it works for an
  archived or unloaded game. Accept opens the new game; Dismiss returns to the list.

## The pieces

The board draws iOS's newspaper piece set, not font glyphs: `tool/src/main/res/drawable/`
`piece_<color><kind>.xml` (`piece_wk` … `piece_bp`, iOS's asset names) and, under a piece on a
hatched square, `piece_halo_<kind>.xml`, its silhouette grown in paper so the hatching stops short
of the outline. `NewspaperPiece` in `ChessBoard` draws both, 83% of the square
(`PIECE_SQUARE_SHARE`), the halo the same size as its piece so they line up. That's smaller than
iOS's 92% on purpose: the owner chose it looking at the board on the Light's screen. The promotion
picker shows the same pieces, at the same share, on a newsprint square.

- **They are generated, by flamingo's `scripts/generate_chess_pieces.py`** — edit that, never the
  XML. The copy here is committed, so nothing builds against a flamingo checkout (and Light's
  builder only sees `tool/src/main/res` anyway). To refresh, from a flamingo checkout next to this
  one: `scripts/generate_chess_pieces.py --android ../flamingo-chess-light/tool/src/main/res/drawable`,
  then commit here. It replaces every `piece_*.xml` and touches nothing else.
- What the Light draws differently from iOS is the script's `light` profile: hatching coarser and
  heavier (iOS's would turn grey on 120 px squares), and the board's `NEWSPRINT_PAPER` as paper.
  Changing `NEWSPRINT_PAPER` means changing the profile and regenerating —
  `NewspaperPieceTest` fails until the drawables use only `NEWSPRINT_INK` / `NEWSPRINT_PAPER`.

## Hot seat

Two people, one phone — `LOCAL` in the Games bottom bar, titled "Local" on screen. Ported from iOS
(`flamingo`'s `docs/product/features/00008-hot-seat.md`), keeping its `HotSeat*` names.

- **Local only and single.** No server, no `FlamingoApi`, no `GameViewViewModel`. `LOCAL` is
  shown whatever the service status says. There is at most one hot seat game.
- Stored as JSON under **`FLAMINGO_HOT_SEAT_GAME`** in the tool's DataStore. Nothing is written
  until the first move; unreadable data is cleared. Writes go through one channel in
  `HotSeatViewModel`, so they land in order. It is unbounded, not conflated: a conflated one would
  let the next game's first move swallow a pending archive write.
- Stored as the **move list (LAN), not a FEN**: replaying through one chesskit `Board` keeps its
  repetition counts, so threefold repetition survives a relaunch or a take-back. A stored list
  that stops being legal is cut at the last legal move and saved back.
- chesskit's `Board.move` **doesn't check whose turn it is** — `HotSeatGameModel` does.
- `HotSeatGameModel` is plain Kotlin and holds the rules; take-back and reset rebuild the board
  by replay. BACK on the promotion picker puts the pawn back (nothing was recorded for it).
- **Turning the board is the screen's job**: the model's `orientation` trails the side to move
  (`needsTurn`). 0.8 s after a move the board fades out (0.5 s), `turnToSideToMove()` flips it
  while invisible, and it fades back in (0.5 s). Taps and the actions button wait for it.
- **Save to archive** (first in Game actions, finished games only, asks first) moves the game into
  the archive — JSON list under **`FLAMINGO_HOT_SEAT_ARCHIVE`**, newest first — and starts the
  board over as Reset does. Moved, not copied: a take-back on an archived game would leave two
  versions of it. The outcome is stored as iOS stores it (`whiteWins` / `blackWins` / `draw`), so
  the list never replays a game. Mirrors iOS's `docs/product/features/00009-hot-seat-archive.md`.

## Chess clock

**Flamingo Chess → Clock** (`ChessClockScreen`): a two-sided clock for two people playing on a
real board. Planned in `docs/chess-clock-plan.md`, whose Decisions section is the owner's; iOS
mirrors it (`flamingo`'s `GameClock`, same fixtures as `GameClockTest`).

- **Standalone only, for good.** It never touches the board, local or remote games, or the
  server, and doesn't know the position: at a flag it says which side ran out (`TIME`) and the
  players decide the result. Like LOCAL, it's offered whatever the service status says.
- **`GameClock` holds the rules**, plain Kotlin with the time injected (`SystemClock.elapsedRealtime`
  in the app). It never ticks by itself: a running side's time is computed from the monotonic
  source, so display ticks can't drift it. Black's tap starts White; only the running side's tap
  counts; Fischer increment on each turn-ending tap. Not called `Clock` — chesskit's `Clock` is the
  fifty-move counter.
- **`ChessClockController` holds the screen's rules** (panes Setup / Clock / Resume /
  ConfirmingReset, sounds, vibration, writes), so they're JVM tests; `ChessClockViewModel` adds
  the DataStore, the audio, the vibrator and a 100 ms display tick (50 ms below 10 s) that runs
  only while the clock does.
- **Sound only from results:** the click for `TapResult.Accepted` (none for `Ignored` — a sound on
  an ignored tap would read as a turn ended), the low-time beep for `ClockEvent.LowTime` (once per
  side per game, kept in the snapshot), the flag sound once.
- **The sounds follow the ringer volume**, not media: each is a static `AudioTrack` of our own with
  `AudioAttributes.USAGE_NOTIFICATION_RINGTONE` (→ `STREAM_RING`; `USAGE_NOTIFICATION` would follow
  the notification volume), PCM written once, replayed by rewind + `play()`. Silent at ringer
  volume 0 and with the ringer on silent or vibrate — Android mutes the stream; the tool can't
  read the ringer anyway (`getSystemService` is blocked). Not the SDK's `LightAudioVoice`: its
  usages are media, speech, alarm and voice call, and each `play()` takes transient audio focus,
  which paused music in another tool on every tap. **No audio focus is requested**, so music keeps
  playing under the clicks. Two tracks rotate for the click, the beep and the flag have one each,
  so nothing is rebuilt between sounds (`RotatingClockSounds`, tested). They're built and played
  on one background thread, in order, so a very early tap waits for the build instead of being
  lost.
- **Vibration** (`sealedActivity.vibrator.click()`) on accepted taps while Clock vibration is on
  (the default, `FLAMINGO_CLOCK_VIBRATION` absent = on) *and* `LocalHapticsEnabled` (the LightOS
  haptics setting).
- **The clock stops whenever it isn't in front of the players**: `onAppPause` (sleep, another
  tool) and `onScreenHide` (leaving the screen) pause and store it, and it comes back on the
  resume pane (both times, side to move, CONTINUE, a smaller Reset). Never started → the picker;
  flagged → the result, with only RESET.
- **Stored** as JSON under **`FLAMINGO_CHESS_CLOCK`** on every accepted tap, stop, flag, reset and
  setup choice, through one writer that lives outside `viewModelScope` (the stop write on leaving
  the screen is sent just before the ViewModel is cleared). No monotonic readings are stored;
  `GameClock.restore` always comes back paused, so a crash mid-turn credits that turn's time back.
  Unreadable data is cleared.
- **Screen on while running** via Compose's `Modifier.keepScreenOn()` on the clock pane. Not
  `LocalView.current.keepScreenOn`: `LocalView.current` is a `:lint-rules` error in tools.
- Taps register on finger-down (`awaitFirstDown`), as a physical clock's button does. No hardware
  keys.

## Archive

**Flamingo Chess → Archive** (`ArchiveScreen`), the counterpart of iOS's Settings → Archive: remote
games first, then local ones.

- **Remote archiving is per seat and lives on the server.** `GET /flamingo/games?archived=true`
  lists it (the live list sends `archived=false`), `POST /flamingo/games/:id/archive` moves a game
  in or out (`FlamingoApi.setArchived`). The opponent's lists never change. Read our flag through
  `Game.isArchivedBy`, which compares with `samePlayer`.
- **Archive** / **Unarchive** sits in the game's actions pane, behind the ellipsis at the top right
  (`GameView`; the ellipsis replaced the alarm-clock icon), with **Delete** below it. Both are
  greyed while the game is on, and a finished game keeps the ellipsis only while it can be
  archived. On success the screen goes back to the list it came from, which reloads on show.
  `GameViewViewModel.ListUpdate` tracks either request, so one blocks the other.
- **Deleting is per seat, signed, and hides rather than erases.** `DELETE /flamingo/games/:id`
  (`FlamingoApi.deleteGame`) takes a finished game out of this seat's lists for good — the live
  one and the archive — while the server keeps it and the opponent's lists don't change. Any game
  that can be archived can be deleted, archived or not (`canDelete == canArchive`), so it works
  from the archive too, and there is no undo. It asks first (`Notifications.ConfirmingDelete`),
  and `deleteConfirmation(isArchived)` says which list the game leaves — from the archive, first
  of all that deleting isn't unarchiving. After a delete the server refuses archive and unarchive
  for this seat (409). Specified in `neoneon/docs/adr/ADR-004-per-seat-game-deletion.md`.
- Offered only for endings the server holds as finished (`GameOutcome.isRecordedByServer`): mate,
  stalemate, resignation, agreed draw. Repetition, fifty-move and too-few-pieces draws are found by
  chesskit alone and stay `active` on the server, which refuses to archive them (409).
- The remote half reloads every time the screen shows and closes with the service (`disabled`
  shows its message in place of the rows). The local half follows its store as a flow and shows
  whatever the status says.
- Local rows open `HotSeatReplayScreen`: final position first, PREV/NEXT, white at the bottom.
  There is no swipe on LightOS, so deleting is the replay's trash button; the replay hands the id
  back as its result and the archive screen deletes it.

## Push notifications

Like iOS: when the opponent moves, offers/accepts/declines a draw, resigns, or offers/accepts a
rematch (or our own rematch offer expires), the Light Phone shows a quiet notification ("blueberry764" / "played Nf3") — **only if the player turned
Settings → Notifications on**; it is off by default. The server half is neoneon's
`docs/flamingo-api.md`, "Push notifications"; the plan and its investigation (what can be
customised, why silence is the client's business) are in `docs/light-push-plan.md`.

- **Off by default, asked only on turning it on.** `FLAMINGO_NOTIFICATIONS_ENABLED` in DataStore
  (`DataStoreNotificationsSettingStore`), absent = off. The tool never asks for the permission on
  launch. Turning the toggle on (`SettingsScreen` → `NotificationsToggle.turnOn`) stores on at
  once if `canPostNotifications()`, else launches the SDK's permission request. That launcher
  reports no answer, so `NotificationsToggle.recheck` reads it when the screen shows again
  (LightOS's permission screen is its own activity; coming back resumes ours and calls
  `willShow`): granted → on; refused → stays off and the refused text shows. `recheck` also runs
  on every show of the games list and turns the setting off if the permission was withdrawn.
  Turning it off clears the posted notification.
- **`enablePushNotifications = true`** on `ToolEntryPoint`, or the SDK never registers the remote
  UnifiedPush channel and no endpoint ever arrives. It stays true whatever the setting: it's read
  once in the SDK's `Application.onCreate`, and the endpoint reaches no one until the tool gives
  it to neoneon, which only happens while the setting is on.
- **Registration** (`ToolEntryPoint.onToolCreate` → `PushRegistrar.sync`): the endpoint
  (`serverData.pushCredentials.pushEndpoint`) combined with the player id, which only counts once
  the server has registered it (`PlayerIdentityStore.registeredPlayerIdFlow`) since the calls are
  signed, and with the setting. **Setting off → the stored endpoint is unregistered at once and
  nothing is registered.** Signed `PUT /flamingo/players/:id/push-devices`
  `{token, platform: "light"}` once per launch; a new endpoint is registered and then the old
  one unregistered; a vanished endpoint is unregistered with the **body** form of `DELETE …/push-devices` (never the token-in-path form).
  The pair the server holds is kept under `FLAMINGO_PUSH_ENDPOINT` / `FLAMINGO_PUSH_PLAYER_ID` —
  not the SDK's own `PUSH_ENDPOINT` in the same DataStore. A failure leaves it as it was and the
  next change or launch retries. A null endpoint must stay null for 5 s before it counts (turning
  the setting off doesn't wait): the SDK's state starts empty and reads its DataStore a moment
  later. Never log the endpoint.
- **Delivery** (`onPushNotification`): `decodeFlamingoPush` (malformed → logged, dropped);
  `shouldPost` drops everything while the setting is off (a push in flight, or one sent because
  an unregister failed) and, via `shouldNotify`, the game on screen (`OpenGame`, set by
  `GameViewViewModel` while shown and foregrounded — the socket already showed the move); else
  `LightNotifications.post`, a plain notification, not an alert: nothing wakes the screen. Each of
  the known kinds (`FlamingoPushKind.NOTIFYING`: move, the four game actions, and `rematchOffer`,
  `rematchAccept`, `rematchExpired`) notifies, as on iOS; the silent `rematchWithdrawn` never does
  (see Rematch). **A `kind` this build doesn't know is dropped**, and so is any push whose title and body
  are both blank: the server adds kinds (see `flamingo-api.md`, "Route on `kind`"), some silent
  with empty copy, and stand-in text would turn those into "Your opponent made a move". Decoding
  stays loose — any `kind` string decodes — so the drop is a decision, not a decode failure.
  UnifiedPush has no notification/data split, so how loud it is is the SDK channel's business, not
  the server's (plan, section 4).
- **The entry point has no context of its own.** The SDK gives one only to screens and jobs, so
  `GamesListScreen` (the initial screen) lends its `lightContext` to `ToolContext`. In a process
  LightOS started just to deliver a push, no screen has run, and the push can only be logged —
  that needs an SDK change (a context for `LightEntryPoint`), which is Light's to make.
- **Tapping** a notification does nothing of ours — `LightNotifications.post` sets no intent;
  LightOS marks the tool and the player opens it from there. The games list clears the
  notification when it shows, and a game clears it when it's that game's (`PostedNotification`,
  which keeps the whole push). A rematch offer is the exception: see Rematch.
- **Permission:** `POST_NOTIFICATIONS` is in `lighttool.toml`'s `permissions`, and is asked for
  only from the Notifications toggle (above). `FLAMINGO_ASKED_FOR_NOTIFICATIONS`, the key of the
  earlier ask-once-on-launch prompt, is no longer read or written.

## Wire contract

Read `neoneon/docs/flamingo-api.md` before touching `FlamingoApi` or `FlamingoModels`.

Live frames (`LiveAction`), over `wss://neoneon.dev/flamingo/games/<gameId>/socket?pid=<playerId>`:

```json
{ "intent": "move", "player": "<uuid>", "lan": "e2e4", "fen": "<pre-move FEN>", "n": 3 }
```

`intent` ∈ `move | offerDraw | acceptDraw | declineDraw | resign`, plus four the server sends and
this client never does: `rematchOffer | rematchAccept | rematchWithdrawn | rematchExpired`, which
carry `rematch` instead of `lan`/`fen`/`n` (see Rematch). The gameId is in the
path and never repeated in the frame. `lan` is present only for moves; `fen` and `n`
travel on every frame — draw/resign included — so the live path writes the same server
history as the HTTP one. For a draw/resign frame, `fen` is the current position and `n` is
the half-move the actor would have played next.

Inbound frames go through `classifyLiveFrame` (`LiveTransport.kt`, pinned by `LiveFrameTest`):
a known intent is applied; the server's `{ "intent": "error", "code": … }` frame, a known intent
that doesn't decode, or anything that isn't a JSON object with a string `intent` makes the screen
re-sync over HTTP; **any other intent is logged and ignored**, with the connection left open. The
server adds outbound intents (its contract: "Clients must ignore a frame whose `intent` they don't
know"), and treating them as errors would reload and reconnect the game on every one.

## Gotchas

- **The board ignores the LightOS theme.** It is always an old newspaper diagram: black ink on
  almost-white newsprint (`NEWSPRINT_INK` / `NEWSPRINT_PAPER` in `ChessBoard`), dark squares
  hatched. Draw on it in those, never in `LightThemeTokens.colors.content` — that is white in the
  dark theme. A piece on a hatched square is ringed in the square's own ground
  (`piece_halo_<kind>`, see The pieces), so the hatching stops short of its outline (iOS's
  `docs/design/newspaper-pieces` preview does the same).
- **`fen` is the position a move was played *from*, not the one it produced.** That holds
  for the socket frame, the URL contract, and `MoveDTO.fenAfter` (a misnomer kept for wire
  compatibility). The receiver seeds from `fen` and replays `lan` on top.
- **Compare player IDs case-insensitively** (`samePlayer`). This client mints lowercase
  `UUID.randomUUID()` strings; the server round-trips them through a Swift `UUID` and
  echoes them back uppercase. A plain `==` silently resolved every player to black.
- **Editing the name, deleting a game and the three rematch routes are signed.**
  `PATCH /flamingo/players/:id`, `DELETE /flamingo/games/:id` and `…/games/:id/rematch` (POST,
  DELETE) / `…/rematch/accept` (POST) require a P-256 signature from a key generated in the
  **AndroidKeyStore** (`PlayerKeyStore`); reads are not signed.
  `SignedRequestPayload.canonical` must agree **byte for byte** with neoneon's
  `SignedRequest.swift` and iOS's — the shared fixture in `neoneon/docs/flamingo-api.md` is
  asserted in all three suites, because a mismatch shows up only as an opaque 401. Specified
  in `neoneon/docs/adr/ADR-001-signed-personal-data-edits.md`.
- **The signed `playerId` is upper-cased; the signed path is not.** This client mints
  lowercase `UUID` strings and Swift's `uuidString` is uppercase, so without that one
  normalization the two clients sign different bytes for the same player. Same mismatch
  `samePlayer` exists for, but failing silently instead of loudly.
- **Signed bodies are serialized by hand into a `TextContent`**, never handed to content
  negotiation. `setBody(someString)` under a JSON content type would be re-encoded as a
  quoted JSON string, so the body hash would describe bytes the server never received.
- **The key is device-bound and cannot be migrated.** AndroidKeyStore keys are
  non-extractable and excluded from backup, and Block Store needs Play Services the LPIII
  does not have. A new handset means a new key and a new profile; the Account screen (Settings → Account) says so.
  (iOS differs — there the key rides iCloud Keychain.) The only migration path is key
  rotation signed by the old device while it still works.
- **Every player has a display name**, so a game is titled `"blueberry764 vs orange489"`
  (`Game.title`, white first). The server mints it; this tool registers its id once
  (`PlayerIdentityStore.ensureRegistered`) and caches the name in DataStore. Names are read
  through `/flamingo/players`, never off the game record, and looked up through a **lower-cased**
  map (`byPlayerId`) for the same case mismatch `samePlayer` exists for. Each seat falls back on
  its own — "open seat" for an unfilled one, the id's first 8 characters for a name that hasn't
  arrived — so a failed lookup never blanks a row.
- **One identity per install, either color.** `PlayerIdentityStore` reuses the legacy
  `FLAMINGO_WHITE_PLAYER_ID` value when present, so games created back when a local game
  was always white aren't orphaned.
- Invite codes are five letters from an alphabet without `I`, `O`, `Q`, `U`, but parsing is
  lenient — normalize entry (uppercase, ASCII letters, truncate), never reject a letter a
  user might read off a screen.
- A game action shares a `moveNumber` with the move answering it; order history by
  `moveNumber` then timestamp. `ReplayLog` numbers entries by half-move to match.
- The socket carries live actions only, with no history replay — re-sync over
  `GET /flamingo/games/:id` before reconnecting after a drop.
- `LiveAction`'s KDoc on the iOS side claims `fen`/`n` are move-only; that comment is
  stale, the behaviour is as described above.
