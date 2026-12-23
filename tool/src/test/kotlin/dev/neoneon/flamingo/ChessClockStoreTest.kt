package dev.neoneon.flamingo

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Builds a DataStore on a fresh temporary file, as the tool's own, for one test. */
internal class TestDataStore {
    private val dir: File = Files.createTempDirectory("clock-store").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val dataStore: DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { File(dir, "test.preferences_pb") }

    fun close() {
        scope.cancel()
        dir.deleteRecursively()
    }
}

class ChessClockStoreTest {

    private val test = TestDataStore()
    private val store = DataStoreChessClockStore(test.dataStore)

    @AfterTest
    fun tearDown() = test.close()

    private val paused = ClockSnapshot(
        control = TimeControl(300_000, 3_000),
        whiteRemainingMillis = 123_456,
        blackRemainingMillis = 98_700,
        phase = ClockSnapshot.Phase.Paused,
        toMove = ClockSide.Black,
        taps = mapOf(ClockSide.White to 21, ClockSide.Black to 20),
        lowTimeWarned = setOf(ClockSide.White),
        bottomSide = ClockSide.Black,
    )

    // MARK: JSON

    @Test
    fun roundTrips() {
        assertEquals(paused, decodeClockSnapshot(encodeClockSnapshot(paused)))
    }

    @Test
    fun roundTripsAFlaggedClock() {
        val flagged = paused.copy(phase = ClockSnapshot.Phase.Flagged, toMove = null, flagged = ClockSide.White)
        assertEquals(flagged, decodeClockSnapshot(encodeClockSnapshot(flagged)))
    }

    @Test
    fun nothingStoredIsNoClock() {
        assertNull(decodeClockSnapshot(null))
    }

    @Test
    fun garbageIsNoClock() {
        assertNull(decodeClockSnapshot("not json"))
        assertNull(decodeClockSnapshot(""))
        assertNull(decodeClockSnapshot("""{"phase":"sideways"}"""))
        assertNull(decodeClockSnapshot("""["paused"]"""))
    }

    @Test
    fun unknownKeysAreIgnored() {
        val raw = encodeClockSnapshot(paused).dropLast(1) + ""","later":true}"""
        assertEquals(paused, decodeClockSnapshot(raw))
    }

    // MARK: The DataStore adapter

    @Test
    fun savesLoadsAndClears() = runBlocking {
        assertNull(store.load())
        store.save(paused)
        assertEquals(paused, store.load())
        store.clear()
        assertNull(store.load())
    }

    @Test
    fun unreadableDataIsDroppedAndCleared() = runBlocking {
        val key = stringPreferencesKey("FLAMINGO_CHESS_CLOCK")
        test.dataStore.edit { it[key] = "not json" }

        assertNull(store.load())
        assertNull(test.dataStore.data.first()[key])
    }

    // MARK: The last preset

    @Test
    fun lastPresetIsTheDefaultUntilOneIsChosen() = runBlocking {
        assertEquals(TimeControl.default, store.lastPreset())
    }

    @Test
    fun lastPresetRoundTrips() = runBlocking {
        TimeControl.presets.forEach {
            store.saveLastPreset(it)
            assertEquals(it, store.lastPreset())
        }
    }

    @Test
    fun aPresetNoLongerOnOfferReadsAsTheDefault() {
        assertEquals(TimeControl.default, parseClockPreset("420000+0"))
        assertEquals(TimeControl.default, parseClockPreset("garbage"))
        assertEquals(TimeControl.default, parseClockPreset(null))
    }
}
