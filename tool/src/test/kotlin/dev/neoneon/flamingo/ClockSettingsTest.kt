package dev.neoneon.flamingo

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ClockSettingsTest {

    private val test = TestDataStore()
    private val store = DataStoreClockSettingsStore(test.dataStore)

    @AfterTest
    fun tearDown() = test.close()

    @Test
    fun defaultsWithNothingStoredAreSoundOnWarningOnVibrationOn() = runBlocking {
        val expected = ClockSettings(sound = true, lowTimeWarning = true, vibration = true)
        assertEquals(expected, ClockSettings())
        assertEquals(expected, parseClockSettings(null, null, null))
        assertEquals(expected, store.settings.first())
    }

    @Test
    fun soundRoundTrips() = runBlocking {
        store.setSound(false)
        assertEquals(ClockSettings(sound = false), store.settings.first())
        store.setSound(true)
        assertEquals(ClockSettings(sound = true), store.settings.first())
    }

    @Test
    fun lowTimeWarningRoundTrips() = runBlocking {
        store.setLowTimeWarning(false)
        assertEquals(ClockSettings(lowTimeWarning = false), store.settings.first())
        store.setLowTimeWarning(true)
        assertEquals(ClockSettings(lowTimeWarning = true), store.settings.first())
    }

    @Test
    fun vibrationRoundTrips() = runBlocking {
        store.setVibration(false)
        assertEquals(ClockSettings(vibration = false), store.settings.first())
        store.setVibration(true)
        assertEquals(ClockSettings(vibration = true), store.settings.first())
    }

    @Test
    fun eachKeyFallsBackOnItsOwn() {
        assertEquals(
            ClockSettings(sound = false, lowTimeWarning = true, vibration = false),
            parseClockSettings(sound = false, lowTimeWarning = null, vibration = false),
        )
        assertEquals(
            ClockSettings(sound = true, lowTimeWarning = false, vibration = true),
            parseClockSettings(sound = null, lowTimeWarning = false, vibration = null),
        )
    }
}
