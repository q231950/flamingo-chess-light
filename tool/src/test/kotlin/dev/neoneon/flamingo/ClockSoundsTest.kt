package dev.neoneon.flamingo

import android.media.AudioAttributes
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ClockSoundsTest {

    private val rates = listOf(44_100, 48_000)

    @Test
    fun lengthsMatchTheirDurations() {
        assertEquals(1_543, synthesizeClick(44_100).size) // 35 ms
        assertEquals(1_680, synthesizeClick(48_000).size)
        assertEquals(8_820, synthesizeWarning(44_100).size) // 200 ms
        assertEquals(9_600, synthesizeWarning(48_000).size)
        assertEquals(28_665, synthesizeFlag(44_100).size) // 3 x 150 ms + 2 x 100 ms
        assertEquals(31_200, synthesizeFlag(48_000).size)
    }

    @Test
    fun everySoundIsAudibleAndWithinRange() {
        rates.forEach { rate ->
            listOf(synthesizeClick(rate), synthesizeWarning(rate), synthesizeFlag(rate)).forEach { pcm ->
                val peak = pcm.maxOf { abs(it.toInt()) }
                assertTrue(peak > Short.MAX_VALUE / 2, "peak $peak at $rate Hz")
                assertTrue(peak <= Short.MAX_VALUE)
            }
        }
    }

    @Test
    fun everySoundStartsAndEndsAtSilence() {
        rates.forEach { rate ->
            listOf(synthesizeClick(rate), synthesizeWarning(rate), synthesizeFlag(rate)).forEach { pcm ->
                assertTrue(abs(pcm.first().toInt()) < 100, "starts at ${pcm.first()}")
                assertTrue(abs(pcm.last().toInt()) < 100, "ends at ${pcm.last()}")
            }
        }
    }

    @Test
    fun theClickDecays() {
        val click = synthesizeClick(48_000)
        val firstQuarter = click.take(click.size / 4).maxOf { abs(it.toInt()) }
        val lastQuarter = click.takeLast(click.size / 4).maxOf { abs(it.toInt()) }
        assertTrue(lastQuarter < firstQuarter / 4)
    }

    @Test
    fun theWarningDiffersFromTheClick() {
        val click = synthesizeClick(48_000)
        val warning = synthesizeWarning(48_000)
        assertTrue(warning.size > click.size * 4)
        assertNotEquals(click.toList(), warning.take(click.size))
    }

    @Test
    fun theFlagIsThreeBeepsWithSilenceBetween() {
        val flag = synthesizeFlag(48_000)
        val gap = flag.copyOfRange(7_200, 12_000) // 150 ms to 250 ms
        assertTrue(gap.all { it.toInt() == 0 })
        val secondBeep = flag.copyOfRange(12_000, 19_200)
        assertTrue(secondBeep.any { abs(it.toInt()) > Short.MAX_VALUE / 2 })
    }

    // MARK: Which tone plays

    private class RecordingTone(val name: String, val log: MutableList<String>) : ClockTone {
        var released = 0
        override fun play() {
            log += name
        }
        override fun release() {
            released += 1
        }
    }

    private val log = mutableListOf<String>()
    private val tapA = RecordingTone("tapA", log)
    private val tapB = RecordingTone("tapB", log)
    private val warning = RecordingTone("warning", log)
    private val flag = RecordingTone("flag", log)
    private val sounds = RotatingClockSounds(listOf(tapA, tapB), warning, flag)

    @Test
    fun theClickTakesTurnsBetweenItsTwoTones() {
        repeat(5) { sounds.tap() }
        assertEquals(listOf("tapA", "tapB", "tapA", "tapB", "tapA"), log)
    }

    @Test
    fun theWarningAndTheFlagHaveTonesOfTheirOwn() {
        sounds.tap()
        sounds.lowTime()
        sounds.tap()
        sounds.flag()
        sounds.tap()
        assertEquals(listOf("tapA", "warning", "tapB", "flag", "tapA"), log)
    }

    @Test
    fun releaseFreesEveryToneOnceAndSilencesTheRest() {
        sounds.release()
        sounds.release()
        sounds.tap()
        sounds.lowTime()
        sounds.flag()
        assertTrue(log.isEmpty())
        assertEquals(listOf(1, 1, 1, 1), listOf(tapA, tapB, warning, flag).map { it.released })
    }

    @Test
    fun theSoundsPlayOnTheRingStreamNotAsMedia() {
        // USAGE_NOTIFICATION_RINGTONE is the usage Android routes to STREAM_RING (ringer volume).
        assertEquals(AudioAttributes.USAGE_NOTIFICATION_RINGTONE, CLOCK_SOUND_USAGE)
        assertNotEquals(AudioAttributes.USAGE_MEDIA, CLOCK_SOUND_USAGE)
        assertNotEquals(AudioAttributes.USAGE_NOTIFICATION, CLOCK_SOUND_USAGE)
        assertEquals(AudioAttributes.CONTENT_TYPE_SONIFICATION, CLOCK_SOUND_CONTENT_TYPE)
    }
}
