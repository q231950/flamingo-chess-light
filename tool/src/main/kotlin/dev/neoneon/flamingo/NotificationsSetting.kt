package dev.neoneon.flamingo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val notificationsEnabledKey = booleanPreferencesKey("FLAMINGO_NOTIFICATIONS_ENABLED")

/**
 * Reads the stored setting back: on only if the player turned it on. A fresh install has nothing
 * stored, and that is off — the tool never asks for the permission on its own.
 */
internal fun parseNotificationsEnabled(raw: Boolean?): Boolean = raw == true

/** Settings → Notifications: whether the player wants to be told about the opponent's moves (port). */
interface NotificationsSettingStore {
    val enabled: Flow<Boolean>
    suspend fun setEnabled(enabled: Boolean)
}

/**
 * [NotificationsSettingStore] in the tool's DataStore. Reactive, like [LastMoveVisibilityStore]:
 * `ToolEntryPoint` follows it to register or unregister the push endpoint while the process runs.
 */
class DataStoreNotificationsSettingStore(private val dataStore: DataStore<Preferences>) : NotificationsSettingStore {
    override val enabled: Flow<Boolean> =
        dataStore.data.map { parseNotificationsEnabled(it[notificationsEnabledKey]) }

    override suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[notificationsEnabledKey] = enabled }
    }
}

/** The Notifications text under the toggle. The first sentence is the iOS app's, word for word. */
internal fun notificationsDescription(refused: Boolean): String =
    if (refused) {
        "Notifications for Flamingo Chess aren't allowed. Turn them on again to be asked."
    } else {
        "Get a notification when your opponent moves, offers a draw, answers yours or resigns in " +
            "an online game. On the Light Phone it's a silent notification: the screen stays off, " +
            "and Flamingo Chess is just marked in your toolbox."
    }

/**
 * The Notifications toggle's rules, apart from the screen so they can be tested.
 *
 * - Off by default ([parseNotificationsEnabled]); the permission is asked only from [turnOn].
 * - [turnOn] stores `true` at once if notifications may already be posted. Otherwise it returns
 *   true: the caller asks for `POST_NOTIFICATIONS`. The SDK's launcher reports no answer, so the
 *   answer is read in [recheck], which the screen calls each time it shows again — LightOS's
 *   permission screen is an activity of its own, and coming back from it resumes ours. Granted →
 *   on; refused → stays off, and [refused] says so.
 * - [turnOff] stores `false` and clears the posted notification. `ToolEntryPoint` follows the
 *   setting and unregisters the endpoint on the server.
 * - [recheck] also turns the setting off if the permission was taken away since, so it is only
 *   ever on while notifications can actually be shown.
 */
internal class NotificationsToggle(
    private val store: NotificationsSettingStore,
    private val canPostNotifications: () -> Boolean,
    private val clearNotification: () -> Unit,
) {
    private val _refused = MutableStateFlow(false)

    /** True once the player turned it on and the permission was refused, until they try again. */
    val refused: StateFlow<Boolean> = _refused

    private var awaitingPermission = false

    /** The player turned it on. Returns true if the caller must ask for the permission now. */
    suspend fun turnOn(): Boolean {
        _refused.value = false
        if (canPostNotifications()) {
            awaitingPermission = false
            store.setEnabled(true)
            return false
        }
        awaitingPermission = true
        return true
    }

    suspend fun turnOff() {
        awaitingPermission = false
        _refused.value = false
        store.setEnabled(false)
        clearNotification()
    }

    /** The screen is showing (again): read the permission's answer, or notice it was withdrawn. */
    suspend fun recheck() {
        val allowed = canPostNotifications()
        if (awaitingPermission) {
            awaitingPermission = false
            if (allowed) store.setEnabled(true) else _refused.value = true
            return
        }
        if (!allowed && store.enabled.first()) {
            store.setEnabled(false)
            clearNotification()
        }
    }
}
