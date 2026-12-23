package dev.neoneon.flamingo

/** What the chess clock screen shows. */
enum class ChessClockPane {
    /** The time control picker: before the first tap, and after a reset. */
    Setup,

    /** The two halves: set up and waiting for the first tap, running, or showing a flag. */
    Clock,

    /** Stopped mid-game: both times, whose turn it is, Continue and Reset. */
    Resume,

    /** "Reset clock?" */
    ConfirmingReset,
}

/** What the chess clock screen draws, from [ChessClockController.state]. */
data class ChessClockState(
    val pane: ChessClockPane,
    val control: TimeControl,
    val phase: ClockPhase,
    val whiteMillis: Long,
    val blackMillis: Long,
    val whiteTaps: Int,
    val blackTaps: Int,
    val bottomSide: ClockSide,
) {
    fun remaining(side: ClockSide) = if (side == ClockSide.White) whiteMillis else blackMillis
    fun taps(side: ClockSide) = if (side == ClockSide.White) whiteTaps else blackTaps
}

/**
 * The chess clock screen's rules, apart from Android so they can be tested: which pane shows, what
 * a tap does, and when a sound, a vibration or a write happens. [ChessClockViewModel] wraps it with
 * the DataStore, the ring-stream sounds, the SDK's vibrator, and a display tick.
 *
 * - **Sounds** come only from [tap]'s and [tick]'s results: the click for an accepted tap and
 *   nothing for an ignored one, the low-time beep once per side, the flag sound once. [settings]
 *   decides whether each one is heard.
 * - **Vibration** on an accepted tap only while Clock vibration is on *and* LightOS haptics are.
 * - **Stopping:** [stop] (the tool left the foreground, the phone slept, the screen was left)
 *   pauses a running clock and stores it, so it comes back on the resume pane.
 * - **Writes** ([persist]) on every accepted tap, on pause and stop, on flag and on reset — and on
 *   the setup choices, so a swapped side survives a relaunch.
 */
internal class ChessClockController(
    stored: ClockSnapshot?,
    lastPreset: TimeControl,
    private val timeSource: () -> Long,
    private val sounds: ClockSounds,
    private val vibrate: () -> Unit,
    private val persist: (ClockSnapshot) -> Unit,
    private val rememberPreset: (TimeControl) -> Unit,
) {
    /** Followed from the settings store; read at the moment a sound or vibration would happen. */
    var settings: ClockSettings = ClockSettings()

    private val clock: GameClock =
        stored?.let { GameClock.restore(it, timeSource) } ?: GameClock(lastPreset, timeSource)

    // A clock that was never started reopens on the picker; it is offered the last preset used.
    private var choosingPreset = clock.phase == ClockPhase.NotStarted
    private var confirmingReset = false

    init {
        if (clock.phase == ClockPhase.NotStarted && clock.control != lastPreset) clock.reset(lastPreset)
    }

    val state: ChessClockState
        get() = ChessClockState(
            pane = when {
                confirmingReset -> ChessClockPane.ConfirmingReset
                choosingPreset -> ChessClockPane.Setup
                clock.phase is ClockPhase.Paused -> ChessClockPane.Resume
                else -> ChessClockPane.Clock
            },
            control = clock.control,
            phase = clock.phase,
            whiteMillis = clock.remaining(ClockSide.White),
            blackMillis = clock.remaining(ClockSide.Black),
            whiteTaps = clock.taps(ClockSide.White),
            blackTaps = clock.taps(ClockSide.Black),
            bottomSide = clock.bottomSide,
        )

    val isRunning: Boolean get() = clock.phase is ClockPhase.Running

    // MARK: Setup

    /** The picker's choice: the clock is set to [control] and waits for the first tap. */
    fun choosePreset(control: TimeControl) {
        if (!choosingPreset) return
        clock.reset(control)
        choosingPreset = false
        rememberPreset(control)
        persist(clock.snapshot())
    }

    /** From the set-up halves back to the picker. Nothing has been played, so nothing is asked. */
    fun backToPresets() {
        if (clock.phase != ClockPhase.NotStarted) return
        choosingPreset = true
    }

    fun swapSides() {
        if (clock.phase != ClockPhase.NotStarted) return
        clock.swapSides()
        persist(clock.snapshot())
    }

    // MARK: Playing

    /** The player of [side] tapped their half. [hapticsEnabled] is the LightOS haptics setting. */
    fun tap(side: ClockSide, hapticsEnabled: Boolean): TapResult {
        if (choosingPreset || confirmingReset) return TapResult.Ignored
        val result = clock.tap(side)
        when (result) {
            TapResult.Accepted -> {
                if (settings.sound) sounds.tap()
                if (settings.vibration && hapticsEnabled) vibrate()
                persist(clock.snapshot())
            }
            TapResult.Flagged -> {
                if (settings.sound) sounds.flag()
                persist(clock.snapshot())
            }
            TapResult.Ignored -> Unit
        }
        return result
    }

    /** The display's tick while running: the low-time warning and the flag. */
    fun tick(): List<ClockEvent> {
        val events = clock.tick()
        events.forEach { event ->
            when (event) {
                is ClockEvent.LowTime -> if (settings.sound && settings.lowTimeWarning) sounds.lowTime()
                is ClockEvent.Flag -> {
                    if (settings.sound) sounds.flag()
                    persist(clock.snapshot())
                }
            }
        }
        return events
    }

    /** The Pause button. No sound. */
    fun pause() = stop()

    /**
     * The clock is no longer in front of the players: the tool left the foreground, the phone
     * slept, or the screen was left. A running clock is charged up to now, paused and stored.
     */
    fun stop() {
        if (!isRunning) return
        clock.pause()
        persist(clock.snapshot())
    }

    /** Continue, on the resume pane: the side to move runs again. No sound. */
    fun resume() {
        clock.resume()
    }

    // MARK: Reset

    /** Resetting throws the game's times away, so it asks first. Offered when paused or flagged. */
    fun requestReset() {
        if (clock.phase !is ClockPhase.Paused && clock.phase !is ClockPhase.Flagged) return
        confirmingReset = true
    }

    fun cancelReset() {
        confirmingReset = false
    }

    /** Back to the picker, both sides at the full time again. */
    fun confirmReset() {
        if (!confirmingReset) return
        confirmingReset = false
        clock.reset()
        choosingPreset = true
        persist(clock.snapshot())
    }

    /** The back button: out of the confirmation first. Returns true if it was used here. */
    fun back(): Boolean {
        if (!confirmingReset) return false
        cancelReset()
        return true
    }
}
