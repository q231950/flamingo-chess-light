package dev.neoneon.flamingo

// The Games list's two sections, as iOS's `ContentView` has them. The words mirror iOS word for
// word; the casing of the headings follows the Light platform instead — small grey labels are
// upper-case on LightOS, as the archive's REMOTE GAMES / LOCAL GAMES are. (An iOS `List` section
// header shows upper-case on screen too.) The notes are sentences and keep iOS's text exactly,
// em dash included.

/** Heading over the games still being played. iOS: "Current Games". */
const val CURRENT_GAMES_TITLE = "CURRENT GAMES"

/** Heading over the games that have ended. iOS: "Past Games". */
const val PAST_GAMES_TITLE = "PAST GAMES"

/** Stands in for Current Games' rows when every game on the list has ended. */
const val NO_CURRENT_GAMES_NOTE =
    "No games in progress. Every game you have going is finished — the ones below are where they ended."

/** Stands in for Past Games' rows when no game on the list has ended yet. */
const val NO_PAST_GAMES_NOTE =
    "No finished games yet. Games that end in checkmate, a draw or a resignation show up here."

/**
 * The live list split as iOS splits it: still being played, then ended ([isCompleted]). Each keeps
 * the server's order (`updatedAt` descending).
 */
data class GamesSections(val current: List<Game>, val past: List<Game>)

/** Split locally: the server returns one list, and whether a game is still on is on every game. */
fun List<Game>.sections(): GamesSections {
    val (past, current) = partition { it.isCompleted }
    return GamesSections(current = current, past = past)
}
