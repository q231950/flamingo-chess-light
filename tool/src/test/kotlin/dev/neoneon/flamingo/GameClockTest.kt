package dev.neoneon.flamingo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// The same fixtures as iOS's GameClockTests, so the two clients are held to one set of rules. Time
// is a fake monotonic source in milliseconds, moved by hand.
class GameClockTest {

    private var now = 1_000_000L
    private fun clock(control: TimeControl = threeTwo) = GameClock(control, timeSource = { now })
    private fun advance(millis: Long) {
        now += millis
    }

    private val threeTwo = TimeControl(baseMillis = 180_000, incrementMillis = 2_000)
    private val oneZero = TimeControl(baseMillis = 60_000, incrementMillis = 0)
    private val fifteenTen = TimeControl(baseMillis = 900_000, incrementMillis = 10_000)

    // MARK: Presets

    @Test
    fun presetsAreTheAgreedOnesInOrder() {
        assertEquals(
            listOf("1 + 0", "3 + 0", "3 + 2", "5 + 0", "5 + 3", "10 + 0", "10 + 5", "15 + 10", "30 + 0"),
            TimeControl.presets.map { it.label },
        )
    }

    @Test
    fun defaultPresetIsTenMinutes() {
        assertEquals(TimeControl(600_000, 0), TimeControl.default)
        assertTrue(TimeControl.default in TimeControl.presets)
    }

    // MARK: Starting

    @Test
    fun freshClockIsNotStartedWithFullTimes() {
        val clock = clock()
        assertEquals(ClockPhase.NotStarted, clock.phase)
        assertEquals(180_000, clock.remaining(ClockSide.White))
        assertEquals(180_000, clock.remaining(ClockSide.Black))
        assertEquals(ClockSide.White, clock.bottomSide)
    }

    @Test
    fun blacksTapStartsWhite() {
        val clock = clock()
        assertEquals(TapResult.Accepted, clock.tap(ClockSide.Black))
        assertEquals(ClockPhase.Running(ClockSide.White), clock.phase)
    }

    @Test
    fun eitherHalfStartsTheOtherSide() {
        val clock = clock()
        assertEquals(TapResult.Accepted, clock.tap(ClockSide.White))
        assertEquals(ClockPhase.Running(ClockSide.Black), clock.phase)
    }

    @Test
    fun theStartingTapIsNotAMoveAndAddsNoIncrement() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        assertEquals(0, clock.taps(ClockSide.Black))
        assertEquals(180_000, clock.remaining(ClockSide.Black))
    }

    @Test
    fun nothingRunsBeforeTheStart() {
        val clock = clock()
        advance(30_000)
        assertEquals(180_000, clock.remaining(ClockSide.White))
        assertEquals(180_000, clock.remaining(ClockSide.Black))
        assertEquals(emptyList(), clock.tick())
    }

    // MARK: Tapping

    @Test
    fun remainingTimeIsExact() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        advance(12_345)
        assertEquals(167_655, clock.remaining(ClockSide.White))
        assertEquals(180_000, clock.remaining(ClockSide.Black))
    }

    @Test
    fun tapEndsTheTurnAddsTheIncrementAndStartsTheOpponent() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        advance(10_000)

        assertEquals(TapResult.Accepted, clock.tap(ClockSide.White))

        assertEquals(ClockPhase.Running(ClockSide.Black), clock.phase)
        assertEquals(172_000, clock.remaining(ClockSide.White)) // 180 - 10 + 2
        assertEquals(1, clock.taps(ClockSide.White))
        advance(5_000)
        assertEquals(172_000, clock.remaining(ClockSide.White))
        assertEquals(175_000, clock.remaining(ClockSide.Black))
    }

    @Test
    fun tappingTheIdleHalfIsIgnored() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        advance(3_000)

        assertEquals(TapResult.Ignored, clock.tap(ClockSide.Black))

        assertEquals(ClockPhase.Running(ClockSide.White), clock.phase)
        assertEquals(177_000, clock.remaining(ClockSide.White))
        assertEquals(180_000, clock.remaining(ClockSide.Black))
        assertEquals(0, clock.taps(ClockSide.Black))
    }

    @Test
    fun tapsCountEachSidesTurns() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        repeat(3) {
            advance(1_000)
            clock.tap(ClockSide.White)
            advance(1_000)
            clock.tap(ClockSide.Black)
        }
        assertEquals(3, clock.taps(ClockSide.White))
        assertEquals(3, clock.taps(ClockSide.Black))
    }

    // MARK: Pause and resume

    @Test
    fun pauseChargesTheRunningSideUpToThePauseAndNothingAfter() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        advance(4_000)

        clock.pause()
        advance(60_000)

        assertEquals(ClockPhase.Paused(ClockSide.White), clock.phase)
        assertEquals(176_000, clock.remaining(ClockSide.White))
        assertEquals(180_000, clock.remaining(ClockSide.Black))
    }

    @Test
    fun resumeRestartsTheSideToMove() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        advance(4_000)
        clock.pause()
        advance(60_000)

        clock.resume()
        advance(1_000)

        assertEquals(ClockPhase.Running(ClockSide.White), clock.phase)
        assertEquals(175_000, clock.remaining(ClockSide.White))
    }

    @Test
    fun pausingTwiceChargesOnce() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        advance(4_000)
        clock.pause()
        advance(4_000)
        clock.pause()
        assertEquals(176_000, clock.remaining(ClockSide.White))
    }

    @Test
    fun tapsWhilePausedAreIgnored() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        clock.pause()
        assertEquals(TapResult.Ignored, clock.tap(ClockSide.White))
        assertEquals(TapResult.Ignored, clock.tap(ClockSide.Black))
        assertEquals(ClockPhase.Paused(ClockSide.White), clock.phase)
    }

    @Test
    fun pauseAndResumeDoNothingWhenNotApplicable() {
        val clock = clock()
        clock.pause()
        clock.resume()
        assertEquals(ClockPhase.NotStarted, clock.phase)
    }

    // MARK: Low-time warning

    @Test
    fun lowTimeFiresOnceAtTenSeconds() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(49_999) // 10.001 s left
        assertEquals(emptyList(), clock.tick())

        advance(1) // exactly 10 s
        assertEquals(listOf<ClockEvent>(ClockEvent.LowTime(ClockSide.White)), clock.tick())
        advance(1_000)
        assertEquals(emptyList(), clock.tick())
    }

    @Test
    fun lowTimeFiresOncePerSide() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(55_000)
        assertEquals(listOf<ClockEvent>(ClockEvent.LowTime(ClockSide.White)), clock.tick())
        clock.tap(ClockSide.White)
        advance(55_000)
        assertEquals(listOf<ClockEvent>(ClockEvent.LowTime(ClockSide.Black)), clock.tick())
    }

    @Test
    fun lowTimeDoesNotReArmAfterAnIncrementLiftsTheSide() {
        val clock = clock(fifteenTen)
        clock.tap(ClockSide.Black)
        advance(891_000) // 9 s left
        assertEquals(listOf<ClockEvent>(ClockEvent.LowTime(ClockSide.White)), clock.tick())
        clock.tap(ClockSide.White) // 19 s
        advance(1_000)
        clock.tap(ClockSide.Black)
        advance(9_500) // 9.5 s left again

        assertEquals(emptyList(), clock.tick())
    }

    @Test
    fun lowTimeDoesNotFireAgainAfterASnapshotRoundTrip() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(52_000)
        clock.tick()
        clock.pause()

        val restored = GameClock.restore(decodeClockSnapshot(encodeClockSnapshot(clock.snapshot()))!!) { now }
        restored.resume()
        advance(1_000)

        assertEquals(emptyList(), restored.tick())
    }

    // MARK: Flag

    @Test
    fun flagsAtExactlyZero() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(59_999)
        clock.tick() // the low-time warning
        assertEquals(emptyList(), clock.tick())

        advance(1)

        assertEquals(listOf<ClockEvent>(ClockEvent.Flag(ClockSide.White)), clock.tick())
        assertEquals(ClockPhase.Flagged(ClockSide.White), clock.phase)
        assertEquals(0, clock.remaining(ClockSide.White))
    }

    @Test
    fun remainingNeverGoesBelowZero() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(75_000)
        assertEquals(0, clock.remaining(ClockSide.White))
        clock.tick()
        advance(5_000)
        assertEquals(0, clock.remaining(ClockSide.White))
    }

    @Test
    fun theFlagIsReportedOnce() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(60_000)
        clock.tick()
        assertEquals(emptyList(), clock.tick())
    }

    @Test
    fun aTapAfterAnUnseenFlagReturnsFlagged() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(60_500) // no tick in between

        assertEquals(TapResult.Flagged, clock.tap(ClockSide.White))

        assertEquals(ClockPhase.Flagged(ClockSide.White), clock.phase)
        assertEquals(0, clock.remaining(ClockSide.White))
        assertEquals(0, clock.taps(ClockSide.White))
        assertEquals(emptyList(), clock.tick())
    }

    @Test
    fun tapsAfterTheFlagAreIgnored() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(60_000)
        clock.tick()
        assertEquals(TapResult.Ignored, clock.tap(ClockSide.White))
        assertEquals(TapResult.Ignored, clock.tap(ClockSide.Black))
        assertEquals(ClockPhase.Flagged(ClockSide.White), clock.phase)
    }

    // MARK: Reset and sides

    @Test
    fun resetGoesBackToTheStart() {
        val clock = clock(oneZero)
        clock.tap(ClockSide.Black)
        advance(55_000)
        clock.tick()
        clock.tap(ClockSide.White)

        clock.reset()

        assertEquals(ClockPhase.NotStarted, clock.phase)
        assertEquals(60_000, clock.remaining(ClockSide.White))
        assertEquals(60_000, clock.remaining(ClockSide.Black))
        assertEquals(0, clock.taps(ClockSide.White))
        // The warning is armed again for the new game.
        clock.tap(ClockSide.Black)
        advance(51_000)
        assertEquals(listOf<ClockEvent>(ClockEvent.LowTime(ClockSide.White)), clock.tick())
    }

    @Test
    fun resetCanChangeTheTimeControl() {
        val clock = clock(oneZero)
        clock.reset(threeTwo)
        assertEquals(threeTwo, clock.control)
        assertEquals(180_000, clock.remaining(ClockSide.Black))
    }

    @Test
    fun sidesSwapOnlyBeforeTheStart() {
        val clock = clock()
        clock.swapSides()
        assertEquals(ClockSide.Black, clock.bottomSide)
        clock.tap(ClockSide.Black)
        clock.swapSides()
        assertEquals(ClockSide.Black, clock.bottomSide)
    }

    // MARK: Snapshots

    @Test
    fun snapshotRoundTrips() {
        val clock = clock()
        clock.swapSides()
        clock.tap(ClockSide.Black)
        advance(7_000)
        clock.tap(ClockSide.White)
        advance(3_000)
        clock.pause()
        val snapshot = clock.snapshot()

        assertEquals(
            ClockSnapshot(
                control = threeTwo,
                whiteRemainingMillis = 175_000,
                blackRemainingMillis = 177_000,
                phase = ClockSnapshot.Phase.Paused,
                toMove = ClockSide.Black,
                taps = mapOf(ClockSide.White to 1, ClockSide.Black to 0),
                lowTimeWarned = emptySet(),
                flagged = null,
                bottomSide = ClockSide.Black,
            ),
            snapshot,
        )
        assertEquals(snapshot, GameClock.restore(snapshot) { now }.snapshot())
    }

    @Test
    fun restoreFromARunningSnapshotComesBackPausedWithTheStoredTimes() {
        val clock = clock()
        clock.tap(ClockSide.Black)
        advance(7_000)
        clock.tap(ClockSide.White)
        val atLastTap = clock.snapshot() // what a tap stores
        advance(20_000) // the process dies mid-turn

        now = 5_000 // a new boot: the monotonic source started over
        val restored = GameClock.restore(atLastTap) { now }

        assertEquals(ClockPhase.Paused(ClockSide.Black), restored.phase)
        assertEquals(175_000, restored.remaining(ClockSide.White))
        assertEquals(180_000, restored.remaining(ClockSide.Black)) // the in-flight turn is credited back
        assertEquals(1, restored.taps(ClockSide.White))
        advance(10_000)
        assertEquals(180_000, restored.remaining(ClockSide.Black))
    }

    @Test
    fun restoreKeepsNotStartedAndFlagged() {
        val fresh = clock()
        assertEquals(ClockPhase.NotStarted, GameClock.restore(fresh.snapshot()) { now }.phase)

        val flagged = clock(oneZero)
        flagged.tap(ClockSide.Black)
        advance(60_000)
        flagged.tick()
        val restored = GameClock.restore(flagged.snapshot()) { now }
        assertEquals(ClockPhase.Flagged(ClockSide.White), restored.phase)
        assertEquals(TapResult.Ignored, restored.tap(ClockSide.White))
    }

    @Test
    fun restoreOfASnapshotThatDoesNotHoldTogetherIsNotStarted() {
        val broken = ClockSnapshot(
            control = threeTwo,
            whiteRemainingMillis = 100,
            blackRemainingMillis = 100,
            phase = ClockSnapshot.Phase.Paused,
            toMove = null,
        )
        val restored = GameClock.restore(broken) { now }
        assertEquals(ClockPhase.NotStarted, restored.phase)
        assertEquals(180_000, restored.remaining(ClockSide.White))
    }

    // MARK: Formatting

    @Test
    fun formatsMinutesAndSeconds() {
        assertEquals("4:32", formatClock(272_000))
        assertEquals("10:00", formatClock(600_000))
        assertEquals("59:59", formatClock(3_599_999))
    }

    @Test
    fun formatsHoursFromAnHourUp() {
        assertEquals("1:00:00", formatClock(3_600_000))
        assertEquals("1:30:05", formatClock(5_405_000))
    }

    @Test
    fun formatsTenthsBelowTenSeconds() {
        assertEquals("0:10", formatClock(10_000))
        assertEquals("0:09.9", formatClock(9_999))
        assertEquals("0:09.4", formatClock(9_400))
        assertEquals("0:00.0", formatClock(0))
        assertEquals("0:00.0", formatClock(-5))
    }

    @Test
    fun roundsDownAsAClockCountsDown() {
        assertEquals("9:59", formatClock(599_999))
        assertEquals("0:10", formatClock(10_999))
    }
}
