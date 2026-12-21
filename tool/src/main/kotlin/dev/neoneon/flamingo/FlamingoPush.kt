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
 */
@Serializable
data class FlamingoPush(
    /** Upper-case UUID: compare with [sameGame], as this client may hold the id lowercase. */
    val gameID: String,
    /** The recorded row's moveNumber — the socket frame's `n` for the same event. */
    val n: Int,
    /** `move | offerDraw | acceptDraw | declineDraw | resign`, the socket `intent` names. */
    val kind: String,
    val title: String,
    val body: String,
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

/** The notification's title: the opponent's name, or a stand-in if the server sent none. */
internal val FlamingoPush.notificationTitle: String
    get() = title.ifBlank { "Your opponent" }

/** The notification's text: what the opponent did, or a stand-in if the server sent none. */
internal val FlamingoPush.notificationText: String
    get() = body.ifBlank { "made a move" }

/** True if two game ids name the same game. The server echoes them upper-case, like player ids. */
internal fun sameGame(a: String?, b: String?): Boolean =
    a != null && b != null && a.equals(b, ignoreCase = true)

/**
 * Whether [push] should become a notification, given the game currently on screen.
 *
 * A game that is open has its socket connected, so the move is already on the board; a
 * notification would only repeat it. Every other case notifies — any kind of event, like iOS.
 */
internal fun shouldNotify(push: FlamingoPush, openGameId: String?): Boolean =
    !sameGame(push.gameID, openGameId)

/**
 * [shouldNotify], and only while the player has notifications on. A push can still arrive after
 * they turned them off — one already on its way, or one the server sent because unregistering
 * failed and waits for the next launch — and it is dropped.
 */
internal fun shouldPost(push: FlamingoPush, openGameId: String?, notificationsEnabled: Boolean): Boolean =
    notificationsEnabled && shouldNotify(push, openGameId)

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
    @Volatile
    var gameId: String? = null
}
