# Plan: current and past games in their own lists on the Light Phone

Goal: like the iOS app, the Light Phone tool's Games screen shows the games still being played
apart from the ones that have ended — **Current Games** first, **Past Games** below — with the
same wording as iOS and the same rule for which game goes where.

## Status

**Plan only.** Nothing in `tool/` has changed yet, and nothing was compiled or run while writing
this. iOS references are to `q231950/flamingo` at `main` (`ContentView.swift`,
`FlamingoAPIClient.swift`, `FlamingoChessCore`'s `GamesListAnnouncement.swift`); server references
to `q231950/neoneon` at `main`.

No server change and no iOS change: the server already returns finished games in the live list,
and iOS already splits them. This is a tool-only change.

## 1. How the Games list works today

`tool/src/main/kotlin/dev/neoneon/flamingo/`

- **`GamesListScreen`** (`@InitialScreen`) / **`GamesListViewModel`**. On every `onScreenShow`
  the view model reads the service status, then `FlamingoApi.listGames(playerId)` —
  `GET /flamingo/games?playerID=…&archived=false` — and publishes
  `State.Loaded(games, playerId, names)`; names are fetched afterwards and the state republished.
  Other states: `Loading`, `Error(message)`, `Unavailable(message, reason)` (service `disabled`).
- **One flat list.** `State.Loaded` with games renders one `LightScrollView` with a
  `GameListRow` per game, **in the order the server sent them**. Every row opens `GameView`
  (finished games too — `GameView` replays the log and presents the ending).
- **No games at all** → `EmptyGamesNote` ("Your move — in person." and four paragraphs).
- **`GameListRow`**: title (`Game.title`, "White vs orange489") and one detail line,
  `statusLabel` · `lastActivity` ("your turn · 2 hours ago", "checkmate · 3 days ago").
- **What the server sends** (`neoneon/docs/flamingo-api.md`, `GET /flamingo/games`): up to 100
  games this seat hasn't archived or deleted, **in any status, sorted by `updatedAt`
  descending**. So finished games already sit in the same list as running ones, mixed by
  recency; only `Game.status` tells them apart.
- **No refresh while shown.** The list reads once per show. A push (`ToolEntryPoint
  .onPushNotification`) posts a notification but does not touch the list.
- `Game.status` is a raw `String`; there is no status enum on the Light side, and nothing on
  `Game` says "finished" today. `GameOutcome.isRecordedByServer` comes closest, but it works off a
  replayed board in `GameView`, not off a list entry.

## 2. What iOS does — the part to copy

### The completion rule

`flamingo/Checkmate/FlamingoChess/FlamingoAPIClient.swift`:

```swift
/// Mirrors the server's `FlamingoGame.Status`. Unrecognized values decode to `nil` rather than
/// failing the whole list, so a status added server-side only costs us the finished-game
/// treatment until this catches up.
enum GameStatus: String {
    case waitingForOpponent, active, checkmate, stalemate, draw, resigned

    /// The four the server lets a player archive — a game with nothing left to play.
    var isCompleted: Bool {
        switch self {
        case .waitingForOpponent, .active: false
        case .checkmate, .stalemate, .draw, .resigned: true
        }
    }
}

extension GameDTO {
    var gameStatus: GameStatus? { GameStatus(rawValue: status) }

    /// A finished game is opened for reading, not for playing — see `ContentView`.
    var isCompleted: Bool { gameStatus?.isCompleted ?? false }
}
```

So: **completed ⇔ the server's `status` is one of `checkmate`, `stalemate`, `draw`,
`resigned`.** `waitingForOpponent`, `active` **and any status the client doesn't recognise** count
as not completed. It is the same set as the server's own
`FlamingoGame.Status.completed` (`neoneon/Sources/App/Models/FlamingoGame.swift`), the statuses a
seat may archive or delete from.

### The split

`flamingo/Checkmate/FlamingoChess/ContentView.swift`:

```swift
private var currentGames: [GameRow] { games.filter { !$0.isCompleted } }
private var pastGames: [GameRow] { games.filter(\.isCompleted) }
```

```swift
} else if games.isEmpty {
    EmptyGamesNote()
} else {
    // Split locally: the server returns one list, and whether a game is still on
    // is already on every row. Current games first — they are the ones waiting on
    // a move.
    List {
        Section("Current Games") {
            if currentGames.isEmpty {
                EmptySectionNote(text: "No games in progress. Every game you have going is finished — the ones below are where they ended.")
            } else {
                ForEach(currentGames) { game in gameRow(game) }
            }
        }
        Section("Past Games") {
            if pastGames.isEmpty {
                EmptySectionNote(text: "No finished games yet. Games that end in checkmate, a draw or a resignation show up here.")
            } else {
                ForEach(pastGames) { game in gameRow(game) }
            }
        }
    }
}
```

What that pins down:

- The split is **local**, over the one list the server returns. No new request, no new parameter.
- **Both sections are always shown** once there is at least one game; an empty one shows its note.
- **No games at all** is not two empty sections: it is the existing `EmptyGamesNote`.
- **Order** within each section is the server's (`filter` keeps it): `updatedAt` descending.

## 3. The Light version

### 3a. Wording — copied from iOS, character for character

| Where | Text |
|---|---|
| First section heading | `Current Games` |
| Second section heading | `Past Games` |
| Current Games, empty | `No games in progress. Every game you have going is finished — the ones below are where they ended.` |
| Past Games, empty | `No finished games yet. Games that end in checkmate, a draw or a resignation show up here.` |

The em dash (`—`, U+2014) stays as it is; the tool already uses it ("Your move — in person.").
The strings live as constants (`CURRENT_GAMES_TITLE`, `PAST_GAMES_TITLE`,
`NO_CURRENT_GAMES_NOTE`, `NO_PAST_GAMES_NOTE`) so a test can hold them to the iOS text.
`EmptyGamesNote` (no games at all) is unchanged.

"The ones below" stays true only because both sections are on **one** scrolling screen, Current
Games above Past Games (3c). A layout that puts Past Games anywhere else — a second screen, a
toggle in the bottom bar — would make the iOS sentence wrong, so this plan doesn't.

**Casing.** The archive's own section headings are upper-case (`"ONLINE GAMES"`, `"LOCAL GAMES"`
in `ArchiveScreen`), the tool's habit for small grey labels. iOS's are title case, and iOS itself
shows them upper-case only because a plain `List` section header does so on its own. This plan
keeps the iOS strings exactly as written (`Current Games`, `Past Games`) — see open question A.

**VoiceOver strings.** iOS's other list strings belong to features the tool doesn't have, so
they are not ported (see 3e and section 5): `GamesListAnnouncement`'s refresh sentences ("Your
game with \(name) has ended.", "One of your games has ended.", …) are spoken by VoiceOver after a
background re-read, and the tool neither re-reads in the background nor posts announcements.
The section titles act as the headings: on iOS a `Section` header is a header to VoiceOver, so
on Light the heading text gets `Modifier.semantics { heading() }` for TalkBack (cheap, no
visible change).

### 3b. Data and model — `FlamingoModels.kt`

Mirror iOS's enum, so the two clients read the same rule the same way:

```kotlin
/**
 * Mirrors the server's `FlamingoGame.Status` and iOS's `GameStatus`. A status this build doesn't
 * know maps to `null`, which counts as not completed — as on iOS, a status added server-side
 * only costs the finished-game treatment until this catches up.
 */
internal enum class GameStatus(val wire: String) {
    WaitingForOpponent("waitingForOpponent"),
    Active("active"),
    Checkmate("checkmate"),
    Stalemate("stalemate"),
    Draw("draw"),
    Resigned("resigned");

    /** The four the server lets a player archive — a game with nothing left to play. */
    val isCompleted: Boolean
        get() = when (this) {
            WaitingForOpponent, Active -> false
            Checkmate, Stalemate, Draw, Resigned -> true
        }

    companion object {
        fun fromWire(status: String): GameStatus? = entries.firstOrNull { it.wire == status }
    }
}

internal val Game.gameStatus: GameStatus? get() = GameStatus.fromWire(status)

/** Whether the game has ended: checkmate, stalemate, a draw or a resignation, as the server holds it. */
val Game.isCompleted: Boolean get() = gameStatus?.isCompleted ?: false
```

- **Exact match, case-sensitive**, like Swift's `GameStatus(rawValue:)`. `"Checkmate"` is not
  completed on iOS, so it isn't here.
- `Game` (the wire type) doesn't change: `status` stays a `String`, so an unknown status still
  decodes and `statusLabel` still humanises it.
- `statusLabel` keeps matching the raw strings; it could switch to `gameStatus` but doesn't need
  to. Its KDoc says "The server declares checkmate/stalemate but never writes them today" — that
  is stale (`FlamingoMoveRecorder` writes `checkmate`/`stalemate` when a move ends the game), so
  correct the comment while in the file.

**The split** — a new pure file, `GamesListSections.kt`, so it is testable without Compose:

```kotlin
/** The live list split as iOS splits it: still being played, then ended. Each keeps the server's order. */
data class GamesSections(val current: List<Game>, val past: List<Game>)

fun List<Game>.sections(): GamesSections {
    val (past, current) = partition { it.isCompleted }
    return GamesSections(current = current, past = past)
}
```

plus the four strings from 3a. `GamesListViewModel.State.Loaded` gets
`val sections: GamesSections get() = games.sections()` (derived, so `games` stays the one source
and the names lookup that republishes `Loaded` needs no change).

### 3c. UI — `GamesListScreen.kt`

Only the `State.Loaded` branch with games changes. `Loading`, `Error`, `Unavailable`, the
service notice, the top bar and the LOCAL / REMOTE bottom bar are untouched.

```
Games                                  ...
Current Games                          (heading, Detail, lightened)
  White vs orange489
  your turn · 2 hours ago
  Black vs blueberry764
  waiting for opponent · 1 day ago
Past Games                             (heading, top padding 1 grid unit)
  White vs kiwi12
  checkmate · 3 days ago
   LOCAL                  REMOTE
```

- **One `LightScrollView`**, as today, holding: heading `Current Games`; its rows or its note;
  heading `Past Games` (with `padding(top = 1f.gridUnitsAsDp())`); its rows or its note. Same
  shape as `ArchiveContent`'s Online / Local sections, so the two screens read alike. One scroll
  rather than two screens or a toggle: the Light Phone has no swipe or segmented controls, the
  SDK supplies only the back button, and the iOS note "the ones below" needs them stacked.
- **Headings and notes reuse the archive's styling.** `SectionHeading` and `SectionNote` are
  `private` in `ArchiveScreen.kt`. Move both into a small shared file (`ListSections.kt`,
  `internal`) and use them from both screens; `SectionHeading` gains the `heading()` semantics
  (which the archive then gets too — harmless, and correct).
- **Rows are unchanged**: the same `GameListRow`, same `clickable` → `GameView(it, game.id)`,
  same vertical padding, in both sections.
- **No games at all** → `EmptyGamesNote`, as today and as iOS. The two section notes only show
  when the *other* section has games.
- **No new actions on rows.** iOS offers Archive / Delete as swipe actions and a context menu on
  past-game rows; LightOS has neither swipe nor long-press menus, and the tool already offers
  Archive and Delete in the game's actions pane (`GameView`, ellipsis), so that stays the way in.

### 3d. Row behaviour that stays as it is on Light

- **Opening a past game.** iOS opens a completed game as a read-only replay (`GameDetailView`),
  except from a push. The tool opens every game in `GameView`, which already presents a finished
  game with its ending and replay controls. Unchanged here: the task is the split, and the
  open-behaviour is a separate decision (open question C).
- **Detail line.** iOS shows the result from our seat ("You won" / "You lost" / "Stalemate" /
  "Draw" / "Resigned"); the tool shows `statusLabel` ("checkmate", "draw", …). Unchanged here;
  a past game's row still reads correctly under the heading (open question D).

### 3e. Edge cases

- **A game ends while the list is on screen.** The tool reads the list only on `onScreenShow`, so
  the row stays under Current Games until the next show. In practice the player comes back to the
  list from the game they just finished (`GameView` → back), which is a show, so it moves then. An
  opponent's resignation or mating move while the list sits idle only arrives as a push; iOS
  re-reads on a push (`listRefreshRequest` → `reloadGamesAfterPush`). **Recommended, as a
  follow-up rather than part of this change:** have `onPushNotification` bump a shared
  `MutableStateFlow` (next to `OpenGame` in `FlamingoPush.kt`) that `GamesListViewModel`
  collects to call `loadGames()` while the list is on top. It is left out of the core change
  because it touches the push path and needs trying on a device (open question B).
- **No flicker on re-read.** `loadGames()` sets `State.Loading` first, so today a re-read blanks
  the list to "Loading…" before the rows come back. Unchanged by this plan; if the push-refresh
  follow-up lands, it should keep the old `Loaded` up while reading, or rows will jump through a
  "Loading…" screen whenever a push arrives.
- **Draws the server doesn't know about.** Repetition, fifty-move and too-few-pieces draws are
  found by chesskit in `GameView` but stay `active` on the server
  (`GameOutcome.isRecordedByServer`). By the iOS rule (server status only) such a game stays in
  **Current Games**, on both clients. That is deliberate: it keeps the two clients' lists equal
  and matches what can be archived. Not changed here.
- **`waitingForOpponent`** (an invite no one has joined) is a current game, as on iOS.
- **An unknown status** is a current game, as on iOS; its row shows the humanised status.
- **Archived by the opponent only**: still in our live list (server), placed by status like any
  other game. Archived or deleted by us: not in the list at all, so in neither section.
- **Ordering.** Each section keeps the server's `updatedAt`-descending order; `partition` is
  stable. No client-side sort, so the tool and iOS show the same order.
- **Both sections empty** can't happen with games loaded: every game lands in exactly one.
- **The 100-game cap** applies to the whole list, before the split; Past Games can be what gets cut
  for a player with many games. Same on iOS; not addressed here.
- **Service status.** `degraded` / `read_only` keep the notice above the list and both sections
  below it; `disabled` replaces the whole list, as today.

## 4. Files to change (flamingo-chess-light)

| File | Change |
|---|---|
| `tool/src/main/kotlin/dev/neoneon/flamingo/FlamingoModels.kt` | `GameStatus` enum, `Game.gameStatus`, `Game.isCompleted`; fix `statusLabel`'s stale KDoc |
| `tool/src/main/kotlin/dev/neoneon/flamingo/GamesListSections.kt` (new) | `GamesSections`, `List<Game>.sections()`, the four iOS strings |
| `tool/src/main/kotlin/dev/neoneon/flamingo/ListSections.kt` (new) | `SectionHeading` (with `heading()` semantics) and `SectionNote`, moved from `ArchiveScreen.kt` |
| `tool/src/main/kotlin/dev/neoneon/flamingo/ArchiveScreen.kt` | Use the shared `SectionHeading` / `SectionNote`; no visible change |
| `tool/src/main/kotlin/dev/neoneon/flamingo/GamesListScreen.kt` | `State.Loaded.sections`; the Loaded branch draws the two sections (3c) |
| `tool/src/test/kotlin/dev/neoneon/flamingo/GamesListSectionsTest.kt` (new) | See section 6 |
| `tool/src/test/kotlin/dev/neoneon/flamingo/FlamingoModelsTest.kt` | `isCompleted` cases (section 6) |
| `CLAUDE.md` | "The tool" table: `GamesListScreen` / `GameListRow` row mentions Current Games / Past Games and `GamesListSections`; one short "Games list" note with the rule and that it mirrors iOS's `GameStatus.isCompleted` |
| `README.md` | The Games list paragraph: games in progress first, finished ones under Past Games. `docs/screenshots/games.png` should be retaken on a device after the change |

Not touched: `sdk/*`, `plugin`, `lint-rules`, `builder` (upstream); `FlamingoApi` (no new
request); `GameListRow`; `GameView`.

## 5. Not ported from iOS, and why

| iOS | Light |
|---|---|
| `GamesListAnnouncement` VoiceOver sentences after a refresh ("Your game with \(name) has ended.", "Games updated.", …) | No background re-read and no announcement API in the tool; the list only reads on show. Revisit with the push-refresh follow-up (3e) |
| Pull to refresh | No such gesture on LightOS; the list re-reads on every show |
| Swipe Archive / Delete, context menu on past games | No swipe or long-press on LightOS; Archive / Delete stay in `GameView`'s actions |
| Past game opens a replay (`GameDetailView`), live board from a push | Every game opens `GameView` (open question C) |
| Result text "You won" / "You lost" on the row | Row keeps `statusLabel` (open question D) |

## 6. Tests

All plain JVM unit tests in `tool/src/test/kotlin/dev/neoneon/flamingo/`, in the style of
`ArchiveStateTest` (hand-built `Game`s, `kotlin.test`). Compose UI isn't unit-tested in this repo.

**`FlamingoModelsTest`** (or a new `GameStatusTest`):

- `checkmate`, `stalemate`, `draw`, `resigned` → `isCompleted == true`.
- `waitingForOpponent`, `active` → `false`.
- An unknown status (`"timedOut"`) and a wrong-case one (`"Checkmate"`) → `false`, mirroring
  iOS's `GameStatus(rawValue:) ?? false`.
- A game list body with a finished game decodes and reads as completed (one real-shaped JSON
  body, like the existing decode tests).

**`GamesListSectionsTest`** (new):

- A mixed list splits into current (`waitingForOpponent`, `active`, unknown) and past (the four).
- Order is kept within each section (input in `updatedAt`-descending order comes out the same).
- Only current → `past` empty; only past → `current` empty; empty list → both empty.
- Every game lands in exactly one section (sizes add up).
- The four strings equal the iOS text word for word — `"Current Games"`, `"Past Games"`, and the
  two notes, em dash included — so a later edit on one side shows up as a failing test.

Before merging:

```bash
./gradlew :tool:testDebugUnitTest
./gradlew check
```

and look at it on a Light Phone III or the LPIII-ish AVD with LightOS as a system app
(`docs/system_app`): a list with both kinds, only current, only past; long names in both
sections; scrolling past the Current Games rows to Past Games; TalkBack reading the headings.

## Open questions

A. **Heading casing.** Keep `Current Games` / `Past Games` as iOS writes them (this plan), or
   show them upper-case (`CURRENT GAMES` / `PAST GAMES`) to match the archive's
   `ONLINE GAMES` / `LOCAL GAMES`? The words are the same either way; the latter is what an iOS
   list header shows on screen anyway.
B. **Refresh on push.** Re-read the list when a push arrives while it's on top (3e), so a game
   the opponent ends moves to Past Games without leaving the screen? Needs trying on a device:
   does `onPushNotification` run in the same process as the visible list?
C. **Opening a past game.** Keep `GameView` for every game, or open finished ones straight into a
   replay like iOS does? Separate change either way.
D. **Row detail for past games.** Keep `statusLabel` ("checkmate"), or show iOS's seat-relative
   result ("You won" / "You lost")? Separate change; would want the same rule as
   `GameDTO.result(for:)`.
