package dev.neoneon.flamingo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Where the chess clock is kept between launches, and the last time control used. There is only
 * ever one clock, so the port has no ids.
 */
interface ChessClockStore {
    suspend fun load(): ClockSnapshot?
    suspend fun save(snapshot: ClockSnapshot)
    suspend fun clear()

    /** The preset last chosen, or [TimeControl.default] if none was. */
    suspend fun lastPreset(): TimeControl
    suspend fun saveLastPreset(control: TimeControl)
}

private val chessClockKey = stringPreferencesKey("FLAMINGO_CHESS_CLOCK")
private val clockPresetKey = stringPreferencesKey("FLAMINGO_CLOCK_PRESET")

private val clockJson = Json { ignoreUnknownKeys = true }

internal fun encodeClockSnapshot(snapshot: ClockSnapshot): String =
    clockJson.encodeToString(ClockSnapshot.serializer(), snapshot)

/**
 * Reads a stored clock back, or `null` for anything unreadable — most likely written by a build
 * with a different shape. There is nothing to salvage from it, so the caller drops it.
 */
internal fun decodeClockSnapshot(raw: String?): ClockSnapshot? {
    if (raw == null) return null
    return try {
        clockJson.decodeFromString(ClockSnapshot.serializer(), raw)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** A preset as stored: base and increment in milliseconds, `"600000+5000"`. */
internal fun encodeClockPreset(control: TimeControl): String = "${control.baseMillis}+${control.incrementMillis}"

/**
 * Reads the stored preset back. Only a preset still on offer counts; anything else, nothing
 * stored included, is [TimeControl.default].
 */
internal fun parseClockPreset(raw: String?): TimeControl =
    TimeControl.presets.firstOrNull { encodeClockPreset(it) == raw } ?: TimeControl.default

/** Keeps the clock as JSON in the tool's DataStore, next to the hot seat game and the settings. */
class DataStoreChessClockStore(private val dataStore: DataStore<Preferences>) : ChessClockStore {
    override suspend fun load(): ClockSnapshot? {
        val raw = dataStore.data.first()[chessClockKey] ?: return null
        // Unreadable data would fail the same way every launch, so it goes rather than lingers.
        return decodeClockSnapshot(raw) ?: run {
            clear()
            null
        }
    }

    override suspend fun save(snapshot: ClockSnapshot) {
        dataStore.edit { prefs -> prefs[chessClockKey] = encodeClockSnapshot(snapshot) }
    }

    override suspend fun clear() {
        dataStore.edit { prefs -> prefs.remove(chessClockKey) }
    }

    override suspend fun lastPreset(): TimeControl = parseClockPreset(dataStore.data.first()[clockPresetKey])

    override suspend fun saveLastPreset(control: TimeControl) {
        dataStore.edit { prefs -> prefs[clockPresetKey] = encodeClockPreset(control) }
    }
}
