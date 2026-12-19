package dev.neoneon.flamingo

import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "PushRegistration"

/** A UnifiedPush endpoint the server holds for a player. */
data class RegisteredPushDevice(val playerId: String, val endpoint: String)

/** The two signed push-device calls (port; [FlamingoApi] is the adapter). */
internal interface PushDeviceApi {
    /** `PUT /flamingo/players/:id/push-devices` with platform `light`. An upsert, safe to repeat. */
    suspend fun registerPushDevice(playerId: String, endpoint: String): Result<Unit>

    /** `DELETE /flamingo/players/:id/push-devices` with the endpoint in the body. Idempotent. */
    suspend fun unregisterPushDevice(playerId: String, endpoint: String): Result<Unit>
}

/** Remembers the device the server last confirmed, across launches (port). */
interface PushRegistrationStore {
    suspend fun registered(): RegisteredPushDevice?
    suspend fun save(device: RegisteredPushDevice?)
}

private val pushEndpointKey = stringPreferencesKey("FLAMINGO_PUSH_ENDPOINT")
private val pushPlayerIdKey = stringPreferencesKey("FLAMINGO_PUSH_PLAYER_ID")

/**
 * [PushRegistrationStore] in the tool's DataStore. Separate keys from the SDK's own
 * `PUSH_ENDPOINT`, which is the endpoint LightOS handed out, not the one the server holds.
 */
class DataStorePushRegistrationStore(private val dataStore: DataStore<Preferences>) : PushRegistrationStore {
    override suspend fun registered(): RegisteredPushDevice? {
        val prefs = dataStore.data.first()
        val endpoint = prefs[pushEndpointKey] ?: return null
        val playerId = prefs[pushPlayerIdKey] ?: return null
        return RegisteredPushDevice(playerId, endpoint)
    }

    override suspend fun save(device: RegisteredPushDevice?) {
        dataStore.edit { prefs ->
            if (device == null) {
                prefs.remove(pushEndpointKey)
                prefs.remove(pushPlayerIdKey)
            } else {
                prefs[pushEndpointKey] = device.endpoint
                prefs[pushPlayerIdKey] = device.playerId
            }
        }
    }
}

/**
 * Keeps the server's record of this phone's push endpoint in step with the one LightOS hands out.
 *
 * [sync] is called with every change of any input — the endpoint (null once LightOS takes it
 * back), the player id (null until the server has registered this install's player, since the
 * calls are signed and a 401 is all an unregistered id would get), and whether the player has
 * notifications on (Settings → Notifications, off by default).
 *
 * - Notifications off: unregister the stored endpoint, if any. Nothing is registered while off.
 * - An endpoint and a player: register, unless the server already confirmed that pair in this
 *   process. Once per launch on purpose: the server deletes an endpoint its push service reports
 *   dead, and the API asks clients to re-register on launch. Further calls in the same launch are
 *   skipped.
 * - A new endpoint replacing a stored one: register the new one, then unregister the old.
 * - No endpoint: unregister the stored one, if any.
 * - An endpoint but no player yet: nothing; the next call, once the player exists, registers.
 *
 * A failed call leaves the store as it was, so the next change or launch tries again. API
 * failures are logged, never thrown, and without the endpoint, which is a capability to push to
 * us. Only the store can throw (a DataStore read or write); the caller catches that.
 */
internal class PushRegistrar(
    private val api: PushDeviceApi,
    private val store: PushRegistrationStore,
    // Injected so the JVM unit tests, where android.util.Log isn't implemented, can run it.
    private val logFailure: (String, Throwable) -> Unit = { message, error -> Log.w(TAG, message, error) },
) {
    private val mutex = Mutex()
    private var confirmedThisLaunch: RegisteredPushDevice? = null

    suspend fun sync(endpoint: String?, playerId: String?, enabled: Boolean) {
        mutex.withLock {
            val stored = store.registered()
            when {
                !enabled || endpoint == null -> stored?.let { unregister(it) }
                playerId == null -> Unit
                else -> register(RegisteredPushDevice(playerId, endpoint), stored)
            }
            Unit
        }
    }

    private suspend fun register(wanted: RegisteredPushDevice, stored: RegisteredPushDevice?) {
        if (wanted == stored && wanted == confirmedThisLaunch) return
        api.registerPushDevice(wanted.playerId, wanted.endpoint).fold(
            onSuccess = {
                confirmedThisLaunch = wanted
                // The old endpoint is most likely dead already, and the server drops a dead one
                // on its own, so a failure here doesn't hold the new registration back.
                if (stored != null && stored != wanted) {
                    api.unregisterPushDevice(stored.playerId, stored.endpoint)
                        .onFailure { logFailure("Couldn't unregister the previous push endpoint", it) }
                }
                store.save(wanted)
            },
            onFailure = { logFailure("Couldn't register for push notifications; will retry", it) },
        )
    }

    private suspend fun unregister(stored: RegisteredPushDevice) {
        api.unregisterPushDevice(stored.playerId, stored.endpoint).fold(
            onSuccess = {
                confirmedThisLaunch = null
                store.save(null)
            },
            onFailure = { logFailure("Couldn't unregister for push notifications; will retry", it) },
        )
    }
}
