package dev.neoneon.flamingo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import kotlinx.coroutines.launch

/** What each Settings → Clock toggle does, said under it. */
internal const val CLOCK_SOUND_DETAIL = "A click on every tap, a beep at low time and when time runs out. " +
    "Follows the media volume."
internal const val CLOCK_LOW_TIME_WARNING_DETAIL = "One beep when a player has 10 seconds left."
internal const val CLOCK_VIBRATION_DETAIL = "A vibration on every tap, while haptics are on for the Light Phone."

/** Settings → Clock: the chess clock's sound, low-time warning and vibration ([ClockSettings]). */
class ClockSettingsScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    private val store: ClockSettingsStore = DataStoreClockSettingsStore(lightContext.dataStore)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val settings by store.settings.collectAsState(initial = ClockSettings())
        val scope = rememberCoroutineScope()

        LightTheme(colors = themeColors) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LightThemeTokens.colors.background),
            ) {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(
                        icon = LightIcons.BACK,
                        onClick = { goBack() },
                        contentDescription = "Back to settings",
                    ),
                    center = LightTopBarCenter.Text("Clock"),
                    modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
                )

                LightScrollView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 1f.gridUnitsAsDp()),
                ) {
                    ToggleRow(title = "Clock sound", on = settings.sound) { on ->
                        scope.launch { store.setSound(on) }
                    }
                    ToggleDetail(CLOCK_SOUND_DETAIL)
                    ToggleRow(title = "Low-time warning", on = settings.lowTimeWarning) { on ->
                        scope.launch { store.setLowTimeWarning(on) }
                    }
                    ToggleDetail(CLOCK_LOW_TIME_WARNING_DETAIL)
                    ToggleRow(title = "Clock vibration", on = settings.vibration) { on ->
                        scope.launch { store.setVibration(on) }
                    }
                    ToggleDetail(CLOCK_VIBRATION_DETAIL)
                }
            }
        }
    }
}

@Composable
private fun ToggleDetail(text: String) {
    LightText(
        text = text,
        variant = LightTextVariant.Detail,
        lighten = true,
        modifier = Modifier.padding(end = 1f.gridUnitsAsDp(), bottom = 0.5f.gridUnitsAsDp()),
    )
}
