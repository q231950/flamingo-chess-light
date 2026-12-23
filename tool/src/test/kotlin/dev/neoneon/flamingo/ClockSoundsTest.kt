package dev.neoneon.flamingo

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
}
