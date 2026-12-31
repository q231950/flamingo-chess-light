package dev.neoneon.flamingo

import dev.neoneon.chesskit.Piece
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * The rematch offer made on a game — neoneon's `RematchDTO`, `Game.rematch` on the wire and the
 * `rematch` of a rematch socket frame. See `neoneon/docs/flamingo-api.md`, "Rematch".
 *
 * One offer per game, keyed by the game being rematched. [gameID] is the rematch game, set only
 * once the offer is accepted. Dates stay ISO-8601 strings, as on [Game]; [effectiveStatus] reads
 * [expiresAt].
 */
@Serializable
data class Rematch(
    /** `offered | accepted | cancelled | expired`; read through [effectiveStatus]. */
    val status: String,
    val offeredByPlayerID: String,
    val gameID: String? = null,
    val createdAt: String,
    val expiresAt: String,
    val respondedAt: String? = null,
)

/**
 * A rematch offer's state as the client acts on it. [Unknown] is a status a later server may add:
 * nothing is offered for it.
 */
internal enum class RematchStatus {
    Offered,
    Accepted,
    Cancelled,
    Expired,
    Unknown,
}

private fun String.toInstantOrNull(): Instant? =
    try {
        Instant.parse(this)
    } catch (_: DateTimeParseException) {
        null
    }

/**
 * The status, with an `offered` whose [Rematch.expiresAt] has passed read as [RematchStatus.Expired]:
 * the server serves it so too, but a list fetched earlier goes stale. An `expiresAt` that doesn't
 * parse leaves the server's word standing (it refuses an expired accept with 410 anyway).
 */
internal fun Rematch.effectiveStatus(now: Instant): RematchStatus = when (status) {
    "offered" -> {
        val deadline = expiresAt.toInstantOrNull()
        if (deadline != null && !deadline.isAfter(now)) RematchStatus.Expired else RematchStatus.Offered
    }
    "accepted" -> RematchStatus.Accepted
    "cancelled" -> RematchStatus.Cancelled
    "expired" -> RematchStatus.Expired
    else -> RematchStatus.Unknown
}

/** An offer that can still be accepted: `offered` and not past its deadline. */
internal fun Rematch?.isOpen(now: Instant): Boolean = this?.effectiveStatus(now) == RematchStatus.Offered

/**
 * Whether this game carries a rematch offer that can still be accepted — the **Rematch Offered**
 * label in the games list and the archive. The same for both players, whoever offered, and a
 * dismissal (which the server never hears of) doesn't hide it.
 */
fun Game.hasOpenRematchOffer(now: Instant = Instant.now()): Boolean = rematch.isOpen(now)

/**
 * The words for an open offer, the same on every client (the person's decision, pinned in
 * `neoneon/docs/flamingo-api.md`): the label both lists show under a game with an open offer, for
 * both players, and the greyed item the player who offered sees in the actions pane.
 */
const val REMATCH_OFFERED_LABEL = "Rematch Offered"

/** The action that withdraws our own open offer — exactly these words, as on every client. */
const val WITHDRAW_REMATCH_LABEL = "Withdraw Rematch"

/**
 * What the game's actions pane offers for a rematch — the table under "How a client picks the
 * action-menu item" in `neoneon/docs/flamingo-api.md`. There is no Dismiss item: dismissing only
 * closes the prompt.
 */
internal sealed interface RematchAction {
    /** Not a game that can be rematched (still on, an open seat, iMessage, not ours). */
    data object None : RematchAction

    /** **Rematch**: nothing offered yet, or the last offer was withdrawn or expired. */
    data object Offer : RematchAction

    /** **Rematch Offered** (greyed) and **Withdraw Rematch**: our own offer is open. */
    data object Requested : RematchAction

    /** **Accept rematch**: the opponent's offer is open. */
    data object Accept : RematchAction

    /** **Go to rematch**: the offer was accepted and [gameId] is the new game. */
    data class GoTo(val gameId: String) : RematchAction
}

/** `gameOrigin` of a game made in iMessage, which can't be rematched. */
internal const val IMESSAGE_ORIGIN = "iMessage"

/**
 * Picks the rematch item ([RematchAction]), in the contract's order. [isFinished] is the server's finished — the
 * same gate as archiving ([GameOutcome.isRecordedByServer]); draws only chesskit finds stay
 * `active` on the server, which would refuse the offer. Ids compare through [samePlayer].
 */
internal fun pickRematchAction(
    isFinished: Boolean,
    gameOrigin: String?,
    whitePlayerId: String?,
    blackPlayerId: String?,
    playerId: String?,
    rematch: Rematch?,
    now: Instant,
): RematchAction {
    if (!isFinished || gameOrigin == IMESSAGE_ORIGIN) return RematchAction.None
    if (whitePlayerId == null || blackPlayerId == null || samePlayer(whitePlayerId, blackPlayerId)) {
        return RematchAction.None
    }
    if (!samePlayer(playerId, whitePlayerId) && !samePlayer(playerId, blackPlayerId)) return RematchAction.None
    if (rematch == null) return RematchAction.Offer
    return when (rematch.effectiveStatus(now)) {
        RematchStatus.Cancelled, RematchStatus.Expired -> RematchAction.Offer
        RematchStatus.Offered ->
            if (samePlayer(rematch.offeredByPlayerID, playerId)) RematchAction.Requested else RematchAction.Accept
        RematchStatus.Accepted -> rematch.gameID?.let { RematchAction.GoTo(it) } ?: RematchAction.None
        RematchStatus.Unknown -> RematchAction.None
    }
}

/**
 * The later of two views of the same offer. `GET /flamingo/games/:id` is cached for 5 s, so a
 * re-fetch right after an offer, accept or withdraw can hand back the state before it; the route
 * responses and socket frames are the fresh ones. An offer only moves forward in time — made, then
 * accepted / withdrawn / expired, then perhaps made again — so the one whose latest timestamp is
 * later wins, and on a tie the one that has moved on from `offered`. A known offer is never
 * replaced by none: offers are never deleted.
 */
internal fun newerRematch(held: Rematch?, fetched: Rematch?): Rematch? {
    if (held == null) return fetched
    if (fetched == null) return held
    val heldAt = held.lastChange()
    val fetchedAt = fetched.lastChange()
    return when {
        heldAt == null || fetchedAt == null -> fetched
        fetchedAt.isAfter(heldAt) -> fetched
        heldAt.isAfter(fetchedAt) -> held
        held.status != "offered" && fetched.status == "offered" -> held
        else -> fetched
    }
}

private fun Rematch.lastChange(): Instant? {
    val created = createdAt.toInstantOrNull() ?: return null
    val responded = respondedAt?.toInstantOrNull() ?: return created
    return if (responded.isAfter(created)) responded else created
}

/** The colour the other side of a rematch plays: colours always switch from the game rematched. */
internal fun Piece.Color.inRematch(): Piece.Color = opposite

/**
 * How long an offer stays open, for the accept / dismiss screen: "Open for 23 more hours". Null
 * once it has expired, or for a deadline that doesn't parse.
 */
internal fun rematchTimeLeft(expiresAt: String?, now: Instant): String? {
    val deadline = expiresAt?.toInstantOrNull() ?: return null
    val seconds = deadline.epochSecond - now.epochSecond
    return when {
        seconds <= 0 -> null
        seconds < 60 -> "Open for less than a minute"
        seconds < 3600 -> (seconds / 60).let { if (it == 1L) "Open for 1 more minute" else "Open for $it more minutes" }
        else -> (seconds / 3600).let { if (it == 1L) "Open for 1 more hour" else "Open for $it more hours" }
    }
}

// MARK: Errors

/** Which rematch route a refusal answered: `no_open_offer` means something different for each. */
internal enum class RematchCall { Offer, Accept, Withdraw }

/**
 * A rematch route's refusal, keeping [status] and the machine-readable [code] so callers can tell
 * one worth retrying ([isWorthRetrying]) from one to report; [message] is [rematchErrorMessage].
 */
internal class RematchRefusal(
    val status: Int,
    val code: String?,
    call: RematchCall,
) : IllegalStateException(rematchErrorMessage(status, code, call)) {
    /**
     * The offer changed while the request ran (`offer_changed`), or the signing nonce was already
     * used (a 409 with no code). Both mean "try again with a fresh nonce", which every signed
     * request gets anyway.
     */
    val isWorthRetrying: Boolean
        get() = status == 409 && (code == null || code == "offer_changed")
}

@Serializable
private data class RematchErrorBody(val code: String? = null)

private val rematchErrorJson = Json { ignoreUnknownKeys = true }

/** The machine-readable `code` of a rematch refusal, or null for a body without one. */
internal fun rematchErrorCode(body: String): String? =
    try {
        rematchErrorJson.decodeFromString(RematchErrorBody.serializer(), body).code
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

/**
 * A short message for a refused rematch call, for the game screen's nav bar and the accept screen.
 * Branches on the server's `code`, never its `reason`; statuses without a code fall back on the
 * status alone, as the archive and delete messages do. `no_open_offer` depends on [call]: for an
 * accept the offer is gone (never made, or withdrawn); for a withdraw there is none open (never
 * made, or already accepted — the game screen re-reads it, so it then shows Go to rematch).
 */
internal fun rematchErrorMessage(status: Int, code: String?, call: RematchCall): String = when (code) {
    "not_seated" -> "Not your game"
    "wrong_player" -> "Not your offer to answer"
    "not_finished" -> "Game isn't over yet"
    "no_opponent" -> "No opponent to play"
    "game_deleted" -> "You deleted this game"
    "no_open_offer" -> when (call) {
        RematchCall.Accept -> "Rematch offer was withdrawn"
        RematchCall.Withdraw -> "No open offer to withdraw"
        RematchCall.Offer -> "No open rematch offer"
    }
    "offer_changed" -> "Offer changed, try again"
    "offer_expired" -> "Rematch offer expired"
    "imessage_game" -> "Not for iMessage games"
    else -> when (status) {
        401 -> "Couldn't verify this device"
        404 -> "Game not found"
        409 -> "Offer changed, try again"
        else -> "Rematch failed ($status)"
    }
}

/**
 * Runs a rematch [call], and once more if it was refused with one worth retrying
 * ([RematchRefusal.isWorthRetrying]): the contract's answer to `offer_changed` and to a reused
 * nonce is "refetch and try again". [beforeRetry] does the refetch and says whether the call still
 * makes sense; false leaves the first refusal standing. Never more than one retry.
 */
internal suspend fun <T> retryingOnceIfChanged(
    call: suspend () -> Result<T>,
    beforeRetry: suspend () -> Boolean = { true },
): Result<T> {
    val first = call()
    val refusal = first.exceptionOrNull() as? RematchRefusal ?: return first
    if (!refusal.isWorthRetrying || !beforeRetry()) return first
    return call()
}

// MARK: Copy

/** The game screen's prompt for the opponent's open offer; hand-broken to fit the width. */
internal fun rematchPromptMessage(myColorInRematch: Piece.Color): String =
    "Your opponent wants a rematch.\nYou'd play ${myColorInRematch.name}."

/** The game screen's news that the opponent accepted our offer while we watched. */
internal fun rematchAcceptedMessage(myColorInRematch: Piece.Color): String =
    if (myColorInRematch == Piece.Color.white) {
        "Your opponent accepted.\nYou play white: your move."
    } else {
        "Your opponent accepted.\nYou play black."
    }
