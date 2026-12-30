package dev.neoneon.flamingo

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Minimal live-wire action exchanged over the WebSocket transport.
 *
 * The game is identified by the socket connection (the gameId is in the path), so
 * it is never repeated in the frame. Only the intent, the acting player and the
 * move delta travel on the wire:
 *
 * `{ "intent": "move", "player": "<uuid>", "lan": "e2e4", "fen": "<pre-move FEN>", "n": 3 }`
 *
 * `lan` is present only for moves. `fen` and `n` travel on every frame, draw/resign
 * included, so the live path writes the same server history as the HTTP one (the iOS
 * companion's `LiveAction(payload:)` does the same — its own KDoc claiming otherwise is
 * stale). For a draw/resign frame `fen` is the current position and `n` is the half-move
 * number the actor would have played next.
 *
 * The server also sends four rematch frames, `{ "intent": "rematchOffer", "player": "<uuid>",
 * "rematch": RematchDTO }`, with no `lan`, `fen` or `n` — see [rematch].
 */
@Serializable
data class LiveAction(
    val intent: String,
    val player: String,
    val lan: String? = null,
    val fen: String? = null,
    val n: Int? = null,
    /**
     * The offer's whole state, on the four rematch frames only — server to client, sent to every
     * connection on the game rematched, the actor's own included. Never sent by this client
     * (rematches go through the signed routes); null, and so left out, on every frame it sends.
     */
    val rematch: Rematch? = null,
) {
    companion object {
        const val INTENT_MOVE = "move"
        const val INTENT_OFFER_DRAW = "offerDraw"
        const val INTENT_ACCEPT_DRAW = "acceptDraw"
        const val INTENT_DECLINE_DRAW = "declineDraw"
        const val INTENT_RESIGN = "resign"

        // Outbound from the server only; `player` is whoever offered (accepted, for an accept).
        const val INTENT_REMATCH_OFFER = "rematchOffer"
        const val INTENT_REMATCH_ACCEPT = "rematchAccept"
        const val INTENT_REMATCH_WITHDRAWN = "rematchWithdrawn"
        const val INTENT_REMATCH_EXPIRED = "rematchExpired"

        val REMATCH_INTENTS = setOf(
            INTENT_REMATCH_OFFER, INTENT_REMATCH_ACCEPT, INTENT_REMATCH_WITHDRAWN, INTENT_REMATCH_EXPIRED,
        )

        val KNOWN_INTENTS = setOf(
            INTENT_MOVE, INTENT_OFFER_DRAW, INTENT_ACCEPT_DRAW, INTENT_DECLINE_DRAW, INTENT_RESIGN,
        ) + REMATCH_INTENTS
    }
}

/** What an inbound socket frame means to the client — see [classifyLiveFrame]. */
internal sealed interface LiveFrame {
    /** One of [LiveAction.KNOWN_INTENTS], decoded: apply it. */
    data class Action(val action: LiveAction) : LiveFrame

    /** An `error` frame, or one that can't be read: re-sync over HTTP. */
    data object Resync : LiveFrame

    /**
     * A well-formed frame whose `intent` this build doesn't know. The server adds outbound
     * intents over time, so it is ignored — not an error, and the connection stays open.
     */
    data class Ignored(val intent: String) : LiveFrame
}

/** The server's rejection frame: `{ "intent": "error", "code": "divergence" | … }`. */
internal const val INTENT_ERROR = "error"

private val liveFrameJson = Json { ignoreUnknownKeys = true }

/**
 * Sorts an inbound text frame, per `neoneon/docs/flamingo-api.md` ("Live socket"):
 *
 * - a JSON object whose `intent` is one of [LiveAction.KNOWN_INTENTS] and which decodes as a
 *   [LiveAction] → [LiveFrame.Action];
 * - the `error` intent (divergence, fen_mismatch, server_error), a known intent that doesn't
 *   decode, or anything that isn't a JSON object with a string `intent` → [LiveFrame.Resync];
 * - any other string `intent` → [LiveFrame.Ignored]. "Clients must ignore a frame whose `intent`
 *   they don't know — not treat it as an error, not drop the connection."
 */
internal fun classifyLiveFrame(text: String): LiveFrame {
    val obj = try {
        liveFrameJson.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: return LiveFrame.Resync
    val intent = (obj["intent"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: return LiveFrame.Resync
    return when (intent) {
        INTENT_ERROR -> LiveFrame.Resync
        in LiveAction.KNOWN_INTENTS -> try {
            LiveFrame.Action(liveFrameJson.decodeFromJsonElement(LiveAction.serializer(), obj))
        } catch (_: SerializationException) {
            LiveFrame.Resync
        } catch (_: IllegalArgumentException) {
            LiveFrame.Resync
        }
        else -> LiveFrame.Ignored(intent)
    }
}

/** An event surfaced by a [LiveTransport] to its consumer. */
sealed interface LiveEvent {
    /** The peer performed an action (move / draw / resign) — apply it live. */
    data class Action(val action: LiveAction) : LiveEvent

    /**
     * The server rejected our last action, or the connection dropped unexpectedly.
     * The consumer should re-sync over HTTP.
     */
    data object NeedsResync : LiveEvent
}

/**
 * Port: the live-move transport the game screen needs from the outside world.
 *
 * Concrete adapters (e.g. [KtorLiveTransport]) implement this over a real
 * WebSocket. The screen/view-model depends only on this interface.
 */
interface LiveTransport {
    /** Inbound events. Collect once for the lifetime of the screen. */
    val events: Flow<LiveEvent>

    /** Opens a live connection for [gameId], identifying the local [playerId]. */
    suspend fun connect(gameId: String, playerId: String)

    /** Closes the connection (e.g. when backgrounded). Safe to call when disconnected. */
    suspend fun disconnect()

    /** Sends a local action to the peer(s) via the server, which persists it. */
    suspend fun send(action: LiveAction)

    /** Releases the underlying client. Call from `onCleared`. */
    fun close()
}
