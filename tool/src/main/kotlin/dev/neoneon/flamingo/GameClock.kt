package dev.neoneon.flamingo

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

// The chess clock's rules: two times, switched by taps, for two people at a real board. Plain
// Kotlin with the time injected, so every rule is a JVM test. iOS's GameClock mirrors this one,
// and GameClockTest shares its fixtures with iOS's GameClockTests.
//
// Not called `Clock`: chesskit's `Clock` is the fifty-move counter, and the clock knows nothing of
// the board anyway.

/** One of the clock's two sides, named after the pieces its player has in front of them. */
@Serializable
enum class ClockSide {
    @SerialName("white")
    White,

    @SerialName("black")
    Black,
    ;

    val opponent: ClockSide get() = if (this == White) Black else White
}

/**
 * A time control: [baseMillis] for each side, plus a Fischer [incrementMillis] added to a side's
 * time when its player taps to end their turn. Both sides always get the same.
 */
@Serializable
data class TimeControl(val baseMillis: Long, val incrementMillis: Long) {
    /** How a player reads it: `"10 + 5"`, minutes then seconds. */
    val label: String get() = "${baseMillis / MINUTE_MILLIS} + ${incrementMillis / SECOND_MILLIS}"

    companion object {
        private fun of(minutes: Long, incrementSeconds: Long) =
            TimeControl(minutes * MINUTE_MILLIS, incrementSeconds * SECOND_MILLIS)

        /** The presets on offer, in the order the picker lists them. No custom times in v1. */
        val presets: List<TimeControl> = listOf(
            of(1, 0),
            of(3, 0),
            of(3, 2),
            of(5, 0),
            of(5, 3),
            of(10, 0),
            of(10, 5),
            of(15, 10),
            of(30, 0),
        )

        /** What the picker offers before any preset has been used. */
        val default: TimeControl = of(10, 0)
    }
}

/** Where the clock is. Exactly one side's time runs, or none does. */
sealed interface ClockPhase {
    /** Set up, never tapped. The first tap starts the *other* side, as on a physical clock. */
    data object NotStarted : ClockPhase

    data class Running(val side: ClockSide) : ClockPhase

    /** Stopped mid-game; [toMove]'s time runs again on Continue. */
    data class Paused(val toMove: ClockSide) : ClockPhase

    /** [side] ran out of time. The clock stays here until it is reset. */
    data class Flagged(val side: ClockSide) : ClockPhase
}

/** What a tap did. The caller plays the tap sound for [Accepted] only, the flag sound for [Flagged]. */
enum class TapResult {
    Accepted,

    /** Not this half's turn, or the clock isn't running: nothing happens, and nothing is heard. */
    Ignored,

    /** The tapping side's time had already run out, unseen, before the tap. */
    Flagged,
}

/** Something [GameClock.tick] noticed. Each is reported once. */
sealed interface ClockEvent {
    /** [side] first reached [LOW_TIME_MILLIS] or less. Once per side per game. */
    data class LowTime(val side: ClockSide) : ClockEvent

    /** [side] reached 0. */
    data class Flag(val side: ClockSide) : ClockEvent
}

/** At or below this a side is warned once, and the display shows tenths. */
const val LOW_TIME_MILLIS = 10_000L

private const val SECOND_MILLIS = 1_000L
private const val MINUTE_MILLIS = 60 * SECOND_MILLIS
private const val HOUR_MILLIS = 60 * MINUTE_MILLIS

/**
 * The clock as it is stored: everything needed to put it back, and nothing read off the
 * monotonic time source, which starts over at every boot. A clock stored while running comes
 * back paused ([GameClock.restore]).
 */
@Serializable
data class ClockSnapshot(
    val control: TimeControl,
    val whiteRemainingMillis: Long,
    val blackRemainingMillis: Long,
    val phase: Phase,
    /** The side running or to move; `null` before the start and after a flag. */
    val toMove: ClockSide? = null,
    /** How many turns each side has ended with a tap. */
    val taps: Map<ClockSide, Int> = emptyMap(),
    /** The sides already given the low-time warning, so a restored clock doesn't warn again. */
    val lowTimeWarned: Set<ClockSide> = emptySet(),
    /** The side that ran out of time, if one did. */
    val flagged: ClockSide? = null,
    /** The side whose half is at the bottom of the screen, upright for the player holding the phone. */
    val bottomSide: ClockSide = ClockSide.White,
) {
    @Serializable
    enum class Phase {
        @SerialName("notStarted")
        NotStarted,

        @SerialName("running")
        Running,

        @SerialName("paused")
        Paused,

        @SerialName("flagged")
        Flagged,
    }
}

/**
 * A two-sided over-the-board clock.
 *
 * The model never ticks by itself: while a side runs, its remaining time is computed from the
 * [timeSource] (monotonic milliseconds) as `remaining at the last switch - (now - switchedAt)`, so no
 * time is lost or gained between display updates. The only things that should make a sound are
 * [tap]'s result and [tick]'s events.
 */
class GameClock(
    control: TimeControl,
    private val timeSource: () -> Long,
) {
    var control: TimeControl = control
        private set

    var phase: ClockPhase = ClockPhase.NotStarted
        private set

    /** The side whose half is at the bottom of the screen. Swapped only before the start. */
    var bottomSide: ClockSide = ClockSide.White
        private set

    // Remaining time as of [switchedAt] for the running side, and as is for the other one.
    private val stored = mutableMapOf(ClockSide.White to control.baseMillis, ClockSide.Black to control.baseMillis)
    private var switchedAt = 0L
    private val taps = mutableMapOf(ClockSide.White to 0, ClockSide.Black to 0)
    private val lowTimeWarned = mutableSetOf<ClockSide>()

    /** [side]'s remaining time right now, never below 0. */
    fun remaining(side: ClockSide): Long {
        val atSwitch = stored.getValue(side)
        val running = phase as? ClockPhase.Running
        if (running?.side != side) return atSwitch
        return (atSwitch - (timeSource() - switchedAt)).coerceAtLeast(0)
    }

    /** How many turns [side] has ended with a tap. The tap that starts the clock isn't one. */
    fun taps(side: ClockSide): Int = taps.getValue(side)

    /**
     * The player of [side] tapped their half.
     *
     * - Before the start, either half starts the other side's time: Black's tap starts White.
     * - While [side] runs, it ends their turn: their time stops, the increment is added, and the
     *   opponent's time starts. If their time had already run out, it's a flag instead.
     * - Anything else (the idle half, paused, flagged) is ignored.
     */
    fun tap(side: ClockSide): TapResult {
        when (val current = phase) {
            ClockPhase.NotStarted -> {
                start(side.opponent)
                return TapResult.Accepted
            }

            is ClockPhase.Running -> {
                if (current.side != side) return TapResult.Ignored
                if (chargeRunningSide()) return TapResult.Flagged
                stored[side] = stored.getValue(side) + control.incrementMillis
                taps[side] = taps.getValue(side) + 1
                start(side.opponent)
                return TapResult.Accepted
            }

            is ClockPhase.Paused, is ClockPhase.Flagged -> return TapResult.Ignored
        }
    }

    /**
     * Stops the clock: the running side is charged up to now and nothing afterwards, and it is
     * that side's turn on [resume]. Does nothing unless running.
     */
    fun pause() {
        val running = phase as? ClockPhase.Running ?: return
        if (chargeRunningSide()) return
        phase = ClockPhase.Paused(running.side)
    }

    /** Continue: the side to move runs again. Does nothing unless paused. */
    fun resume() {
        val paused = phase as? ClockPhase.Paused ?: return
        start(paused.toMove)
    }

    /** Back to the start with [control] (by default the same one): full times, no taps, no warnings. */
    fun reset(control: TimeControl = this.control) {
        this.control = control
        phase = ClockPhase.NotStarted
        ClockSide.entries.forEach {
            stored[it] = control.baseMillis
            taps[it] = 0
        }
        lowTimeWarned.clear()
    }

    /** Puts the other side at the bottom of the screen. Only before the start. */
    fun swapSides() {
        if (phase != ClockPhase.NotStarted) return
        bottomSide = bottomSide.opponent
    }

    /**
     * Called by the display while the clock runs. Reports the running side's low-time warning the
     * first time it is at or below [LOW_TIME_MILLIS], and its flag when it reaches 0.
     */
    fun tick(): List<ClockEvent> {
        val running = phase as? ClockPhase.Running ?: return emptyList()
        val side = running.side
        val left = remaining(side)
        if (left <= 0) {
            chargeRunningSide()
            return listOf(ClockEvent.Flag(side))
        }
        if (left <= LOW_TIME_MILLIS && lowTimeWarned.add(side)) {
            return listOf(ClockEvent.LowTime(side))
        }
        return emptyList()
    }

    fun snapshot(): ClockSnapshot {
        val current = phase
        return ClockSnapshot(
            control = control,
            whiteRemainingMillis = remaining(ClockSide.White),
            blackRemainingMillis = remaining(ClockSide.Black),
            phase = when (current) {
                ClockPhase.NotStarted -> ClockSnapshot.Phase.NotStarted
                is ClockPhase.Running -> ClockSnapshot.Phase.Running
                is ClockPhase.Paused -> ClockSnapshot.Phase.Paused
                is ClockPhase.Flagged -> ClockSnapshot.Phase.Flagged
            },
            toMove = when (current) {
                is ClockPhase.Running -> current.side
                is ClockPhase.Paused -> current.toMove
                else -> null
            },
            taps = taps.toMap(),
            lowTimeWarned = lowTimeWarned.toSet(),
            flagged = (current as? ClockPhase.Flagged)?.side,
            bottomSide = bottomSide,
        )
    }

    // Stores the running side's time as of now. Returns true, having flagged it, if it reached 0.
    private fun chargeRunningSide(): Boolean {
        val running = phase as? ClockPhase.Running ?: return false
        val left = remaining(running.side)
        stored[running.side] = left
        switchedAt = timeSource()
        if (left > 0) return false
        phase = ClockPhase.Flagged(running.side)
        return true
    }

    private fun start(side: ClockSide) {
        switchedAt = timeSource()
        phase = ClockPhase.Running(side)
    }

    companion object {
        /**
         * Puts a stored clock back. It never comes back running: a clock stored while running (the
         * last tap's snapshot, after a crash) comes back paused with that side to move and the times
         * as stored, which credits the in-flight turn back to its player. A snapshot that doesn't
         * hold together comes back not started.
         */
        fun restore(snapshot: ClockSnapshot, timeSource: () -> Long): GameClock {
            val clock = GameClock(snapshot.control, timeSource)
            clock.bottomSide = snapshot.bottomSide
            val phase = when (snapshot.phase) {
                ClockSnapshot.Phase.NotStarted -> ClockPhase.NotStarted
                ClockSnapshot.Phase.Running, ClockSnapshot.Phase.Paused ->
                    snapshot.toMove?.let { ClockPhase.Paused(it) }
                ClockSnapshot.Phase.Flagged -> snapshot.flagged?.let { ClockPhase.Flagged(it) }
            }
            if (phase == null || phase == ClockPhase.NotStarted) return clock
            clock.phase = phase
            clock.stored[ClockSide.White] = snapshot.whiteRemainingMillis.coerceAtLeast(0)
            clock.stored[ClockSide.Black] = snapshot.blackRemainingMillis.coerceAtLeast(0)
            ClockSide.entries.forEach { clock.taps[it] = (snapshot.taps[it] ?: 0).coerceAtLeast(0) }
            clock.lowTimeWarned += snapshot.lowTimeWarned
            return clock
        }
    }
}

/**
 * A remaining time as the clock shows it: `m:ss` (`"4:32"`), `h:mm:ss` from an hour up
 * (`"1:00:00"`), and tenths below [LOW_TIME_MILLIS] (`"0:09.4"`). Rounded down, as a clock counts
 * down: a side shows `0:00.0` only once its time is gone.
 */
fun formatClock(millis: Long): String {
    val ms = millis.coerceAtLeast(0)
    // Locale.ROOT: the clock reads in ASCII digits whatever the phone's language.
    if (ms < LOW_TIME_MILLIS) return "0:%02d.%d".format(Locale.ROOT, ms / SECOND_MILLIS, ms % SECOND_MILLIS / 100)
    val hours = ms / HOUR_MILLIS
    val minutes = ms % HOUR_MILLIS / MINUTE_MILLIS
    val seconds = ms % MINUTE_MILLIS / SECOND_MILLIS
    return if (hours > 0) {
        "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
    } else {
        "%d:%02d".format(Locale.ROOT, minutes, seconds)
    }
}
