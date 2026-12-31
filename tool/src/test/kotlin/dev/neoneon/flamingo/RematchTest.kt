package dev.neoneon.flamingo

import dev.neoneon.chesskit.Board
import dev.neoneon.chesskit.Piece
import dev.neoneon.chesskit.Position
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Rematch on the Light Phone: the wire shapes, the action-pane table and label from
 * `neoneon/docs/flamingo-api.md` ("Rematch"), error messages, pushes, and the game screen's state.
 */
class RematchTest {

    private val json = Json { ignoreUnknownKeys = true }

    // This client mints lowercase ids; the server echoes them uppercase.
    private val me = "96596872-5fe3-4574-8684-aca1047afa23"
    private val meUpper = "96596872-5FE3-4574-8684-ACA1047AFA23"
    private val them = "AB98F326-AA39-4F83-8E15-EA8ECABBFC05"
    private val gameId = "2A787C32-1B4E-4F0A-9C3D-5E6F7A8B9C0D"
    private val newGameId = "DDDDDDDD-0000-0000-0000-000000000004"

    private val now = Instant.parse("2026-12-30T15:00:00Z")

    private fun offer(
        by: String = them,
        status: String = "offered",
        createdAt: String = "2026-12-30T14:00:00Z",
        expiresAt: String = "2026-12-31T14:00:00Z",
        gameID: String? = null,
        respondedAt: String? = null,
    ) = Rematch(
        status = status,
        offeredByPlayerID = by,
        gameID = gameID,
        createdAt = createdAt,
        expiresAt = expiresAt,
        respondedAt = respondedAt,
    )

    private fun action(
        rematch: Rematch?,
        isFinished: Boolean = true,
        gameOrigin: String? = "lightPhone",
        white: String? = meUpper,
        black: String? = them,
        playerId: String? = me,
    ) = pickRematchAction(isFinished, gameOrigin, white, black, playerId, rematch, now)

    @AfterTest
    fun clearPosted() {
        PostedNotification.clear()
    }

    // MARK: Decoding

    @Test
    fun decodesAGameWithAnOffer() {
        val body = """{"id":"$gameId","fen":"f","status":"checkmate","createdAt":"x","updatedAt":"y",""" +
            """"whitePlayerID":"$meUpper","blackPlayerID":"$them","gameOrigin":"lightPhone",""" +
            """"rematchOfGameID":null,"rematch":{"status":"offered","offeredByPlayerID":"$them",""" +
            """"gameID":null,"createdAt":"2026-12-30T14:00:00Z","expiresAt":"2026-12-31T14:00:00Z",""" +
            """"respondedAt":null}}"""

        val game = json.decodeFromString<Game>(body)

        assertEquals("lightPhone", game.gameOrigin)
        assertNull(game.rematchOfGameID)
        assertEquals(offer(), game.rematch)
    }

    @Test
    fun aGameFromAnOlderServerHasNoRematch() {
        val body = """{"id":"g","fen":"f","status":"checkmate","createdAt":"x","updatedAt":"y"}"""

        val game = json.decodeFromString<Game>(body)

        assertNull(game.rematch)
        assertNull(game.rematchOfGameID)
        assertNull(game.gameOrigin)
        assertFalse(game.hasOpenRematchOffer(now))
    }

    @Test
    fun decodesTheRouteResponse() {
        val game = """{"id":"$gameId","fen":"f","status":"resigned","createdAt":"x","updatedAt":"y"}"""
        val rematchGame = """{"id":"$newGameId","fen":"f","status":"active","createdAt":"x","updatedAt":"y",""" +
            """"whitePlayerID":"$them","blackPlayerID":"$meUpper","rematchOfGameID":"$gameId","rematch":null}"""

        val accepted = json.decodeFromString<RematchResult>("""{"game":$game,"rematchGame":$rematchGame}""")
        val offered = json.decodeFromString<RematchResult>("""{"game":$game,"rematchGame":null}""")

        assertEquals(newGameId, accepted.rematchGame?.id)
        assertEquals(gameId, accepted.rematchGame?.rematchOfGameID)
        assertNull(offered.rematchGame)
    }

    // MARK: Status and expiry

    @Test
    fun anOfferPastItsDeadlineIsExpired() {
        assertEquals(RematchStatus.Offered, offer().effectiveStatus(now))
        assertEquals(RematchStatus.Expired, offer(expiresAt = "2026-12-30T15:00:00Z").effectiveStatus(now))
        assertEquals(RematchStatus.Expired, offer(expiresAt = "2026-12-30T14:59:59Z").effectiveStatus(now))
    }

    @Test
    fun readsEveryStatusAndFallsBackOnAnUnknownOne() {
        assertEquals(RematchStatus.Accepted, offer(status = "accepted").effectiveStatus(now))
        assertEquals(RematchStatus.Cancelled, offer(status = "cancelled").effectiveStatus(now))
        assertEquals(RematchStatus.Expired, offer(status = "expired").effectiveStatus(now))
        assertEquals(RematchStatus.Unknown, offer(status = "declined").effectiveStatus(now))
    }

    @Test
    fun anUnreadableDeadlineLeavesTheServersWord() {
        assertEquals(RematchStatus.Offered, offer(expiresAt = "tomorrow").effectiveStatus(now))
    }

    // MARK: The label

    @Test
    fun theLabelShowsForBothPlayersWhileTheOfferIsOpen() {
        fun game(rematch: Rematch?) = Game(
            id = gameId, fen = "f", status = "checkmate", createdAt = "x", updatedAt = "y",
            whitePlayerID = meUpper, blackPlayerID = them, rematch = rematch,
        )
        assertTrue(game(offer(by = them)).hasOpenRematchOffer(now))
        assertTrue(game(offer(by = meUpper)).hasOpenRematchOffer(now))
        assertFalse(game(null).hasOpenRematchOffer(now))
        assertFalse(game(offer(expiresAt = "2026-12-30T14:00:00Z")).hasOpenRematchOffer(now))
        listOf("accepted", "cancelled", "expired").forEach { status ->
            assertFalse(game(offer(status = status)).hasOpenRematchOffer(now), status)
        }
    }

    // MARK: The action pane's table

    @Test
    fun noneForGamesThatCannotBeRematched() {
        assertEquals(RematchAction.None, action(rematch = null, isFinished = false))
        assertEquals(RematchAction.None, action(rematch = null, gameOrigin = "iMessage"))
        assertEquals(RematchAction.None, action(rematch = null, black = null))
        assertEquals(RematchAction.None, action(rematch = null, white = null))
        assertEquals(RematchAction.None, action(rematch = null, black = meUpper))
        assertEquals(RematchAction.None, action(rematch = null, playerId = "someone-else"))
        assertEquals(RematchAction.None, action(rematch = null, playerId = null))
    }

    @Test
    fun rematchWhenNothingIsOpen() {
        assertEquals(RematchAction.Offer, action(rematch = null))
        assertEquals(RematchAction.Offer, action(rematch = null, gameOrigin = null))
        assertEquals(RematchAction.Offer, action(rematch = offer(status = "cancelled")))
        assertEquals(RematchAction.Offer, action(rematch = offer(status = "expired")))
        assertEquals(RematchAction.Offer, action(rematch = offer(expiresAt = "2026-12-30T14:00:00Z")))
    }

    @Test
    fun ourOwnOpenOfferCanBeWithdrawnWhateverTheCase() {
        assertEquals(RematchAction.Requested, action(rematch = offer(by = meUpper)))
        assertEquals(RematchAction.Requested, action(rematch = offer(by = me)))
    }

    @Test
    fun theOpponentsOpenOfferCanBeAccepted() {
        assertEquals(RematchAction.Accept, action(rematch = offer(by = them)))
        // From either seat.
        assertEquals(RematchAction.Accept, action(rematch = offer(by = them), white = them, black = meUpper))
    }

    @Test
    fun anAcceptedOfferGoesToTheNewGame() {
        assertEquals(
            RematchAction.GoTo(newGameId),
            action(rematch = offer(status = "accepted", gameID = newGameId)),
        )
        assertEquals(RematchAction.None, action(rematch = offer(status = "accepted", gameID = null)))
        assertEquals(RematchAction.None, action(rematch = offer(status = "declined")))
    }

    // MARK: Stale reads

    @Test
    fun aStaleReadNeverUndoesANewerState() {
        val offered = offer()
        val accepted = offer(status = "accepted", gameID = newGameId, respondedAt = "2026-12-30T14:30:00Z")
        val withdrawnAtOnce = offer(status = "cancelled", respondedAt = "2026-12-30T14:00:00Z")

        assertEquals(accepted, newerRematch(held = accepted, fetched = offered))
        assertEquals(accepted, newerRematch(held = offered, fetched = accepted))
        // Same second: the one that has moved on from `offered` wins.
        assertEquals(withdrawnAtOnce, newerRematch(held = withdrawnAtOnce, fetched = offered))
        assertEquals(offered, newerRematch(held = null, fetched = offered))
        assertEquals(offered, newerRematch(held = offered, fetched = null))
        assertNull(newerRematch(held = null, fetched = null))
    }

    @Test
    fun anOfferMadeAgainReplacesTheOneBefore() {
        val withdrawn = offer(by = meUpper, status = "cancelled", respondedAt = "2026-12-30T14:10:00Z")
        val again = offer(by = them, createdAt = "2026-12-30T14:20:00Z", expiresAt = "2026-12-31T14:20:00Z")

        assertEquals(again, newerRematch(held = withdrawn, fetched = again))
    }

    // MARK: Copy

    @Test
    fun saysHowLongAnOfferStaysOpen() {
        assertEquals("Open for 23 more hours", rematchTimeLeft("2026-12-31T14:00:00Z", now))
        assertEquals("Open for 1 more hour", rematchTimeLeft("2026-12-30T16:30:00Z", now))
        assertEquals("Open for 40 more minutes", rematchTimeLeft("2026-12-30T15:40:00Z", now))
        assertEquals("Open for 1 more minute", rematchTimeLeft("2026-12-30T15:01:30Z", now))
        assertEquals("Open for less than a minute", rematchTimeLeft("2026-12-30T15:00:30Z", now))
        assertNull(rematchTimeLeft("2026-12-30T15:00:00Z", now))
        assertNull(rematchTimeLeft("never", now))
        assertNull(rematchTimeLeft(null, now))
    }

    @Test
    fun theAcceptScreenSaysWhoWhatAndHowLong() {
        val push = RematchOfferPush(
            gameId = gameId, opponentName = "blueberry764", offeredByPlayerId = them,
            color = "white", expiresAt = "2026-12-31T14:00:00Z",
        )

        assertEquals(
            "blueberry764\nwants a rematch.\nYou'd play white.\nOpen for 23 more hours.",
            rematchOfferMessage(push, now),
        )
        assertEquals("blueberry764\nwants a rematch.", rematchOfferMessage(push.copy(color = null, expiresAt = null), now))
    }

    @Test
    fun thePromptsNameTheColourInLowerCaseAndFitTheScreen() {
        val messages = listOf(
            rematchPromptMessage(Piece.Color.white),
            rematchPromptMessage(Piece.Color.black),
            rematchAcceptedMessage(Piece.Color.white),
            rematchAcceptedMessage(Piece.Color.black),
        )
        assertEquals("Your opponent wants a rematch.\nYou'd play white.", messages[0])
        messages.forEach { message ->
            message.lines().forEach { assertTrue(it.length <= 30, "\"$it\" is ${it.length} characters") }
        }
    }

    @Test
    fun coloursSwitch() {
        assertEquals(Piece.Color.black, Piece.Color.white.inRematch())
        assertEquals(Piece.Color.white, Piece.Color.black.inRematch())
    }

    // MARK: Errors

    @Test
    fun readsTheErrorCode() {
        assertEquals("no_open_offer", rematchErrorCode("""{"error":true,"code":"no_open_offer","reason":"…"}"""))
        assertNull(rematchErrorCode("""{"error":true,"reason":"Unauthorized"}"""))
        assertNull(rematchErrorCode("<html>Bad gateway</html>"))
        assertNull(rematchErrorCode(""))
    }

    @Test
    fun everyCodeHasAShortPlainMessage() {
        val byCode = mapOf(
            "not_seated" to 403, "wrong_player" to 403, "not_finished" to 409, "no_opponent" to 409,
            "game_deleted" to 409, "no_open_offer" to 409, "offer_changed" to 409, "offer_expired" to 410,
            "imessage_game" to 422,
        )
        RematchCall.entries.forEach { call ->
            val messages = byCode.map { (code, status) -> rematchErrorMessage(status, code, call) }

            assertEquals(byCode.size, messages.toSet().size, "every code says something different")
            messages.forEach { assertTrue(it.length <= 30, "\"$it\" is too long for the nav bar") }
        }
        assertEquals("Rematch offer expired", rematchErrorMessage(410, "offer_expired", RematchCall.Accept))
    }

    @Test
    fun noOpenOfferSaysWhatItMeansForEachCall() {
        // Accept: never made, or withdrawn. Withdraw: never made, or already accepted (the screen
        // then re-reads the game, so it shows Go to rematch).
        assertEquals("Rematch offer was withdrawn", rematchErrorMessage(409, "no_open_offer", RematchCall.Accept))
        assertEquals("No open offer to withdraw", rematchErrorMessage(409, "no_open_offer", RematchCall.Withdraw))
    }

    @Test
    fun statusesWithoutACodeFallBack() {
        val call = RematchCall.Offer
        assertEquals("Couldn't verify this device", rematchErrorMessage(401, null, call))
        assertEquals("Game not found", rematchErrorMessage(404, null, call))
        // A reused nonce reads like a changed offer: both mean try again.
        assertEquals("Offer changed, try again", rematchErrorMessage(409, null, call))
        assertEquals("Offer changed, try again", rematchErrorMessage(409, "offer_changed", call))
        assertEquals("Rematch failed (500)", rematchErrorMessage(500, null, call))
        assertEquals("Rematch failed (500)", rematchErrorMessage(500, "something_new", call))
    }

    // MARK: Retrying a changed offer

    private val changed = RematchRefusal(409, "offer_changed", RematchCall.Accept)
    private val nonceReused = RematchRefusal(409, null, RematchCall.Accept)
    private val gone = RematchRefusal(409, "no_open_offer", RematchCall.Accept)

    @Test
    fun onlyAChangedOfferOrAReusedNonceIsWorthRetrying() {
        assertTrue(changed.isWorthRetrying)
        assertTrue(nonceReused.isWorthRetrying)
        assertFalse(gone.isWorthRetrying)
        assertFalse(RematchRefusal(410, "offer_expired", RematchCall.Accept).isWorthRetrying)
        assertFalse(RematchRefusal(500, null, RematchCall.Accept).isWorthRetrying)
    }

    @Test
    fun retriesOnceAfterRefetchingAndReturnsTheSecondAnswer() = runBlocking<Unit> {
        val answers = ArrayDeque(listOf(Result.failure<String>(changed), Result.success("accepted")))
        var calls = 0
        var refetches = 0

        val result = retryingOnceIfChanged(
            call = { calls++; answers.removeFirst() },
            beforeRetry = { refetches++; true },
        )

        assertEquals("accepted", result.getOrNull())
        assertEquals(2, calls)
        assertEquals(1, refetches)
    }

    @Test
    fun neverRetriesTwice() = runBlocking<Unit> {
        var calls = 0

        val result = retryingOnceIfChanged<String>(call = { calls++; Result.failure(nonceReused) })

        assertEquals(2, calls)
        assertEquals("Offer changed, try again", result.exceptionOrNull()?.message)
    }

    @Test
    fun doesNotRetryOtherRefusalsOrSuccess() = runBlocking<Unit> {
        var calls = 0
        retryingOnceIfChanged<String>(call = { calls++; Result.failure(gone) })
        retryingOnceIfChanged(call = { calls++; Result.success("ok") })
        retryingOnceIfChanged<String>(call = { calls++; Result.failure(IllegalStateException("offline")) })

        assertEquals(3, calls)
    }

    @Test
    fun aRefetchThatShowsTheOfferMovedOnStopsTheRetry() = runBlocking<Unit> {
        var calls = 0

        val result = retryingOnceIfChanged<String>(
            call = { calls++; Result.failure(changed) },
            beforeRetry = { false },
        )

        assertEquals(1, calls)
        assertEquals(changed, result.exceptionOrNull())
    }

    // MARK: The words

    @Test
    fun usesTheWordsEveryClientShares() {
        assertEquals("Rematch Offered", REMATCH_OFFERED_LABEL)
        assertEquals("Withdraw Rematch", WITHDRAW_REMATCH_LABEL)
    }

    // MARK: Pushes

    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8)

    private val offerPushBody =
        """{"body":"wants a rematch — you'd play white","color":"white","expiresAt":"2026-12-31T14:00:00Z",""" +
            """"gameID":"$gameId","kind":"rematchOffer","n":0,"offeredByPlayerID":"$them","title":"blueberry764"}"""

    @Test
    fun decodesTheOfferPushIntoTheAcceptScreen() {
        val push = assertNotNull(decodeFlamingoPush(bytes(offerPushBody)))

        assertTrue(shouldPost(push, openGameId = null, notificationsEnabled = true))
        assertEquals(
            RematchOfferPush(
                gameId = gameId, opponentName = "blueberry764", offeredByPlayerId = them,
                color = "white", expiresAt = "2026-12-31T14:00:00Z",
            ),
            push.toRematchOffer(),
        )
    }

    @Test
    fun onlyAnOfferOpensTheAcceptScreen() {
        PostedNotification.push = FlamingoPush(gameID = gameId, n = 3, kind = "move", title = "t", body = "b")
        assertNull(PostedNotification.rematchOffer)

        PostedNotification.push = decodeFlamingoPush(bytes(offerPushBody))
        assertEquals(gameId, PostedNotification.rematchOffer?.gameId)

        PostedNotification.clear()
        assertNull(PostedNotification.rematchOffer)
    }

    @Test
    fun postsTheAcceptAndTheExpiry() {
        val accept = """{"body":"accepted your rematch — your move","gameID":"$newGameId","kind":"rematchAccept",""" +
            """"n":0,"rematchOfGameID":"$gameId","title":"blueberry764"}"""
        val expired = """{"body":"didn't accept your rematch in time — the request expired","gameID":"$gameId",""" +
            """"kind":"rematchExpired","n":0,"title":"blueberry764"}"""

        listOf(accept, expired).forEach { body ->
            val push = assertNotNull(decodeFlamingoPush(bytes(body)), body)
            assertTrue(shouldPost(push, openGameId = null, notificationsEnabled = true), body)
        }
        assertEquals(gameId, decodeFlamingoPush(bytes(accept))?.rematchOfGameID)
    }

    @Test
    fun anAcceptIsNotPostedWhileTheGameItRematchesIsOpen() {
        val accept = FlamingoPush(
            gameID = newGameId, n = 0, kind = "rematchAccept", title = "t", body = "b", rematchOfGameID = gameId,
        )

        assertFalse(shouldNotify(accept, openGameId = gameId.lowercase()))
        assertFalse(shouldNotify(accept, openGameId = newGameId))
        assertTrue(shouldNotify(accept, openGameId = "some-other-game"))
    }

    @Test
    fun aWithdrawalTakesDownOnlyThatGamesOffer() {
        val withdrawal = FlamingoPush(gameID = gameId, n = 0, kind = "rematchWithdrawn", title = "", body = "")
        val offerHere = assertNotNull(decodeFlamingoPush(bytes(offerPushBody)))
        val offerElsewhere = offerHere.copy(gameID = newGameId)
        val moveHere = offerHere.copy(kind = "move")

        assertTrue(shouldCancelOnWithdrawal(offerHere, withdrawal))
        assertTrue(shouldCancelOnWithdrawal(offerHere, withdrawal.copy(gameID = gameId.lowercase())))
        assertFalse(shouldCancelOnWithdrawal(offerElsewhere, withdrawal))
        assertFalse(shouldCancelOnWithdrawal(moveHere, withdrawal))
        assertFalse(shouldCancelOnWithdrawal(null, withdrawal))
        // And the withdrawal itself is never shown.
        assertFalse(shouldPost(withdrawal, openGameId = null, notificationsEnabled = true))
    }

    // MARK: The game screen's state

    private fun finishedGame(rematch: Rematch?, isLoading: Boolean = false) = GameViewViewModel.State(
        position = Position.standard,
        localColor = Piece.Color.white,
        isLoading = isLoading,
        playerId = me,
        whitePlayerId = meUpper,
        blackPlayerId = them,
        outcome = GameOutcome.Checkmate(Piece.Color.white),
        gameOrigin = "lightPhone",
        rematch = rematch,
    )

    @Test
    fun theGameScreenFollowsTheTable() {
        assertEquals(RematchAction.Offer, finishedGame(null).rematchAction(now))
        assertEquals(RematchAction.Accept, finishedGame(offer(by = them)).rematchAction(now))
        assertEquals(RematchAction.Requested, finishedGame(offer(by = meUpper)).rematchAction(now))
        assertEquals(
            RematchAction.GoTo(newGameId),
            finishedGame(offer(status = "accepted", gameID = newGameId)).rematchAction(now),
        )
    }

    @Test
    fun theGameScreenOffersNothingBeforeLoadingOrWhileTheGameIsOn() {
        assertEquals(RematchAction.None, finishedGame(null, isLoading = true).rematchAction(now))
        assertEquals(RematchAction.None, finishedGame(null).copy(outcome = null).rematchAction(now))
        // A draw only chesskit sees stays `active` on the server, which would refuse the offer.
        val repetition = GameOutcome.Drawn(Board.State.DrawReason.repetition)
        assertEquals(RematchAction.None, finishedGame(null).copy(outcome = repetition).rematchAction(now))
    }

    @Test
    fun theGameScreensRematchColourIsTheOtherOne() {
        assertEquals(Piece.Color.black, finishedGame(null).rematchColor)
        assertEquals(Piece.Color.white, finishedGame(null).copy(localColor = Piece.Color.black).rematchColor)
    }
}
