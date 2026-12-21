package dev.neoneon.flamingo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Games list split into Current Games and Past Games, by the same rule and in the same words as iOS. */
class GamesListSectionsTest {

    private fun game(id: String, status: String) = Game(
        id = id, fen = "f", status = status, createdAt = "x", updatedAt = "y",
        whitePlayerID = "us", blackPlayerID = "them",
    )

    @Test
    fun aMixedListSplitsByWhetherTheGameHasEnded() {
        val games = listOf(
            game("1", "active"),
            game("2", "checkmate"),
            game("3", "waitingForOpponent"),
            game("4", "stalemate"),
            game("5", "timedOut"),
            game("6", "draw"),
            game("7", "resigned"),
        )

        val sections = games.sections()

        // An unknown status is a current game, as on iOS.
        assertEquals(listOf("1", "3", "5"), sections.current.map { it.id })
        assertEquals(listOf("2", "4", "6", "7"), sections.past.map { it.id })
    }

    @Test
    fun eachSectionKeepsTheServersOrder() {
        // The server sends updatedAt descending; neither section re-sorts.
        val games = listOf(
            game("newest", "resigned"),
            game("b", "active"),
            game("c", "draw"),
            game("d", "active"),
            game("oldest", "checkmate"),
        )

        val sections = games.sections()

        assertEquals(listOf("b", "d"), sections.current.map { it.id })
        assertEquals(listOf("newest", "c", "oldest"), sections.past.map { it.id })
    }

    @Test
    fun onlyCurrentGamesLeavePastGamesEmpty() {
        val sections = listOf(game("1", "active"), game("2", "waitingForOpponent")).sections()
        assertEquals(2, sections.current.size)
        assertTrue(sections.past.isEmpty())
    }

    @Test
    fun onlyPastGamesLeaveCurrentGamesEmpty() {
        val sections = listOf(game("1", "checkmate"), game("2", "draw")).sections()
        assertTrue(sections.current.isEmpty())
        assertEquals(2, sections.past.size)
    }

    @Test
    fun noGamesLeaveBothEmpty() {
        val sections = emptyList<Game>().sections()
        assertTrue(sections.current.isEmpty())
        assertTrue(sections.past.isEmpty())
    }

    @Test
    fun everyGameLandsInExactlyOneSection() {
        val games = listOf("active", "checkmate", "Checkmate", "draw", "abandoned", "resigned", "stalemate")
            .mapIndexed { i, status -> game("$i", status) }

        val sections = games.sections()

        assertEquals(games.size, sections.current.size + sections.past.size)
        assertEquals(games.toSet(), (sections.current + sections.past).toSet())
    }

    @Test
    fun theLoadedStateDerivesItsSections() {
        val state = GamesListViewModel.State.Loaded(
            games = listOf(game("1", "checkmate"), game("2", "active")),
            playerId = "us",
        )
        assertEquals(listOf("2"), state.sections.current.map { it.id })
        assertEquals(listOf("1"), state.sections.past.map { it.id })
    }

    @Test
    fun theHeadingsAreIosWordsInTheLightPlatformsCasing() {
        // iOS writes "Current Games" / "Past Games"; LightOS writes its section labels upper-case,
        // as the archive's REMOTE GAMES / LOCAL GAMES are.
        assertEquals("CURRENT GAMES", CURRENT_GAMES_TITLE)
        assertEquals("PAST GAMES", PAST_GAMES_TITLE)
        assertEquals("Current Games".uppercase(), CURRENT_GAMES_TITLE)
        assertEquals("Past Games".uppercase(), PAST_GAMES_TITLE)
    }

    @Test
    fun theNotesAreIosTextWordForWord() {
        assertEquals(
            "No games in progress. Every game you have going is finished \u2014 the ones below are where they ended.",
            NO_CURRENT_GAMES_NOTE,
        )
        assertEquals(
            "No finished games yet. Games that end in checkmate, a draw or a resignation show up here.",
            NO_PAST_GAMES_NOTE,
        )
    }
}
