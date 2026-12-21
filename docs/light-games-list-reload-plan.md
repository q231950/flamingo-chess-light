# Plan: keep the games lists in place when navigating back

Goal: going back to a list of games should not look like a reload. If nothing has changed,
nothing on screen moves: same rows, same scroll position. If something has changed, only the
rows it touches change, and the rest stay where they were.

What the owner said: "Currently whenever navigating back the lists are reloaded - that's
distracting, especially when nothing has changed. If something has changed only the affected
row should be reloaded and everything else should stay in place."

## Status

**Plan only.** Nothing in `tool/` has changed. Line numbers are for `main` at `1d06413` (this
repo), the SDK as vendored here (`sdk/client`, `sdk/ui`, which are upstream's and stay
untouched), and `q231950/neoneon` at `main`.

**No server change and no iOS change.** This is a tool-only change (section 5).

## 1. Which lists there are

| Screen | What it lists | Reached from |
|---|---|---|
| `GamesListScreen` (`@InitialScreen`) | The live list, `GET /flamingo/games?playerID=…&archived=false`, split locally into CURRENT GAMES and PAST GAMES (`GamesListSections.kt`) | The tool's home |
| `ArchiveScreen` | ONLINE GAMES (`…&archived=true`) and LOCAL GAMES (hot seat archive in DataStore) | Games → ellipsis (Flamingo Chess) → Archive |

That's all of them. The Light has no invitations list: invites are five-letter codes entered on
REMOTE → Join by code, and a game you created shows up in the live list as
`waitingForOpponent`. `InfoScreen`, `SettingsScreen` and `RemoteGameScreen` are fixed menus,
not lists of games.

The Games list matters most: every screen in the tool goes back to it (a game, LOCAL, REMOTE,
Flamingo Chess and everything under it), so every one of those trips ends in a reload.

## 2. What happens today, and why it shows

### 2a. What triggers the reload

The SDK keeps a back stack of screen objects (`LightActivity.backStack`). A screen under the top
one stays alive, and so does its `ViewModel`. But:

- `LightActivity.goBack()` (`sdk/client/.../LightActivity.kt:141-156`) pops the top screen and
  calls `previous.screen.notifyWillShow()` (line 153).
- `LightScreen.notifyWillShow()` (`sdk/client/.../LightScreen.kt:116-119`) calls `willShow()`
  and then `viewModel.onScreenShow(this)`.
- `LightActivity.onResume()` (`LightActivity.kt:298-301`) does the same, so coming back to the
  tool from the background (or from LightOS's permission screen) counts as a show too.
- `GamesListViewModel.onScreenShow` (`GamesListScreen.kt:85-88`) calls `loadGames()`
  unconditionally. `ArchiveViewModel.onScreenShow` (`ArchiveScreen.kt:74-77`) calls
  `loadOnline()` unconditionally.

Re-reading on every show is right in itself: while the player was in a game, the opponent may
have moved in another one, and archive/delete in `GameView` rely on it ("it reloads on the way
back", `GameView.kt:880-885`). The problem is what the re-read **does to the screen**.

### 2b. Why it shows: the Games list

`GamesListViewModel.loadGames()` (`GamesListScreen.kt:109-147`):

1. **It throws the rows away first.** Line 111 sets `_state.value = State.Loading` before
   anything is fetched. `Content()` then replaces the whole list with a centered "Loading…"
   (lines 271-284) for as long as the status document, `ensureRegistered` and `listGames`
   take.
2. **The rows come back without names.** Line 125 publishes `State.Loaded(games, playerId)`
   with an empty `names` map, so each row titles itself with the id fallbacks of `Game.title`
   (first 8 characters of the id, "open seat"). Line 130 republishes with names once
   `fetchPlayerNames` answers, and every title changes a second time. The archive already
   avoids this by carrying the names it knows over (`ArchiveScreen.kt:96-98`); the Games list
   doesn't.
3. **The scroll position is lost.** `LightScrollView` (lines 359-364) is called with its default
   `scrollState = rememberScrollState()` (`sdk/ui/.../LightScrollView.kt:97-101`). The SDK
   composes only the current back-stack entry (`LightActivity.kt:185-198`, no
   `SaveableStateHolder`), so the moment `GameView` is pushed, the list's composition, and its
   remembered `ScrollState`, are disposed. On return a new one starts at 0. And even if it were
   kept, step 1 swaps the scroll view out for "Loading…" and back, so it would be gone anyway.
4. **A failed re-read wipes the rows.** Line 143 sets `State.Error(message)`, which replaces a
   perfectly good list with an error sentence, for a refresh the player never asked for.
5. **Overlapping reads can race.** Unlike the archive (`onlineLoad?.cancel()`,
   `ArchiveScreen.kt:84`), nothing cancels the previous `loadGames()`, so back-then-resume in
   quick succession runs two, and the older answer can land last.
6. **Rows have no identity.** `GamesSection` (lines 214-228) emits rows with a plain
   `games.forEach`, no `key(game.id)`. A game that moves (to the top of CURRENT GAMES after a
   move, or from CURRENT to PAST when it ends) shifts the identity of every row after it.

There is no selection or focus state on these rows (they are plain `clickable` rows, and the
Light has no D-pad focus), so "selection" here means only: TalkBack's focus, which is lost
whenever the content is replaced by "Loading…".

### 2c. Why it shows: the Archive

`ArchiveViewModel.loadOnline()` (`ArchiveScreen.kt:83-109`) already refreshes quietly: it never
goes back to `OnlineArchive.Loading` and keeps the names it knows. What's left:

- the scroll position resets, for the same SDK reason as 2b.3 (`LightScrollView` at lines
  175-180, default `ScrollState`);
- a failed re-read replaces the online rows with "Couldn't load online games" (line 106);
- no `key(game.id)` on the rows.

## 3. Goal, precisely

- **Back with nothing changed:** no visible change at all. No "Loading…", no titles flipping to
  ids and back, same scroll offset, the list's `StateFlow` doesn't even emit.
- **Back with something changed:** only the rows whose text changed redraw. A game that moved
  (new move → top of CURRENT GAMES; ended → PAST GAMES; archived or deleted → gone; new game →
  appears) moves on its own; every other row keeps its content and its place relative to what
  the player is looking at.
- **First load** (cold start, no data yet) still shows "Loading…". So does **CHECK AGAIN** on
  the maintenance screen, which is something the player asked for.

## 4. Proposed approach

Four pieces, in order of how much of the problem each removes. All of it is in `tool/`; nothing
in `sdk/` changes (it is upstream's and must stay byte-identical).

### 4a. Refresh silently once there is something on screen

`loadGames()` only publishes `Loading` when there is nothing to show yet (state is `Loading` or
`Error`). Once `Loaded` (or `Unavailable`, see edge cases), a re-read keeps the current state
on screen until its answer is in, and then:

- **success:** publish the new `Loaded` *with the names already known carried over*, as the
  archive does, then fetch names and publish again only if they changed;
- **failure:** keep the current `Loaded` as it is (log it). The service-status re-read on a
  rejection code (`SERVER_REJECTION_CODES`) still runs, and a `disabled` status still replaces
  the list, because that one is deliberate.

Make the step from "old state + what the read returned" to "new state" a **pure function**, so
it can be tested without coroutines or Compose (the tool's tests are plain `kotlin.test`):

```kotlin
// GamesListRefresh.kt — sketch
internal sealed interface ListRead {
    data class Games(val games: List<Game>, val playerId: String) : ListRead
    data class Failed(val message: String) : ListRead
    data class Closed(val status: ServiceStatus) : ListRead
}

internal fun GamesListViewModel.State.after(read: ListRead): GamesListViewModel.State
```

Also hold the read in a `Job` and cancel the previous one on a new show, as
`ArchiveViewModel.onlineLoad` does.

Because `MutableStateFlow` drops a value equal to the current one, and `State.Loaded` is a data
class, **an unchanged list then publishes nothing at all**: nothing recomposes.

### 4b. Keep unchanged rows identical, and key them by game id

A pure merge, by game id:

```kotlin
/**
 * The server's new list, in the server's order, but reusing [old]'s instance for every game
 * that hasn't changed, and [old] itself when nothing has.
 */
internal fun mergeGames(old: List<Game>, new: List<Game>): List<Game>
```

`Game` is a data class, so "changed" is plain `equals`: any field the server sends (status, fen,
`updatedAt`, seats, archive flags). Reusing the old instances means Compose's skipping (strong
skipping is on by default with Kotlin 2.3) skips every row whose game is the same instance, and
returning `old` itself keeps the whole `Loaded` equal when nothing changed.

In `GamesSection` (and the archive's `OnlineGames`), wrap each row in `key(game.id) { … }`, so a
row that moves carries its identity with it and the rows around it are not re-bound by position.

**Row models.** The row's visible text depends on more than the `Game`: `names` (one map for the
whole list) and the clock (`lastActivity()` reads `Instant.now()` while composing). A new names
map makes every row recompose, harmless but not "only the affected row", and the relative time
silently ages only when something else happens to recompose. So derive what a row shows in the
view model, once per refresh:

```kotlin
internal data class GameRowModel(val id: String, val title: String, val detail: String)

internal fun rowModels(games: List<Game>, playerId: String, names: Map<String, String>, now: Instant): …
```

and have `GameListRow` draw a `GameRowModel`. Then "this row changed" means exactly "this row's
text changed": a game whose "2 hours ago" became "3 hours ago" redraws, the rest don't, and a
unit test can say which ids changed between two refreshes. `Loaded` keeps `games` (the section
split and tap targets need them) and gains the models; the merge in 4b reuses old models too.

### 4c. Keep the scroll position across navigation

Hoist the `ScrollState` out of composition into something that lives as long as the screen on
the back stack: a property of `GamesListViewModel` (`val scroll = ScrollState(0)`), passed to
`LightScrollView(scrollState = viewModel.scroll)`. Same for `ArchiveViewModel`. `ScrollState`
is a plain class and can be built outside composition; `LightScrollView` already takes one as a
parameter, so the SDK doesn't change.

With 4a in place the content on return is the same height as when the player left, so the
offset is still valid and lands on the same rows.

**When rows above the viewport change** (the game just played jumps to the top while the player
is scrolled down, a game above is deleted), a fixed pixel offset would show different rows. To
keep what the player was looking at in place: remember the id of the first fully visible row
before applying a refresh (rows report their position with `onGloballyPositioned`), and after
the new layout, `scrollTo` that row's new offset. This is the one fiddly part. On a Light screen
the list is often short enough not to scroll at all, so it comes last (step 6) and can be left
out if the simple version reads fine on the device.

Alternatives considered:

- *`rememberSaveable` / a `SaveableStateHolder` around each back-stack entry.* The right general
  fix, but it lives in `LightActivity`, which is upstream's (`sdk/client`). Worth suggesting to
  Light, not something to patch here.
- *Switching to `LightLazyScrollView` with a hoisted `LazyListState`.* Lazy lists keep their
  position by item key on their own, but `LightLazyScrollView` requires uniform item heights
  (`uniformItemHeightGridUnits`), and these lists mix section headings, notes and two-line rows.
  Not worth the layout change for lists of at most 100 rows.

### 4d. (Optional) Let the game hand back what it knows

`GameView` is a `LightScreen<Unit, …>`, so it returns nothing. When it closes itself after
**Archive**, **Unarchive** or **Delete** (`ListUpdate.Done`, `GameView.kt:884`), the list
could take the row out immediately instead of waiting for the re-read. Make the result a
`GameViewResult` (e.g. `LeftList(gameId)`), pass it via `goBack(result)`, and handle it in the
`resultCallback` of the `navigateTo` calls in `GamesListScreen` and `ArchiveScreen` by dropping
that id from the current `Loaded`. The SDK delivers the result *after* `notifyWillShow`
(`LightActivity.kt:153-155`), so the silent re-read is already running and simply agrees.

Moves don't need this: socket frames carry no `Game` record (no `updatedAt`), so the list would
have to invent one, and the silent re-read lands a moment later anyway. Worth doing only if,
on the device, seeing an archived game sit in the list for a moment before it goes turns out to
be distracting. Otherwise leave it out.

### What this plan doesn't do

- Re-read the list on a push while it is on screen (iOS does, `ContentView.swift`
  `listRefreshRequest`; CLAUDE.md lists it as not ported). It would plug straight into 4a/4b
  later.
- Skip the re-read when "nothing can have changed": the tool can't know that (another game may
  have moved), and a silent re-read costs one small request.

## 5. Server (neoneon): no change needed

What the server offers today (`neoneon/docs/flamingo-api.md`, "Games"):

- `GET /flamingo/games?playerID=…&archived=…`: up to 100 `GameDTO`s, `updatedAt` descending.
  No `ETag` / `If-None-Match`, no `Last-Modified`, no `since=` delta.
- `GET /flamingo/games/:gameID`: one game **with its whole move log**, and it returns the game
  even if this seat deleted it.
- `updatedAt` changes on every move and game action, but deliberately **not** on archive or
  delete (`docs/flamingo-api.md`, "Archive a game" / "Delete a game").
- The only change notification is the per-game socket
  (`GameSocketController`, `games/:gameID/socket`) and pushes; there's no list-level feed.

None of that stands in the way. The list is small, and diffing the full list client-side by id is
simpler and more correct than anything the server could add:

- An `ETag` (304 on no change) would save some bytes, but the client would still have to diff, and
  it changes nothing visible.
- A `since=<updatedAt>` delta wouldn't see archive or delete (they don't touch `updatedAt`),
  so it would need per-seat tombstones: a real API change on all three repos for no visible
  gain.
- Per-game re-fetching via `GET /games/:id` is heavier (move log) and blind to per-seat deletes.

If bandwidth ever matters, an `ETag` on the list endpoint is the cheap follow-up. It is not part
of this plan.

## 6. Edge cases

| Case | What happens |
|---|---|
| First load / cold start | `Loading` → "Loading…", as today. |
| CHECK AGAIN on the maintenance screen | Shows "Loading…" (the player asked), as today. |
| Nothing changed | `mergeGames` returns the old list, `Loaded` is equal, nothing is emitted. |
| Opponent moved in some game | That game's row text changes. It moves to the top of CURRENT GAMES (server order), carrying its `key`. Others stay. |
| A game ended (mate, resignation, agreed draw) | Its row moves from CURRENT GAMES to PAST GAMES. If that empties CURRENT GAMES, its note appears in its place. |
| Archived or deleted from `GameView` | The row disappears on the re-read (or at once with 4d). Last game gone → `EmptyGamesNote`, a whole-screen change that is the right one. |
| A new game (created or joined via REMOTE) | A new row at the top of CURRENT GAMES. From `EmptyGamesNote`, the sections appear. |
| Someone joined your invite | Same row, `waitingForOpponent` → "your turn"/"their turn". |
| Silent re-read fails (no network, 5xx) | The rows stay as they are; logged; the next show retries. No error sentence over a good list. |
| Re-read hits a rejection code and the status is now `disabled` | `Unavailable` replaces the list, as today: a deliberate shutdown is worth showing. |
| Status was `Unavailable`, now open again | Treated like a first load (nothing to keep): "Loading…" then rows. |
| Status turns `degraded`/`read_only` | Its notice line appears above the list (as today), pushing it down one line. Acceptable. |
| Names lookup fails | Known names are kept, so no row falls back to an id. |
| A player renamed themselves | Only rows with that player change title (row models). |
| Two shows in quick succession (back, then resume) | The earlier read is cancelled; only the latest lands. |
| Relative time ("2 hours ago") | Recomputed per refresh; a row whose wording changed redraws, which is a real change. |
| Archive's LOCAL GAMES | Already a DataStore flow, and unchanged; it gets the hoisted scroll and keys like the online half. |

## 7. Testing

The tool's tests are plain JVM `kotlin.test` (`tool/build.gradle.kts` declares only
`testImplementation(libs.kotlin.test)`). There is no Compose UI test setup, and adding test
dependencies to `tool/build.gradle.kts` means more for Light's offline builder to resolve (see
CLAUDE.md, "What Light's builder sees"). So the logic goes in pure functions and is tested
there; "doesn't re-render" is tested as "the state that would be published is equal / the same
instance", because `StateFlow` emits nothing for an equal value.

New tests in `tool/src/test/kotlin/dev/neoneon/flamingo/`:

- **`GamesListMergeTest`** (`mergeGames`)
  - same list → returns the *same* list instance (`assertSame`);
  - one game changed → that element is the new instance, all others `assertSame` the old ones;
  - reordered by the server → server order, unchanged games still the old instances;
  - game removed / game added → gone / present, the rest untouched;
  - game moved from current to past → `sections()` puts it in PAST, others keep instances.
- **`GamesListRefreshTest`** (`State.after(read)`)
  - `Loading` + games → `Loaded`;
  - `Loaded` + same games → a state `==` to the old one (and with the same `games` instance);
  - `Loaded` + `Failed` → unchanged `Loaded` (not `Error`);
  - `Loading` + `Failed` → `Error`;
  - `Loaded` + `Closed(disabled)` → `Unavailable`;
  - `Loaded` + games → known names carried over;
  - nothing in the silent path produces `Loading`.
- **`GameRowModelTest`** (`rowModels`)
  - unchanged games + same names + same `now` → equal models;
  - renaming one player changes only the rows that player sits in;
  - advancing `now` past an hour boundary changes only rows whose wording changes.
- **`ArchiveStateTest`** (extend): a failed online re-read over `Loaded` keeps `Loaded`.
- Existing `GamesListSectionsTest`, `ArchiveStateTest` and the rest stay green.

Manual checks, on a Light Phone III or the LightOS emulator (CLAUDE.md, "Build and test"):

1. With enough games to scroll, scroll halfway, open a game, go back without doing anything:
   no "Loading…", no titles flicker to ids, same scroll offset.
2. Same, but via LOCAL, REMOTE (back without creating) and Flamingo Chess → back.
3. Background the tool and bring it back on the Games list: nothing moves.
4. Make a move in a game, go back: only that row changes and moves to the top; the rows you
   were looking at stay put (step 6 of section 8) or shift by at most one row (without it).
5. On a second device, move in a *different* game while the first is inside a game; go back:
   only that row changes.
6. Archive a finished game from its board: it leaves PAST GAMES, nothing else moves. Same for
   delete, and from the Archive screen for unarchive.
7. Turn on airplane mode, go into a game and back: the list stays as it was, no error text.
8. Create a game via REMOTE, go back from it: the new row appears at the top of CURRENT GAMES.
9. Cold start: "Loading…" once, then the list.
10. With TalkBack on: focus on a row, open it, go back: focus isn't thrown to "Loading…".

## 8. Implementation steps

1. **Pure merge and row models.** Add `mergeGames` and `GameRowModel` / `rowModels` (new file,
   e.g. `GamesListRefresh.kt`), with `GamesListMergeTest` and `GameRowModelTest`. No screen
   changes yet.
2. **Silent refresh in `GamesListViewModel`.** Add the `State.after(read)` reducer with
   `GamesListRefreshTest`; rewrite `loadGames()` to publish `Loading` only with nothing to show,
   carry names over, keep rows on failure, and hold/cancel its `Job`. `checkAgain()` keeps
   publishing `Loading`.
3. **Rows by key, drawn from models.** `GamesSection` wraps each row in `key(game.id)` and
   `GameListRow` draws a `GameRowModel` (the archive's online rows switch to it too).
4. **Hoist the scroll state** into `GamesListViewModel` and `ArchiveViewModel` and pass it to
   `LightScrollView`.
5. **Archive.** Keep online rows on a failed re-read; reuse `mergeGames` for its online half;
   extend `ArchiveStateTest`.
6. **Anchor the scroll on changes above the viewport** (4c, last paragraph), if step 4 alone
   doesn't read well on the device.
7. **(Optional) `GameViewResult`** for archive/unarchive/delete (4d), if the moment the row
   lingers is noticeable.
8. **Docs.** CLAUDE.md: the Games list and Archive sections ("reloads on show" becomes "re-reads
   silently on show and keeps its rows and scroll"), and `GameView.kt:880-885`'s comment.
9. `./gradlew :tool:test`, then the manual checks in section 7 on a device.
