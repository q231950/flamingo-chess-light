package dev.neoneon.flamingo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Settings → Clock.
 *
 * - [sound]: the tap click, the low-time beep and the flag sound. Off silences all of them.
 * - [lowTimeWarning]: the one beep per side at 10 s left (only heard while [sound] is on).
 * - [vibration]: a vibration on every accepted tap, still subject to the LightOS haptics setting.
 *   On by default: it's felt with the ringer silent or on vibrate, when the sounds aren't heard.
 */
data class ClockSettings(
    val sound: Boolean = true,
    val lowTimeWarning: Boolean = true,
    val vibration: Boolean = true,
)

private val clockSoundKey = booleanPreferencesKey("FLAMINGO_CLOCK_SOUND")
private val clockLowTimeWarningKey = booleanPreferencesKey("FLAMINGO_CLOCK_LOW_TIME_WARNING")
private val clockVibrationKey = booleanPreferencesKey("FLAMINGO_CLOCK_VIBRATION")

/** Reads the stored settings back; a key that was never written reads as its default. */
internal fun parseClockSettings(sound: Boolean?, lowTimeWarning: Boolean?, vibration: Boolean?): ClockSettings {
    val defaults = ClockSettings()
    return ClockSettings(
        sound = sound ?: defaults.sound,
        lowTimeWarning = lowTimeWarning ?: defaults.lowTimeWarning,
        vibration = vibration ?: defaults.vibration,
    )
}

/** The clock settings (port). Reactive, so a change reaches a clock already on the back stack. */
interface ClockSettingsStore {
    val settings: Flow<ClockSettings>
    suspend fun setSound(on: Boolean)
    suspend fun setLowTimeWarning(on: Boolean)
    suspend fun setVibration(on: Boolean)
}

/** [ClockSettingsStore] in the tool's DataStore, like [DataStoreNotificationsSettingStore]. */
class DataStoreClockSettingsStore(private val dataStore: DataStore<Preferences>) : ClockSettingsStore {
    override val settings: Flow<ClockSettings> = dataStore.data.map {
        parseClockSettings(it[clockSoundKey], it[clockLowTimeWarningKey], it[clockVibrationKey])
    }

    override suspend fun setSound(on: Boolean) {
        dataStore.edit { it[clockSoundKey] = on }
    }

    override suspend fun setLowTimeWarning(on: Boolean) {
        dataStore.edit { it[clockLowTimeWarningKey] = on }
    }

    override suspend fun setVibration(on: Boolean) {
        dataStore.edit { it[clockVibrationKey] = on }
    }
}
