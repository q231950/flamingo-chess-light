package dev.neoneon.flamingo

import com.thelightphone.sdk.SealedLightContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * What neoneon pushes to a Light Phone when the opponent moves or acts — the body of the
 * UnifiedPush message, as `ToolEntryPoint.onPushNotification` receives it. Plain JSON, the same
 * values as the iOS APNs payload without `aps` (see `neoneon/docs/flamingo-api.md`, "The push,
 * Light Phone").
 *
 * [title] and [body] are ready-made English copy ("blueberry764" / "played Nf3"); route on
 * [gameID] and [kind], never on the text.
 *
 * Decoding is deliberately loose about [kind]: any string decodes, and whether the push becomes a
 * notification is decided afterwards ([shouldPost]), so a kind the server adds later is dropped
 * quietly instead of failing the decode or being shown generically.
 */
@Serializable
data class FlamingoPush(
    /** Upper-case UUID: compare with [sameGame], as this client may hold the id lowercase. */
    val gameID: String,
    /**
     * The recorded row's moveNumber — the socket frame's `n` for the same event. Events that are
     * not moves (rematch pushes) send `0`; it is never read as a move here.
     */
    val n: Int,
    /** See [FlamingoPushKind]; any other value decodes but is never posted. */
    val kind: String,
    val title: String,
    val body: String,
    // Extra keys on the rematch kinds only (see `neoneon/docs/flamingo-api.md`, "Rematch pushes").
    // rematchOffer: whose offer it is, when it lapses, and the colour this player would play.
    val offeredByPlayerID: String? = null,
    val expiresAt: String? = null,
    val color: String? = null,
    // rematchAccept: the game rematched; [gameID] is then the new game.
    val rematchOfGameID: String? = null,
)

// Unknown keys are ignored so the server can add fields without breaking a released tool.
private val pushJson = Json { ignoreUnknownKeys = true }

/**
 * Reads a push body, or null for anything that isn't a Flamingo event: not UTF-8 JSON, a field
 * missing or of the wrong type, or a blank game id. A malformed push is dropped, never a crash.
 */
internal fun decodeFlamingoPush(data: ByteArray): FlamingoPush? {
    val push = try {
        pushJson.decodeFromString(FlamingoPush.serializer(), data.decodeToString())
    } catch (_: SerializationException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    return push.takeIf { it.gameID.isNotBlank() }
}

/**
 * The push kinds this build posts a notification for: the five socket `intent` names. The server
 * adds kinds over time (see `neoneon/docs/flamingo-api.md`, "Route on `kind`, and ignore a `kind`
 * you don't know"), some of them silent with an empty title and body, so anything not listed here
 * is ignored rather than shown with stand-in copy.
 */
internal object FlamingoPushKind {
    const val MOVE = "move"
    const val OFFER_DRAW = "offerDraw"
    const val ACCEPT_DRAW = "acceptDraw"
    const val DECLINE_DRAW = "declineDraw"
    const val RESIGN = "resign"

    /** To the recipient; [FlamingoPush.gameID] is the game rematched. Opens [RematchOfferScreen]. */
    const val REMATCH_OFFER = "rematchOffer"

    /** To the player who offered; [FlamingoPush.gameID] is the new game. */
    const val REMATCH_ACCEPT = "rematchAccept"

    /**
     * To the recipient, silent: empty title and body. Never posted; it only takes down the offer's
     * notification if that is the one showing (see [shouldCancelOnWithdrawal]).
     */
    const val REMATCH_WITHDRAWN = "rematchWithdrawn"

    /** To the player who offered: the opponent didn't accept in time. */
    const val REMATCH_EXPIRED = "rematchExpired"

    val NOTIFYING: Set<String> = setOf(
        MOVE, OFFER_DRAW, ACCEPT_DRAW, DECLINE_DRAW, RESIGN,
        REMATCH_OFFER, REMATCH_ACCEPT, REMATCH_EXPIRED,
    )
}

/** Whether this build knows [FlamingoPush.kind] well enough to show it. Exact, case-sensitive. */
internal val FlamingoPush.isKnownKind: Boolean
    get() = kind in FlamingoPushKind.NOTIFYING

/** Whether there is anything to show: a push with both title and body blank never notifies. */
internal val FlamingoPush.hasCopy: Boolean
    get() = title.isNotBlank() || body.isNotBlank()

/**
 * The notification's title: the opponent's name, or a stand-in if the server sent none. Only
 * reached for a known kind with some copy ([shouldPost]).
 */
internal val FlamingoPush.notificationTitle: String
    get() = title.ifBlank { "Your opponent" }

/**
 * The notification's text: what the opponent did, or a stand-in if the server sent none. Only
 * reached for a known kind with some copy ([shouldPost]).
 */
internal val FlamingoPush.notificationText: String
    get() = body.ifBlank { "made a move" }

/** True if two game ids name the same game. The server echoes them upper-case, like player ids. */
internal fun sameGame(a: String?, b: String?): Boolean =
    a != null && b != null && a.equals(b, ignoreCase = true)

/**
 * Whether [push] should become a notification, given the game currently on screen.
 *
 * A game that is open has its socket connected, so the move is already on the board; a
 * notification would only repeat it. Every other case notifies, like iOS.
 */
internal fun shouldNotify(push: FlamingoPush, openGameId: String?): Boolean =
    !sameGame(push.gameID, openGameId) &&
        // An accept is about the new game, but the socket of the game rematched has already shown it.
        !(push.kind == FlamingoPushKind.REMATCH_ACCEPT && sameGame(push.rematchOfGameID, openGameId))

/**
 * [shouldNotify], for a kind this build knows ([isKnownKind]) with something to show ([hasCopy]),
 * and only while the player has notifications on. A push can still arrive after they turned them
 * off — one already on its way, or one the server sent because unregistering failed and waits for
 * the next launch — and it is dropped.
 */
internal fun shouldPost(push: FlamingoPush, openGameId: String?, notificationsEnabled: Boolean): Boolean =
    notificationsEnabled && push.isKnownKind && push.hasCopy && shouldNotify(push, openGameId)

/**
 * The remote game on screen right now, if any: set while a [GameView] is showing with the tool in
 * the foreground, cleared when it hides, the app pauses, or the screen goes away.
 */
internal object OpenGame {
    private val _id = MutableStateFlow<String?>(null)
    val id: StateFlow<String?> = _id

    fun shown(gameId: String) {
        _id.value = gameId
    }

    /** Clears only if [gameId] is still the open one, so a late hide can't clear a newer show. */
    fun hidden(gameId: String) {
        _id.compareAndSet(gameId, null)
    }
}

/**
 * The tool's [SealedLightContext], for [ToolEntryPoint], which the SDK gives none.
 *
 * The SDK hands a context only to screens (and `@LightJob`s), so the initial screen leaves its
 * own here. Until it has — in a process LightOS started just to deliver a push, with no screen
 * — the entry point has no DataStore and no way to post a notification. That gap is the SDK's:
 * `LightEntryPoint` would need to pass a context to `onToolCreate` / `onPushNotification`.
 *
 * The context wraps the activity that created it. Each new initial screen replaces it, so at most
 * one activity is held past its life, and the notification manager it reaches is process-wide.
 */
object ToolContext {
    private val _current = MutableStateFlow<SealedLightContext?>(null)

    val current: SealedLightContext?
        get() = _current.value

    fun attach(context: SealedLightContext) {
        _current.value = context
    }

    /** Suspends until a screen has attached a context. */
    suspend fun await(): SealedLightContext = _current.filterNotNull().first()
}

/**
 * The game the tool's one notification is about, so opening that game can clear it — and with it
 * LightOS's marker on the tool — while opening another game leaves it. `LightNotifications.post`
 * has a single slot: a newer push replaces the older notification, and this follows it.
 */
internal object PostedNotification {
    /** The push behind the notification showing, or null when none is. */
    @Volatile
    var push: FlamingoPush? = null

    val gameId: String? get() = push?.gameID

    fun clear() {
        push = null
    }

    /**
     * The rematch offer behind the notification showing, if that is what it is — what
     * [GamesListScreen] opens [RematchOfferScreen] with, since a tap on it can't open anything.
     */
    val rematchOffer: RematchOfferPush? get() = push?.toRematchOffer()
}

/**
 * Whether a `rematchWithdrawn` push should take down the notification showing: only if it is the
 * offer for that same game. A notification about anything else — a move in another game, an
 * offer on another game — stays.
 */
internal fun shouldCancelOnWithdrawal(posted: FlamingoPush?, withdrawal: FlamingoPush): Boolean =
    withdrawal.kind == FlamingoPushKind.REMATCH_WITHDRAWN &&
        posted?.kind == FlamingoPushKind.REMATCH_OFFER &&
        sameGame(posted.gameID, withdrawal.gameID)

/**
 * What the accept / dismiss screen needs, from the offer push alone: the game rematched (the key
 * for the accept call), who offered and their name, the colour this player would play, and the
 * deadline. Works for a game that isn't loaded, or is archived.
 */
data class RematchOfferPush(
    val gameId: String,
    val opponentName: String,
    val offeredByPlayerId: String?,
    /** `white | black`, or null if the push didn't say. */
    val color: String?,
    val expiresAt: String?,
)

/** The offer in a `rematchOffer` push, or null for any other kind. */
internal fun FlamingoPush.toRematchOffer(): RematchOfferPush? {
    if (kind != FlamingoPushKind.REMATCH_OFFER) return null
    return RematchOfferPush(
        gameId = gameID,
        opponentName = title.ifBlank { "Your opponent" },
        offeredByPlayerId = offeredByPlayerID,
        color = color?.takeIf { it == "white" || it == "black" },
        expiresAt = expiresAt,
    )
}
