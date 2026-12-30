# Flamingo Chess

**Plain chess for the Light Phone III.** No engine, no ratings, no feed, no ads — a board, a
friend, and your move.

<p>
  <img src="docs/screenshots/games.png" width="260" alt="The Games list: games against Cathryn, each with its status — their turn, checkmate, waiting for opponent">
  <img src="docs/screenshots/game.png" width="260" alt="A finished game: checkmate, white won, with the mated king marked and the last move framed">
  <img src="docs/screenshots/remote.png" width="260" alt="Remote: New game and Join by code">
</p>

The Light Phone is made to be used as little as possible, and chess by correspondence fits it
perfectly: make your move, put the phone away, and pick it up again when your friend has
answered. A game can last ten minutes or two weeks — it waits for you.

## Play a friend, wherever they are

Tap **REMOTE**, then **New game**, choose white or black, and Flamingo Chess hands you a
five-letter code like `ADKRF`. Text it to a friend. They pick **Join by code**, type the
letters, and the game is on.

While you both have the game open, moves arrive the moment they are made. When you don't, the
game simply waits — the Games list tells you whose turn it is, and how long it has been. Games
still being played are listed first, under **CURRENT GAMES**; the ones that have ended move down
to **PAST GAMES**. Want to know without looking? Turn on **Flamingo Chess → Settings →
Notifications**, and your opponent's moves arrive as a notification. It's silent: you'll only see
it once you activate the Light Phone screen. Notifications are off until you turn them on.

## Or the person across the table

Tap **LOCAL** for two players on one phone — no connection needed. After every move the board
fades and turns around to face the other player. Moved the wrong piece? Take it back. Done?
Reset the board and play again.

## A clock for the board on the table

Playing on a real board? **Flamingo Chess → Clock** turns the phone into a chess clock. Pick a
time control — 1+0, 3+0, 3+2, 5+0, 5+3, 10+0, 10+5, 15+10 or 30+0, the second number being the
seconds added after each move — and lay the phone beside the board. Each player has half of the
screen, the far half upside down so it reads the right way for them. As on a real clock, Black
taps first to start White's time; after that you tap your own half to end your turn. The half
whose time is running is shown in reverse.

Every tap clicks, a beep sounds when a player is down to 10 seconds, and when a player's time
runs out their half says **TIME** — the clock doesn't know the position, so the result is yours to
call. The sounds follow the ringer volume, so with the ringer on silent or vibrate the clock is
quiet, and music playing in another tool carries on under them. Each tap also vibrates (while
haptics are on for the Light Phone). Turn the sounds off, turn the low-time beep off, or turn the
vibration off, under **Flamingo Chess → Settings → Clock**.

The clock only runs while it's in front of you: if the phone goes to sleep or you leave Flamingo
Chess, it stops, and when you come back it shows both times and whose turn it is, with
**CONTINUE** to carry on. The screen stays on while the clock runs. The clock never goes online
and has nothing to do with the games you play in the app.

## Everything a game needs

- **Offer a draw**, accept or decline one, or **resign** — from the game actions behind the
  ellipsis.
- **Rematch** a finished remote game, colours switched. Your opponent has 24 hours to accept,
  and while the offer is open the game says "Rematch requested" in your games.
- Checkmate, stalemate, threefold repetition, the fifty-move rule and insufficient material are
  all recognized, and the game says how it ended.
- A king in check is marked. The last move can be marked on the board — every last move, only
  your opponent's, or none (**Flamingo Chess → Settings → Board**).
- You play under a name like `blueberry764`, so a game reads "blueberry764 vs orange489". Change
  yours under **Flamingo Chess → Settings → Account**.
- Feedback, suggestions or questions? **Flamingo Chess → Feedback** shows the address to email: flamingo@neoneon.dev (plain text; the Light Phone has no mail link support). It also invites a tip if Flamingo Chess sparks joy or solves a problem for you: the Ko-fi link (flamingochess) is on the Flamingo Chess page in the Light Phone tools library, and anything helps cover the server costs.

## Keep the games worth keeping

Finished games go to **Flamingo Chess → Archive**: remote games you archive from their game
actions, and local games you save when they end. Step back through any finished game, move by
move, with **PREV** and **NEXT**.

Done with a remote game for good? **Delete** it from its game actions, from your games or from
the archive. It leaves your lists, and only yours: your opponent still has it.

<p>
  <img src="docs/screenshots/archive.png" width="260" alt="The archive: remote games first, then local games">
  <img src="docs/screenshots/local-replay.png" width="260" alt="A saved local game replayed from the archive: white won">
</p>

## Platform Compatibility

Flamingo Chess is on the App Store, too —
**[Flamingo Chess for iPhone and iPad](https://apps.apple.com/us/app/checkmate/id6767338427)**,
which also plays right inside Messages.

Both apps share the same games. Start a game on your Light Phone and send the code to a friend
with an iPhone: they join it from the Flamingo Chess app, and you play the same game, live, each
on your own phone. It works the other way round as well — your friend starts a game on their
iPhone, and you enter their code under **REMOTE → Join by code**.

## Privacy

- No account to create, no sign-up, nothing tracked. Flamingo Chess collects no personal
  information.
- Remote moves, draw offers and resignations are stored on the Flamingo Chess server so both of
  you can see the game. Games and their moves are publicly accessible, and so is your display
  name — don't make it your real name.
- Local games and the clock never leave your phone.
- Your name is tied to your phone. A new phone starts fresh, with a new name.

The full Terms of Service and Privacy Policy are under **Flamingo Chess**, the ellipsis on the
Games screen.

## Under the hood

Flamingo Chess is a community tool for LightOS, built on Light's
[light-sdk](https://github.com/lightphone/light-sdk) and open source like every community tool.
This repository is a fork of it: Light's modules (`sdk/`, `plugin/`, `lint-rules/`, `builder/`,
`examples/`) stay as they are upstream, and everything Flamingo Chess lives in [`tool/`](tool):

- `dev.neoneon.flamingo` — the tool itself: its screens, the local game, and the client for the
  Flamingo Chess server at `neoneon.dev` (HTTP, plus a WebSocket for live moves).
- `dev.neoneon.chesskit` — the chess engine: board, move legality, and FEN, SAN, LAN and PGN —
  see [docs/chesskit.md](docs/chesskit.md).

```bash
./gradlew :tool:test           # unit tests, including the engine's perft suite
./gradlew :tool:assembleDebug  # a debug APK
```

Run it on a Light Phone III, or on an Android emulator running Light's LightOS emulator app
([docs/system_app](docs/system_app)). An emulator that feels like an LPIII is 1080 × 1240, 3.92",
API 34, without Google Play Services. [CLAUDE.md](CLAUDE.md) has the architecture notes, and
Light's own guide to building tools is the
[light-sdk README](https://github.com/lightphone/light-sdk#readme) and [docs](docs).

## License

[MIT](LICENSE).
