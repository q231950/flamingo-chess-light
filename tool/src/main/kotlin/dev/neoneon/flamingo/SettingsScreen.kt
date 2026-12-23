package dev.neoneon.flamingo

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Settings, reached from Flamingo Chess: [AccountScreen], [BoardSettingsScreen], [ClockSettingsScreen],
 * and the Notifications toggle.
 *
 * Notifications are off until the player turns them on here, and that is the only place the tool
 * asks for `POST_NOTIFICATIONS` — see [NotificationsToggle]. `ToolEntryPoint` follows the setting:
 * the push endpoint is registered with neoneon only while it is on.
 */
class SettingsScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    private val notificationsStore = DataStoreNotificationsSettingStore(lightContext.dataStore)
    private val notificationsToggle = NotificationsToggle(
        store = notificationsStore,
        canPostNotifications = { lightContext.notifications.canPostNotifications() },
        clearNotification = {
            lightContext.notifications.cancel()
            PostedNotification.gameId = null
        },
    )

    // Counts willShow calls — including the one when LightOS's permission screen closes and this
    // activity resumes — so Content can read the permission's answer on each.
    private val showCount = MutableStateFlow(0)

    override fun willShow() {
        super.willShow()
        showCount.value += 1
    }

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val enabled by notificationsStore.enabled.collectAsState(initial = false)
        val refused by notificationsToggle.refused.collectAsState()
        val shows by showCount.collectAsState()
        val scope = rememberCoroutineScope()
        val notificationsLauncher = rememberPermissionRequestLauncher(Manifest.permission.POST_NOTIFICATIONS)

        LaunchedEffect(shows) { notificationsToggle.recheck() }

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
                        contentDescription = "Back to Flamingo Chess",
                    ),
                    center = LightTopBarCenter.Text("Settings"),
                    modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
                )

                LightScrollView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 1f.gridUnitsAsDp()),
                ) {
                    DetailRow(title = "Account", detail = ACCOUNT_SETTINGS_DETAIL) {
                        navigateTo(screenFactory = { AccountScreen(it) })
                    }
                    DetailRow(title = "Board", detail = BOARD_SETTINGS_DETAIL) {
                        navigateTo(screenFactory = { BoardSettingsScreen(it) })
                    }
                    DetailRow(title = "Clock", detail = CLOCK_SETTINGS_DETAIL) {
                        navigateTo(screenFactory = { ClockSettingsScreen(it) })
                    }
                    ToggleRow(
                        title = "Notifications",
                        on = enabled,
                        onToggle = { on ->
                            scope.launch {
                                if (!on) {
                                    notificationsToggle.turnOff()
                                } else if (notificationsToggle.turnOn()) {
                                    if (notificationsLauncher != null) {
                                        // The answer is read in recheck, when this screen shows again.
                                        notificationsLauncher.launch()
                                    } else {
                                        // No launcher, no question: recheck reads that as refused.
                                        notificationsToggle.recheck()
                                    }
                                }
                            }
                        },
                    )
                    LightText(
                        text = notificationsDescription(refused),
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(end = 1f.gridUnitsAsDp()),
                    )
                }
            }
        }
    }
}

/** What Settings → Account holds, said under its row. */
const val ACCOUNT_SETTINGS_DETAIL = "The name your opponent sees."

/** What Settings → Board holds, said under its row: today only [LastMoveVisibility]. */
internal const val BOARD_SETTINGS_DETAIL = "How the last move is marked"

/** What Settings → Clock holds, said under its row. */
internal const val CLOCK_SETTINGS_DETAIL = "Sound, low-time warning and vibration"

/**
 * A row that opens a screen, with a few words under the title saying what is there — so it reads
 * as a way in, beside the toggle row. The words are tappable too, and styled like the
 * Notifications text.
 */
@Composable
private fun DetailRow(title: String, detail: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 0.75f.gridUnitsAsDp()),
    ) {
        LightText(text = title, variant = LightTextVariant.Copy)
        LightText(
            text = detail,
            variant = LightTextVariant.Detail,
            lighten = true,
            modifier = Modifier.padding(end = 1f.gridUnitsAsDp()),
        )
    }
}

/**
 * An on/off setting the LightOS way: the toggle icon ([LightIcons.TOGGLE_STATE_ON] /
 * [LightIcons.TOGGLE_STATE_OFF]) then the label, the whole row tappable — as LightOS's own
 * settings draw it (the SDK emulator's `ToggleRow`, which a tool can't use). `toggleable` carries
 * the state to accessibility services, so the icon itself needs no description.
 */
@Composable
internal fun ToggleRow(title: String, on: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = on, role = Role.Switch, onValueChange = onToggle)
            .padding(vertical = 0.75f.gridUnitsAsDp()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightIcon(
            icon = if (on) LightIcons.TOGGLE_STATE_ON else LightIcons.TOGGLE_STATE_OFF,
            contentDescription = null,
        )
        Spacer(Modifier.width(1f.gridUnitsAsDp()))
        LightText(
            text = title,
            variant = LightTextVariant.Copy,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Board display settings — today just how the last move played is marked. Reached from Settings. */
class BoardSettingsScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Unit>(sealedActivity) {
    private val store = LastMoveVisibilityStore(lightContext.dataStore)

    @Composable
    override fun Content() {
        val themeColors by LightThemeController.colors.collectAsState()
        val visibility by store.flow.collectAsState(initial = LastMoveVisibility.OpponentOnly)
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
                    center = LightTopBarCenter.Text("Board"),
                    modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
                )

                LightScrollView(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 1f.gridUnitsAsDp()),
                ) {
                    LastMoveVisibility.entries.forEach { option ->
                        SettingsRow(
                            title = option.label,
                            selected = option == visibility,
                            onClick = { scope.launch { store.update(option) } },
                        )
                    }
                }
            }
        }
    }
}

/**
 * One option of a single-choice setting. The chosen one is underlined rather than ticked;
 * `selectable` carries the choice to accessibility services now that no icon describes it.
 */
@Composable
private fun SettingsRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 0.75f.gridUnitsAsDp()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightText(
            text = title,
            variant = LightTextVariant.Copy,
            underline = selected,
            modifier = Modifier.weight(1f),
        )
    }
}
