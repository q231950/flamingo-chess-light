package dev.neoneon.flamingo

import android.annotation.SuppressLint
import android.util.Log
import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.sdk.LightNotifications
import com.thelightphone.sdk.shared.LightServerData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.time.Duration.Companion.seconds

private const val TAG = "ToolEntryPoint"

/**
 * How long a missing endpoint has to stay missing before it counts as taken back. The SDK's
 * state starts without credentials and fills them in from its DataStore a moment later, so a
 * null at launch usually means "not read yet", not "gone".
 */
private val ENDPOINT_SETTLE = 5.seconds

@EntryPoint
object ToolEntryPoint : LightEntryPoint {
    // Without this the SDK registers only its local channel, and LightOS never hands out an
    // endpoint for neoneon to push to.
    override val enablePushNotifications: Boolean
        get() = true

    /**
     * Keeps neoneon's record of this phone's push endpoint current while the player has
     * notifications on (Settings → Notifications, off by default): registers it once the player
     * is registered, swaps it when LightOS hands out a new one, and drops it when LightOS takes it
     * back or the player turns notifications off. See [PushRegistrar].
     *
     * Waits for the first screen to lend a context (see [ToolContext]); the player id only comes
     * into being on a screen anyway.
     */
    override suspend fun onToolCreate(
        serverData: StateFlow<LightServerData?>,
    ) {
        val dataStore = ToolContext.await().dataStore
        val registrar = PushRegistrar(FlamingoApi(), DataStorePushRegistrationStore(dataStore))
        val endpoints = serverData.map { it?.pushCredentials?.pushEndpoint }.distinctUntilChanged()
        val players = PlayerIdentityStore(dataStore).registeredPlayerIdFlow.distinctUntilChanged()
        val enabled = DataStoreNotificationsSettingStore(dataStore).enabled.distinctUntilChanged()
        // The API calls return their failures; this catches the DataStore's (a read can throw),
        // since an exception escaping the SDK's application scope would end the process. A
        // failure stops registration for this launch; the next launch starts it again.
        try {
            combine(endpoints, players, enabled) { endpoint, playerId, on ->
                Triple(endpoint, playerId, on)
            }
                .distinctUntilChanged()
                .collectLatest { (endpoint, playerId, on) ->
                    // collectLatest cancels this wait if the endpoint turns up after all. Turning
                    // notifications off doesn't wait: that unregisters at once.
                    if (on && endpoint == null) delay(ENDPOINT_SETTLE)
                    try {
                        registrar.sync(endpoint, playerId, on)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.e(TAG, "Push registration failed; will retry on the next change", error)
                    }
                }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Push registration stopped; it starts again on the next launch", error)
        }
    }

    /**
     * An opponent moved, acted, or offered or accepted a rematch, or our rematch offer expired:
     * post a quiet notification, unless the player has notifications off or that game is on
     * screen, where the socket has already shown it. A withdrawn rematch posts nothing and only
     * takes down that offer's notification.
     * Malformed pushes are logged and dropped, and so are kinds this build doesn't know and pushes
     * with nothing to show: the server adds kinds, some of them silent with an empty title and body.
     */
    override suspend fun onPushNotification(
        data: ByteArray,
    ) {
        val push = decodeFlamingoPush(data)
        if (push == null) {
            Log.w(TAG, "Ignoring a push that isn't a Flamingo event (${data.size} bytes)")
            return
        }
        if (push.kind == FlamingoPushKind.REMATCH_WITHDRAWN) {
            withdrawOfferNotification(push)
            return
        }
        if (!push.isKnownKind || !push.hasCopy) {
            Log.d(TAG, "Ignoring a ${push.kind} push for game ${push.gameID}: unknown kind, or nothing to show")
            return
        }
        val context = ToolContext.current
        if (context == null) {
            // A process LightOS started only to deliver this push: no screen has run, so there is
            // no context to post with. The SDK gives the entry point none of its own.
            Log.w(TAG, "No tool context in this process; can't notify for game ${push.gameID}")
            return
        }
        // An unreadable setting counts as off: an exception escaping here would end the process.
        val enabled = try {
            DataStoreNotificationsSettingStore(context.dataStore).enabled.first()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e(TAG, "Couldn't read the notifications setting; not notifying", error)
            false
        }
        if (!shouldPost(push, OpenGame.id.value, enabled)) {
            Log.d(TAG, "Not notifying for ${push.kind} in game ${push.gameID}: turned off, or the game is open")
            return
        }
        post(context.notifications, push)
    }

    // A plain notification, not an alert: LightOS marks the tool, but doesn't wake the screen or
    // bring the tool forward. The permission is checked through canPostNotifications, which lint
    // doesn't recognise, hence the suppression.
    @SuppressLint("MissingPermission")
    private fun post(notifications: LightNotifications, push: FlamingoPush) {
        if (!notifications.canPostNotifications()) {
            Log.i(TAG, "Notifications aren't allowed; not notifying for game ${push.gameID}")
            return
        }
        runCatching { notifications.post(push.notificationTitle, push.notificationText) }
            .onSuccess { PostedNotification.push = push }
            .onFailure { Log.e(TAG, "Couldn't post the notification for game ${push.gameID}", it) }
    }

    /**
     * The silent `rematchWithdrawn`: posts nothing, whatever the setting, and takes down the
     * notification showing only if it is that game's rematch offer. Best effort — the game's own
     * rematch state stays the source of truth.
     */
    private fun withdrawOfferNotification(push: FlamingoPush) {
        if (!shouldCancelOnWithdrawal(PostedNotification.push, push)) {
            Log.d(TAG, "Rematch withdrawn in game ${push.gameID}; its offer isn't the notification showing")
            return
        }
        val context = ToolContext.current ?: return
        runCatching { context.notifications.cancel() }
            .onSuccess { PostedNotification.clear() }
            .onFailure { Log.e(TAG, "Couldn't take down the rematch offer for game ${push.gameID}", it) }
    }
}
