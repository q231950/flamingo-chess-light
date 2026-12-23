package dev.neoneon.flamingo

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.LightVibrator
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.audio.DefaultLightAudio
import com.thelightphone.sdk.audio.LightAudio
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightColors
import com.thelightphone.sdk.ui.LightColorsPreviewProvider
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.LocalHapticsEnabled
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// How often the display reads the clock while it runs: tenths show below 10 s, whole seconds above.
private const val TICK_MS = 100L
private const val LOW_TIME_TICK_MS = 50L

/**
 * The chess clock: two people at a real board, each tapping their half of the screen to end their
 * turn. Standalone — it never touches a game, the board or the server. The rules are in
 * [GameClock] and [ChessClockController]; this keeps the store, the sounds and the display tick.
 */
class ChessClockViewModel(
    dataStore: DataStore<Preferences>,
    audio: LightAudio,
    private val vibrator: LightVibrator,
) : LightViewModel<Unit>() {
    // Built here rather than injected, like HotSeatViewModel's: a public constructor may not name
    // an internal type.
    private val store: ChessClockStore = DataStoreChessClockStore(dataStore)
    private val settingsStore: ClockSettingsStore = DataStoreClockSettingsStore(dataStore)
    private val sounds: ClockSounds = LightClockSounds(audio, viewModelScope)
    private var controller: ChessClockController? = null
    private var settings = ClockSettings()
    private var tickJob: Job? = null

    /** One change to what is stored. */
    private sealed interface Write {
        data class Clock(val snapshot: ClockSnapshot) : Write
        data class Preset(val control: TimeControl) : Write
    }

    // One writer, so writes land in the order they were made. It runs outside viewModelScope: the
    // stop write made when the screen is left (willHide) is sent just before the ViewModel is
    // cleared, and must still land. Closing the channel lets it drain, then it ends.
    private val writes = Channel<Write>(Channel.UNLIMITED)
    private val writerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<ChessClockState?>(null)

    /** `null` while the stored clock loads. */
    val state: StateFlow<ChessClockState?> = _state

    init {
        writerScope.launch {
            for (write in writes) {
                when (write) {
                    is Write.Clock -> store.save(write.snapshot)
                    is Write.Preset -> store.saveLastPreset(write.control)
                }
            }
        }
        viewModelScope.launch {
            settingsStore.settings.collect {
                settings = it
                controller?.settings = it
            }
        }
        viewModelScope.launch {
            val stored = store.load()
            val lastPreset = store.lastPreset()
            controller = ChessClockController(
                stored = stored,
                lastPreset = lastPreset,
                timeSource = SystemClock::elapsedRealtime,
                sounds = sounds,
                vibrate = { vibrator.click() },
                persist = { writes.trySend(Write.Clock(it)) },
                rememberPreset = { writes.trySend(Write.Preset(it)) },
            ).also { it.settings = settings }
            publish()
        }
    }

    fun choosePreset(control: TimeControl) = act { choosePreset(control) }
    fun backToPresets() = act { backToPresets() }
    fun swapSides() = act { swapSides() }
    fun tap(side: ClockSide, hapticsEnabled: Boolean) = act { tap(side, hapticsEnabled) }
    fun pause() = act { pause() }
    fun resume() = act { resume() }
    fun requestReset() = act { requestReset() }
    fun cancelReset() = act { cancelReset() }
    fun confirmReset() = act { confirmReset() }

    // The clock stops whenever it isn't in front of the players. onAppPause covers the phone
    // sleeping and another tool coming forward; onScreenHide covers leaving this screen.
    override fun onAppPause() = act { stop() }

    override fun onScreenHide(screen: SimpleLightScreen<Unit>) = act { stop() }

    override fun onBackPressed(): Boolean {
        val used = controller?.back() == true
        if (used) publish()
        return used
    }

    private fun act(change: ChessClockController.() -> Unit) {
        val controller = controller ?: return
        controller.change()
        publish()
    }

    // Every change goes out through here, and the display tick runs exactly while the clock does.
    private fun publish() {
        val controller = controller ?: return
        _state.value = controller.state
        if (!controller.isRunning) {
            tickJob?.cancel()
            tickJob = null
        } else if (tickJob?.isActive != true) {
            tickJob = viewModelScope.launch {
                while (isActive && controller.isRunning) {
                    controller.tick()
                    val state = controller.state
                    _state.value = state
                    val running = (state.phase as? ClockPhase.Running)?.side ?: break
                    delay(if (state.remaining(running) <= LOW_TIME_MILLIS) LOW_TIME_TICK_MS else TICK_MS)
                }
                tickJob = null
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        writes.close()
        sounds.release()
    }
}

class ChessClockScreen(private val sealedActivity: SealedLightActivity) :
    LightScreen<Unit, ChessClockViewModel>(sealedActivity) {

    override val viewModelClass: Class<ChessClockViewModel>
        get() = ChessClockViewModel::class.java

    override fun createViewModel() = ChessClockViewModel(
        dataStore = lightContext.dataStore,
        audio = DefaultLightAudio(sealedActivity),
        vibrator = sealedActivity.vibrator,
    )

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val state by viewModel.state.collectAsState()
        // The LightOS haptics setting; Clock vibration only works while it is on.
        val hapticsEnabled = LocalHapticsEnabled.current

        ChessClockContent(
            state = state,
            colors = themeColors,
            actions = ChessClockActions(
                onBack = { goBack() },
                onChoosePreset = { viewModel.choosePreset(it) },
                onBackToPresets = { viewModel.backToPresets() },
                onSwapSides = { viewModel.swapSides() },
                onTap = { viewModel.tap(it, hapticsEnabled) },
                onPause = { viewModel.pause() },
                onResume = { viewModel.resume() },
                onRequestReset = { viewModel.requestReset() },
                onCancelReset = { viewModel.cancelReset() },
                onConfirmReset = { viewModel.confirmReset() },
            ),
        )
    }
}

/** The screen's callbacks; the no-op defaults let a preview pass state alone. */
private data class ChessClockActions(
    val onBack: () -> Unit = {},
    val onChoosePreset: (TimeControl) -> Unit = {},
    val onBackToPresets: () -> Unit = {},
    val onSwapSides: () -> Unit = {},
    val onTap: (ClockSide) -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onRequestReset: () -> Unit = {},
    val onCancelReset: () -> Unit = {},
    val onConfirmReset: () -> Unit = {},
)

// Driven only by state and callbacks, so every pane renders from a @Preview.
@Composable
private fun ChessClockContent(
    state: ChessClockState?,
    colors: LightColors,
    actions: ChessClockActions = ChessClockActions(),
) {
    LightTheme(colors = colors) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LightThemeTokens.colors.background),
        ) {
            if (state == null) {
                ClockTopBar(line2 = null, onBack = actions.onBack)
                CenteredMessage("Loading…")
            } else when (state.pane) {
                ChessClockPane.Setup -> SetupPane(state, actions)
                ChessClockPane.Clock -> ClockPane(state, actions)
                ChessClockPane.Resume -> ResumePane(state, actions)
                ChessClockPane.ConfirmingReset -> ConfirmResetPane(actions)
            }
        }
    }
}

@Composable
private fun ClockTopBar(line2: String?, onBack: () -> Unit, backDescription: String = "Back to Flamingo Chess") {
    LightTopBar(
        leftButton = LightBarButton.LightIcon(
            icon = LightIcons.BACK,
            onClick = onBack,
            contentDescription = backDescription,
        ),
        center = if (line2 == null) {
            LightTopBarCenter.Text("Clock")
        } else {
            LightTopBarCenter.TwoLineDetail(line1 = "Clock", line2 = line2)
        },
    )
}

// MARK: Setup

@Composable
private fun ColumnScope.SetupPane(state: ChessClockState, actions: ChessClockActions) {
    ClockTopBar(line2 = "Time control", onBack = actions.onBack)
    LightScrollView(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(start = 1f.gridUnitsAsDp()),
    ) {
        TimeControl.presets.forEach { preset ->
            // The last preset used is underlined, as Settings → Board marks its choice.
            LightText(
                text = preset.label,
                variant = LightTextVariant.Copy,
                underline = preset == state.control,
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(
                        selected = preset == state.control,
                        role = Role.RadioButton,
                        onClick = { actions.onChoosePreset(preset) },
                    )
                    .padding(vertical = 0.75f.gridUnitsAsDp()),
            )
        }
    }
}

// MARK: The clock

@Composable
private fun ColumnScope.ClockPane(state: ChessClockState, actions: ChessClockActions) {
    val phase = state.phase
    ClockTopBar(line2 = state.control.label, onBack = actions.onBack)
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            // The screen stays on only while a side's time runs.
            .then(if (phase is ClockPhase.Running) Modifier.keepScreenOn() else Modifier),
    ) {
        // The top half faces the player across the table.
        ClockHalf(
            state = state,
            side = state.bottomSide.opponent,
            onTap = actions.onTap,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .rotate(180f),
        )
        MiddleStrip(phase, actions)
        ClockHalf(
            state = state,
            side = state.bottomSide,
            onTap = actions.onTap,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )
    }
}

/** One player's half: inverted while their time runs, so whose turn it is reads at a glance. */
@Composable
private fun ClockHalf(
    state: ChessClockState,
    side: ClockSide,
    onTap: (ClockSide) -> Unit,
    modifier: Modifier,
) {
    val colors = LightThemeTokens.colors
    // The gesture loop below outlives recompositions (one every display tick), so it reads the
    // latest callback rather than restarting with each new one.
    val currentOnTap by rememberUpdatedState(onTap)
    val phase = state.phase
    val running = phase is ClockPhase.Running && phase.side == side
    val flagged = phase is ClockPhase.Flagged && phase.side == side
    val ink = if (running) colors.background else colors.content
    val remaining = state.remaining(side)
    val name = side.displayName
    val detail = when {
        flagged -> "$name · Time"
        else -> "$name · ${movesLabel(state.taps(side))}"
    }
    val description = when {
        flagged -> "$name, out of time"
        running -> "$name, ${formatClock(remaining)}, running"
        else -> "$name, ${formatClock(remaining)}"
    }

    Box(
        modifier = modifier
            .background(if (running) colors.content else colors.background)
            // On finger-down, as a physical clock's button: the turn ends the moment it's pressed.
            .pointerInput(side) {
                awaitEachGesture {
                    awaitFirstDown()
                    currentOnTap(side)
                }
            }
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick {
                    currentOnTap(side)
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LightText(
                text = formatClock(remaining),
                variant = LightTextVariant.Title,
                // Tabular figures, so the digits don't jitter as they count down.
                monospace = true,
                maxLines = 1,
                color = ink,
            )
            LightText(
                text = if (flagged) "TIME" else detail,
                variant = if (flagged) LightTextVariant.Heading else LightTextVariant.Detail,
                color = ink,
            )
        }
    }
}

/** Between the halves: SWAP and the time control before the start, PAUSE while running, RESET after a flag. */
@Composable
private fun MiddleStrip(phase: ClockPhase, actions: ChessClockActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(3f.gridUnitsAsDp())
            .padding(horizontal = 1f.gridUnitsAsDp()),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (phase) {
            ClockPhase.NotStarted -> {
                StripButton("TIME CONTROL", actions.onBackToPresets)
                StripButton("SWAP SIDES", actions.onSwapSides)
            }
            is ClockPhase.Running -> StripButton("PAUSE", actions.onPause)
            is ClockPhase.Flagged -> StripButton("RESET", actions.onRequestReset)
            is ClockPhase.Paused -> Unit
        }
    }
}

@Composable
private fun StripButton(label: String, onClick: () -> Unit) {
    LightText(
        text = label,
        variant = LightTextVariant.Button,
        modifier = Modifier
            .lightClickable(role = Role.Button, onClick = onClick)
            .padding(0.5f.gridUnitsAsDp()),
    )
}

// MARK: Resume

/** Stopped mid-game: both times upright, whose turn it is, a prominent Continue and a smaller Reset. */
@Composable
private fun ColumnScope.ResumePane(state: ChessClockState, actions: ChessClockActions) {
    val toMove = (state.phase as? ClockPhase.Paused)?.toMove ?: return
    ClockTopBar(line2 = "${state.control.label} · Paused", onBack = actions.onBack)
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(horizontal = 1f.gridUnitsAsDp()),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ClockSide.entries.forEach { side ->
            LightText(text = side.displayName.uppercase(), variant = LightTextVariant.Detail, lighten = true)
            LightText(
                text = formatClock(state.remaining(side)),
                variant = LightTextVariant.Subtitle,
                monospace = true,
                maxLines = 1,
                modifier = Modifier.padding(bottom = 0.5f.gridUnitsAsDp()),
            )
        }
        LightText(
            text = "${toMove.displayName} to move",
            variant = LightTextVariant.Copy,
            modifier = Modifier.padding(vertical = 0.5f.gridUnitsAsDp()),
        )
        LightText(
            text = "CONTINUE",
            variant = LightTextVariant.Heading,
            align = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 0.5f.gridUnitsAsDp())
                .border(BorderStroke(2.dp, LightThemeTokens.colors.content))
                .lightClickable(role = Role.Button, onClick = actions.onResume)
                .padding(vertical = 0.75f.gridUnitsAsDp()),
        )
        LightText(
            text = "Reset",
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier
                .padding(top = 1f.gridUnitsAsDp())
                .lightClickable(role = Role.Button, onClick = actions.onRequestReset)
                .padding(0.5f.gridUnitsAsDp()),
        )
    }
}

// MARK: Reset

@Composable
private fun ColumnScope.ConfirmResetPane(actions: ChessClockActions) {
    ClockTopBar(line2 = null, onBack = actions.onCancelReset, backDescription = "Back to the clock")
    CenteredMessage("Reset clock?\n\nBoth times go back to the start.\nIt can't be undone.")
    LightBottomBar(
        items = listOf(
            LightBarButton.Text(text = "CANCEL", onClick = actions.onCancelReset),
            LightBarButton.Text(text = "RESET", onClick = actions.onConfirmReset),
        ),
    )
}

private val ClockSide.displayName: String
    get() = if (this == ClockSide.White) "White" else "Black"

private fun movesLabel(count: Int) = if (count == 1) "1 move" else "$count moves"

// MARK: Previews

// Built by tapping a real controller under a fixed time source, so the previews can't drift from it.
private fun previewState(
    stored: ClockSnapshot? = null,
    then: ChessClockController.() -> Unit = {},
): ChessClockState {
    val controller = ChessClockController(
        stored = stored,
        lastPreset = TimeControl.presets[6],
        timeSource = { 0L },
        sounds = object : ClockSounds {
            override fun tap() = Unit
            override fun lowTime() = Unit
            override fun flag() = Unit
        },
        vibrate = {},
        persist = {},
        rememberPreset = {},
    )
    return controller.apply(then).state
}

private val tenFive = TimeControl.presets[6]

@Preview(widthDp = 1080 / 3, heightDp = 1240 / 3, showBackground = true)
@Composable
private fun PreviewClockSetup(@PreviewParameter(LightColorsPreviewProvider::class) colors: LightColors) {
    ChessClockContent(state = previewState(), colors = colors)
}

@Preview(widthDp = 1080 / 3, heightDp = 1240 / 3, showBackground = true)
@Composable
private fun PreviewClockNotStarted(@PreviewParameter(LightColorsPreviewProvider::class) colors: LightColors) {
    ChessClockContent(state = previewState { choosePreset(tenFive) }, colors = colors)
}

@Preview(widthDp = 1080 / 3, heightDp = 1240 / 3, showBackground = true)
@Composable
private fun PreviewClockRunning(@PreviewParameter(LightColorsPreviewProvider::class) colors: LightColors) {
    val running = ClockSnapshot(
        control = tenFive,
        whiteRemainingMillis = 272_000,
        blackRemainingMillis = 431_000,
        phase = ClockSnapshot.Phase.Paused,
        toMove = ClockSide.White,
        taps = mapOf(ClockSide.White to 12, ClockSide.Black to 12),
    )
    ChessClockContent(state = previewState(running) { resume() }, colors = colors)
}

@Preview(widthDp = 1080 / 3, heightDp = 1240 / 3, showBackground = true)
@Composable
private fun PreviewClockLowTime(@PreviewParameter(LightColorsPreviewProvider::class) colors: LightColors) {
    val lowTime = ClockSnapshot(
        control = tenFive,
        whiteRemainingMillis = 9_400,
        blackRemainingMillis = 61_000,
        phase = ClockSnapshot.Phase.Paused,
        toMove = ClockSide.White,
        taps = mapOf(ClockSide.White to 41, ClockSide.Black to 40),
    )
    ChessClockContent(state = previewState(lowTime) { resume() }, colors = colors)
}

@Preview(widthDp = 1080 / 3, heightDp = 1240 / 3, showBackground = true)
@Composable
private fun PreviewClockResume(@PreviewParameter(LightColorsPreviewProvider::class) colors: LightColors) {
    val paused = ClockSnapshot(
        control = tenFive,
        whiteRemainingMillis = 272_000,
        blackRemainingMillis = 431_000,
        phase = ClockSnapshot.Phase.Paused,
        toMove = ClockSide.Black,
        taps = mapOf(ClockSide.White to 13, ClockSide.Black to 12),
    )
    ChessClockContent(state = previewState(paused), colors = colors)
}

@Preview(widthDp = 1080 / 3, heightDp = 1240 / 3, showBackground = true)
@Composable
private fun PreviewClockFlagged(@PreviewParameter(LightColorsPreviewProvider::class) colors: LightColors) {
    val flagged = ClockSnapshot(
        control = tenFive,
        whiteRemainingMillis = 0,
        blackRemainingMillis = 61_000,
        phase = ClockSnapshot.Phase.Flagged,
        flagged = ClockSide.White,
        taps = mapOf(ClockSide.White to 41, ClockSide.Black to 41),
    )
    ChessClockContent(state = previewState(flagged), colors = colors)
}

@Preview(widthDp = 1080 / 3, heightDp = 1240 / 3, showBackground = true)
@Composable
private fun PreviewClockConfirmReset(@PreviewParameter(LightColorsPreviewProvider::class) colors: LightColors) {
    val paused = ClockSnapshot(
        control = tenFive,
        whiteRemainingMillis = 272_000,
        blackRemainingMillis = 431_000,
        phase = ClockSnapshot.Phase.Paused,
        toMove = ClockSide.Black,
    )
    ChessClockContent(state = previewState(paused) { requestReset() }, colors = colors)
}
