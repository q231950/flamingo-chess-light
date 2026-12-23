package dev.neoneon.flamingo

import dev.neoneon.flamingo.ChessClockPane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The chess clock screen's rules, through [ChessClockController] — the ViewModel only adds the
 * DataStore, the sounds, the SDK's vibrator and the display tick, which are tried on a device.
 * Sounds, vibration and writes are recorded.
 */
class ChessClockControllerTest {

    private class RecordingSounds : ClockSounds {
        val played = mutableListOf<String>()
        override fun tap() {
            played += "tap"
        }
        override fun lowTime() {
            played += "lowTime"
        }
        override fun flag() {
            played += "flag"
        }
    }

    private var now = 50_000L
    private val sounds = RecordingSounds()
    private var vibrations = 0
    private val writes = mutableListOf<ClockSnapshot>()
    private val presets = mutableListOf<TimeControl>()

    private val oneZero = TimeControl.presets[0]
    private val threeTwo = TimeControl.presets[2]

    private fun controller(
        stored: ClockSnapshot? = null,
        lastPreset: TimeControl = threeTwo,
        settings: ClockSettings = ClockSettings(),
    ) = ChessClockController(
        stored = stored,
        lastPreset = lastPreset,
        timeSource = { now },
        sounds = sounds,
        vibrate = { vibrations += 1 },
        persist = { writes += it },
        rememberPreset = { presets += it },
    ).also { it.settings = settings }

    /** A controller with [control] chosen and Black's starting tap made: White runs. */
    private fun started(control: TimeControl = threeTwo, settings: ClockSettings = ClockSettings()) =
        controller(lastPreset = control, settings = settings).apply {
            choosePreset(control)
            tap(ClockSide.Black, hapticsEnabled = true)
            sounds.played.clear()
            vibrations = 0
            writes.clear()
        }

    // MARK: Opening

    @Test
    fun nothingStoredOpensOnThePickerWithTheLastPreset() {
        val state = controller(lastPreset = threeTwo).state
        assertEquals(ChessClockPane.Setup, state.pane)
        assertEquals(threeTwo, state.control)
        assertEquals(180_000, state.whiteMillis)
    }

    @Test
    fun aNeverStartedClockReopensOnThePicker() {
        val stored = GameClock(threeTwo) { now }.apply { swapSides() }.snapshot()
        val state = controller(stored).state
        assertEquals(ChessClockPane.Setup, state.pane)
        assertEquals(ClockSide.Black, state.bottomSide)
    }

    @Test
    fun aStoppedClockOpensOnTheResumePaneWithBothTimesAndTheSideToMove() {
        val first = started()
        now += 4_000
        first.tap(ClockSide.White, hapticsEnabled = false)
        now += 6_000
        first.stop()

        val state = controller(writes.last()).state

        assertEquals(ChessClockPane.Resume, state.pane)
        assertEquals(ClockPhase.Paused(ClockSide.Black), state.phase)
        assertEquals(178_000, state.whiteMillis) // 180 - 4 + 2
        assertEquals(174_000, state.blackMillis)
    }

    @Test
    fun aRunningSnapshotLeftByACrashOpensOnTheResumePaneWithTheTurnCreditedBack() {
        val first = started()
        now += 4_000
        first.tap(ClockSide.White, hapticsEnabled = false)
        val lastWrite = writes.last()
        now += 30_000 // killed mid-turn, no stop

        val state = controller(lastWrite).state

        assertEquals(ChessClockPane.Resume, state.pane)
        assertEquals(ClockPhase.Paused(ClockSide.Black), state.phase)
        assertEquals(180_000, state.blackMillis)
    }

    @Test
    fun aFlaggedClockReopensOnTheResult() {
        val first = started(oneZero)
        now += 60_000
        first.tick()

        val reopened = controller(writes.last())

        assertEquals(ChessClockPane.Clock, reopened.state.pane)
        assertEquals(ClockPhase.Flagged(ClockSide.White), reopened.state.phase)
        // Only Reset is on offer: taps do nothing, and there is nothing to continue.
        assertEquals(TapResult.Ignored, reopened.tap(ClockSide.Black, hapticsEnabled = true))
        reopened.resume()
        assertEquals(ClockPhase.Flagged(ClockSide.White), reopened.state.phase)
        reopened.requestReset()
        assertEquals(ChessClockPane.ConfirmingReset, reopened.state.pane)
    }

    // MARK: Setup

    @Test
    fun choosingAPresetSetsTheClockRemembersItAndWaitsForTheFirstTap() {
        val controller = controller()
        controller.choosePreset(oneZero)

        assertEquals(ChessClockPane.Clock, controller.state.pane)
        assertEquals(ClockPhase.NotStarted, controller.state.phase)
        assertEquals(60_000, controller.state.blackMillis)
        assertEquals(listOf(oneZero), presets)
    }

    @Test
    fun theSetUpClockCanGoBackToThePickerAndSwapSides() {
        val controller = controller()
        controller.choosePreset(oneZero)
        controller.swapSides()
        assertEquals(ClockSide.Black, controller.state.bottomSide)
        assertEquals(ClockSide.Black, writes.last().bottomSide)

        controller.backToPresets()
        assertEquals(ChessClockPane.Setup, controller.state.pane)
    }

    @Test
    fun tapsOnThePickerAreIgnored() {
        val controller = controller()
        assertEquals(TapResult.Ignored, controller.tap(ClockSide.Black, hapticsEnabled = true))
        assertEquals(ClockPhase.NotStarted, controller.state.phase)
        assertTrue(sounds.played.isEmpty())
    }

    // MARK: Sounds

    @Test
    fun theStartingTapClicks() {
        val controller = controller()
        controller.choosePreset(threeTwo)
        controller.tap(ClockSide.Black, hapticsEnabled = true)
        assertEquals(listOf("tap"), sounds.played)
        assertEquals(ClockPhase.Running(ClockSide.White), controller.state.phase)
    }

    @Test
    fun exactlyOneClickPerAcceptedTapAndNoneForIgnoredOnes() {
        val controller = started()
        controller.tap(ClockSide.Black, hapticsEnabled = true) // idle half
        controller.tap(ClockSide.White, hapticsEnabled = true)
        controller.tap(ClockSide.White, hapticsEnabled = true) // idle now
        controller.tap(ClockSide.Black, hapticsEnabled = true)

        assertEquals(listOf("tap", "tap"), sounds.played)
    }

    @Test
    fun oneLowTimeBeepPerSideAndOneFlag() {
        val controller = started(oneZero)
        now += 51_000
        controller.tick()
        controller.tick()
        controller.tap(ClockSide.White, hapticsEnabled = true)
        now += 51_000
        controller.tick()
        now += 9_000
        controller.tick()
        controller.tick()

        assertEquals(listOf("lowTime", "tap", "lowTime", "flag"), sounds.played)
    }

    @Test
    fun aTapAfterAnUnseenFlagPlaysTheFlagNotTheClick() {
        val controller = started(oneZero)
        now += 61_000

        assertEquals(TapResult.Flagged, controller.tap(ClockSide.White, hapticsEnabled = true))

        assertEquals(listOf("flag"), sounds.played)
        assertEquals(0, vibrations)
        assertEquals(ClockSnapshot.Phase.Flagged, writes.last().phase)
    }

    @Test
    fun withClockSoundOffNothingIsHeard() {
        val controller = started(oneZero, ClockSettings(sound = false))
        controller.tap(ClockSide.White, hapticsEnabled = true)
        now += 51_000
        controller.tick()
        now += 10_000
        controller.tick()

        assertTrue(sounds.played.isEmpty())
    }

    @Test
    fun withLowTimeWarningOffThereIsNoBeepButStillClicksAndTheFlag() {
        val controller = started(oneZero, ClockSettings(lowTimeWarning = false))
        now += 51_000
        controller.tick()
        controller.tap(ClockSide.White, hapticsEnabled = true)
        now += 60_000
        controller.tick()

        assertEquals(listOf("tap", "flag"), sounds.played)
    }

    @Test
    fun aSettingsChangeAppliesToTheNextTap() {
        val controller = started()
        controller.settings = ClockSettings(sound = false)
        controller.tap(ClockSide.White, hapticsEnabled = true)
        assertTrue(sounds.played.isEmpty())
    }

    // MARK: Vibration

    @Test
    fun vibratesByDefault() {
        val controller = started()
        controller.tap(ClockSide.White, hapticsEnabled = true)
        assertEquals(1, vibrations)
    }

    @Test
    fun noVibrationWithClockVibrationOff() {
        val controller = started(settings = ClockSettings(vibration = false))
        controller.tap(ClockSide.White, hapticsEnabled = true)
        assertEquals(0, vibrations)
    }

    @Test
    fun vibratesOnEveryAcceptedTapWithClockVibrationAndLightOsHapticsOn() {
        val controller = started(settings = ClockSettings(vibration = true))
        controller.tap(ClockSide.White, hapticsEnabled = true)
        controller.tap(ClockSide.White, hapticsEnabled = true) // ignored
        controller.tap(ClockSide.Black, hapticsEnabled = true)
        assertEquals(2, vibrations)
    }

    @Test
    fun noVibrationWhileLightOsHapticsAreOffEvenByDefault() {
        val controller = started()
        controller.tap(ClockSide.White, hapticsEnabled = false)
        assertEquals(0, vibrations)
    }

    @Test
    fun vibrationDoesNotDependOnSound() {
        val controller = started(settings = ClockSettings(sound = false, vibration = true))
        controller.tap(ClockSide.White, hapticsEnabled = true)
        assertEquals(1, vibrations)
        assertTrue(sounds.played.isEmpty())
    }

    // MARK: Stopping

    @Test
    fun stoppingWhileRunningPausesPersistsAndTheTimeStopsDecreasing() {
        val controller = started()
        now += 5_000

        controller.stop()
        now += 120_000

        assertEquals(ChessClockPane.Resume, controller.state.pane)
        assertEquals(175_000, controller.state.whiteMillis)
        assertEquals(ClockSnapshot.Phase.Paused, writes.last().phase)
        assertEquals(175_000, writes.last().whiteRemainingMillis)
        assertFalse(controller.isRunning)
    }

    @Test
    fun stoppingWhenNotRunningWritesNothing() {
        val controller = started()
        controller.stop()
        writes.clear()
        controller.stop()
        controller.pause()
        assertTrue(writes.isEmpty())
    }

    @Test
    fun pauseAndContinueMakeNoSound() {
        val controller = started()
        controller.pause()
        controller.resume()
        assertTrue(sounds.played.isEmpty())
        assertEquals(ChessClockPane.Clock, controller.state.pane)
    }

    @Test
    fun continueRunsTheSideToMove() {
        val first = started()
        now += 4_000
        first.tap(ClockSide.White, hapticsEnabled = false)
        first.stop()
        val controller = controller(writes.last())

        controller.resume()
        now += 1_000

        assertEquals(ChessClockPane.Clock, controller.state.pane)
        assertEquals(ClockPhase.Running(ClockSide.Black), controller.state.phase)
        assertEquals(179_000, controller.state.blackMillis)
    }

    // MARK: Writes

    @Test
    fun everyAcceptedTapIsWrittenAndIgnoredOnesAreNot() {
        val controller = started()
        controller.tap(ClockSide.Black, hapticsEnabled = true)
        assertTrue(writes.isEmpty())
        controller.tap(ClockSide.White, hapticsEnabled = true)
        assertEquals(1, writes.size)
        assertEquals(ClockSnapshot.Phase.Running, writes.last().phase)
    }

    @Test
    fun theFlagIsWritten() {
        val controller = started(oneZero)
        now += 60_000
        controller.tick()
        assertEquals(ClockSnapshot.Phase.Flagged, writes.last().phase)
        assertEquals(ClockSide.White, writes.last().flagged)
    }

    // MARK: Reset

    @Test
    fun resetAsksFirstAndCancelGoesBack() {
        val controller = started()
        controller.pause()

        controller.requestReset()
        assertEquals(ChessClockPane.ConfirmingReset, controller.state.pane)
        controller.cancelReset()
        assertEquals(ChessClockPane.Resume, controller.state.pane)
    }

    @Test
    fun theBackButtonLeavesTheConfirmationFirst() {
        val controller = started()
        controller.pause()
        assertFalse(controller.back())
        controller.requestReset()
        assertTrue(controller.back())
        assertEquals(ChessClockPane.Resume, controller.state.pane)
    }

    @Test
    fun confirmedResetReturnsToThePickerWithFullTimes() {
        val controller = started()
        now += 9_000
        controller.tap(ClockSide.White, hapticsEnabled = true)
        controller.pause()
        controller.requestReset()

        controller.confirmReset()

        val state = controller.state
        assertEquals(ChessClockPane.Setup, state.pane)
        assertEquals(ClockPhase.NotStarted, state.phase)
        assertEquals(180_000, state.whiteMillis)
        assertEquals(0, state.whiteTaps)
        assertEquals(ClockSnapshot.Phase.NotStarted, writes.last().phase)
    }

    @Test
    fun resetIsNotOfferedWhileRunning() {
        val controller = started()
        controller.requestReset()
        assertEquals(ChessClockPane.Clock, controller.state.pane)
    }
}
