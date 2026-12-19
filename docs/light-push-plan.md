# Plan: push notifications for Flamingo Chess on the Light Phone

Goal: like the iOS app, the Light Phone tool tells you when your opponent moves (or offers a
draw, accepts/declines one, resigns), even when the tool isn't open — quietly, and only if you
turned it on.

## Status

**Pushes arrive.** With neoneon as of `main` and the tool as of this branch, a move by the
opponent reaches the Flamingo Chess installation on a Light Phone: neoneon POSTs to the
UnifiedPush endpoint, Light's relay hands the bytes to LightOS, LightOS to the tool's
`onPushNotification`, and the tool posts the notification. Delivery is no longer the open part.

What that settles:

- **neoneon needs no further code for delivery.** The `light` platform, the UnifiedPush adapter
  and the routing are on `main` (neoneon #42, `bbe2d26`) — see section 1.
- **Old open question A is answered:** Light's production relay accepts a plain, unencrypted JSON
  body with no VAPID header. WebPush encryption stays a possible hardening, not a blocker.
- **Old open question B is answered:** a quiet notification, never an alert. On Light we send
  only silent pushes — see section 4 for what "silent" takes, and on which side.

The tool work this plan describes — notifications **opt-in** (off by default, permission asked
only when the player turns them on), under a restructured **Flamingo Chess → Settings** screen —
is **implemented on this branch (section 2), but not compiled or tested**: the machine it was
written on was not to build. What's left: build and test it, try it on a device, and make the
notification itself silent if the device isn't already (section 4).

## 1. neoneon (server) — done on main

- `FlamingoPushDevice.Platform.light`; `token` is the UnifiedPush endpoint URL, `environment`
  is stored as `none` (`Sources/App/Models/FlamingoPushDevice.swift`).
- `PushDeviceController`: `light` requires an absolute https URL with a host name (no IP literal,
  no `localhost`), at most 2048 characters, stored as sent; `DELETE …/push-devices` also takes the
  token in a JSON body, the form the tool uses.
- `UnifiedPushFlamingoPushNotifier` (`Sources/App/Push/UnifiedPushFlamingoPushNotifier.swift`):
  `POST <endpoint>` with `TTL: 86400`, `Urgency: high`, `Topic: <gameID without dashes>`, body
  `{"body","gameID","kind","n","title"}` as plain JSON. 404/410 → `.deviceGone`, row deleted.
- `RoutingFlamingoPushNotifier` picks APNs or UnifiedPush by platform; installed by
  `configureFlamingoPush()` in `APNSFlamingoPushNotifier.swift`.
- Contract: `docs/flamingo-api.md`, "The push, Light Phone (UnifiedPush)".

No server change is needed for anything in this plan (see section 4 for why silence is not a
server property). One doc-only follow-up, for a **separate neoneon PR** (not opened):

- `docs/flamingo-api.md`, "Status (feat/light-push-notifications)", still says "Written but not
  compiled or tested" and that it's unknown whether Light's production relay takes plain bodies.
  Replace with: deployed; delivery to a Light Phone confirmed; the production relay accepts plain
  JSON without VAPID. Add a line under "The push, Light Phone" that UnifiedPush has no
  notification/data split — the body is handed to the tool, which decides whether and how to show
  it — so the server has no "silent" flag to set.

## 2. flamingo-chess-light (tool) — implemented, not yet compiled or tested

All in `tool/src/main/kotlin/dev/neoneon/flamingo/` (repo rule: sdk/ and plugin/ follow
light/main). `CLAUDE.md` ("The tool" table, "Push notifications") and `README.md` describe the
result. **Written without compiling or running anything.** Before merging:

```bash
./gradlew :tool:testDebugUnitTest
./gradlew check
```

Done, step by step below: 2a (`InfoScreen.kt`, `SettingsScreen.kt`, `GamesListScreen.kt`, back
labels in `ArchiveScreen.kt` / `AccountScreen.kt`), 2b and 2c (`NotificationsSetting.kt`, new;
`PushRegistration.kt`, `FlamingoPush.kt`, `ToolEntryPoint.kt`, `GamesListScreen.kt`), with tests
in `NotificationsSettingTest` (new), `PushRegistrarTest` and `FlamingoPushTest`. 2d (silent)
waits on the device check in section 4.

### 2a. "Info" becomes "Flamingo Chess", with a Settings screen under it

Before this change, the ellipsis in the Games top bar (`GamesListScreen.kt`, `contentDescription = "Info"`)
opens `InfoScreen` (`InfoScreen.kt`, top bar `"Info"`), whose rows are Archive, Account, **Board**,
Terms of Service, Privacy Policy. "Board" opens `SettingsScreen` (`SettingsScreen.kt`, top bar
`"Board"`), the last-move marking options (`LastMoveVisibility`).

New structure:

```
Flamingo Chess            (InfoScreen, retitled)
  Account                 (first, above all other entries)
  Archive
  Settings                (new SettingsScreen)
    Board                 (today's SettingsScreen, renamed BoardSettingsScreen)
    Notifications  [toggle]
      <description>
  Terms of Service
  Privacy Policy
```

- `InfoScreen.kt`: `LightTopBarCenter.Text("Info")` → `"Flamingo Chess"`; **Account moves above
  all other entries**; the "Board" row becomes a "Settings" row; KDoc updated. The back
  `contentDescription` "Back to info" → "Back to Flamingo Chess" in `LegalDocScreen`,
  `ArchiveScreen` and `AccountScreen`, and their KDocs say "reached from Flamingo Chess". The class
  keeps its name, `InfoScreen`.
- `GamesListScreen.kt`: the ellipsis' `contentDescription` "Info" → "Flamingo Chess", and its
  comment.
- `SettingsScreen.kt`: today's class becomes `BoardSettingsScreen` (title "Board", back
  "Back to settings"); a new `SettingsScreen` (title "Settings", back "Back to Flamingo Chess")
  lists a "Board" row that opens it, and the Notifications toggle row (2b). Under "Board" a few
  words say what's behind it — "How the last move is marked" (`BOARD_SETTINGS_DETAIL`), styled
  like the Notifications text — so the row reads as a way in rather than a label.

### 2b. The Notifications setting

**The toggle.** The Light SDK ships the Light toggle as a pair of icons, not a switch widget:
`LightIcons.TOGGLE_STATE_ON` / `LightIcons.TOGGLE_STATE_OFF`
(`sdk/ui/src/main/kotlin/com/thelightphone/sdk/ui/LightIcons.kt`, drawables
`ic_toggle_state_on_white` / `ic_toggle_state_off_white`; upstream fixed their artwork in
`fix/toggle-icons`), drawn with `LightIcon(icon = …)` (`sdk/ui/…/LightIcon.kt`). LightOS's own
settings use them as one row — icon, then label, the whole row tappable — in `ToggleRow`
(`sdk/emulator/src/main/kotlin/com/thelightphone/sdk/emulator/backup/BackupSettingsUi.kt`, the
emulator's copy of LightOS Settings → Backups): `lightClickable { onToggle(!state) }`, content
description `"<label> toggled on."` / `"… toggled off."`. `ToggleRow` lives in the emulator
module, which a tool can't use, so the tool has its own small `ToggleRow` in `SettingsScreen.kt`
built the same way: `LightIcon` + `LightText(…, LightTextVariant.Copy)`, the row made
`toggleable(value, role = Role.Switch)` — like the Board options' `selectable`, it carries the
on/off state to accessibility services, so the icon needs no description of its own. One icon is
the whole control: on/off is its only state.

**The text.** iOS shows (flamingo, `Checkmate/FlamingoChess/SettingsView.swift`,
`notificationsFooter`, same on `main`):

> Get a notification when your opponent moves, offers a draw, answers yours or resigns in an
> online game.

and, when the system has notifications off:

> Notifications for #flamingo chess are turned off in the Settings app.

The logic is the same, so the Light text reuses the first sentence and adds the Light-specific
point that the notification is silent. Shown under the toggle in `LightTextVariant.Detail`,
`lighten = true` (as `LegalDocScreen`'s eyebrow); `notificationsDescription` in
`NotificationsSetting.kt`:

> Get a notification when your opponent moves, offers a draw, answers yours or resigns in an
> online game. It's silent, you'll only see it once you activate the Light Phone screen.

(Given with a curly apostrophe in "you’ll"; the tool's strings use straight apostrophes
throughout, so the code has "you'll".) The screen already stays off (section 4). "Silent" in the
sense of no sound and no vibration holds once the device is confirmed silent or S1 (section 4) is
in. When the toggle was turned on but the permission was refused (2c):

> Notifications for Flamingo Chess aren't allowed. Turn them on again to be asked.

(iOS names "#flamingo chess" and points to the Settings app; on Light the tool is labelled
"Flamingo Chess" and the question comes from LightOS's permission screen, not a settings app.)

### 2c. Permission and registration: off by default, asked only when turned on

What the branch did before, and what it does now:

| Before | Now |
|---|---|
| `GamesListScreen` asks for `POST_NOTIFICATIONS` once per install (`NotificationPrompt`, key `FLAMINGO_ASKED_FOR_NOTIFICATIONS`), the first time the list shows a game | **Removed**, with `NotificationPrompt` and its `LaunchedEffect`. No question on first start or ever, unless the player turns the toggle on |
| `ToolEntryPoint.onToolCreate` registers the endpoint with neoneon on every launch once the player is registered (`PushRegistrar.sync(endpoint, playerId)`) | Registers **only while the setting is on**; while it's off, the stored endpoint is unregistered |
| `onPushNotification` posts whenever `shouldNotify` | Also drops the push when the setting is off (a push already in flight, or an unregister that failed) |
| `enablePushNotifications = true` | **Stays true.** It's read once in `LightSdkApplication.onCreate`, before any DataStore read, so it can't follow a toggle. It only makes LightOS hand the tool an endpoint; nobody can push to it until the tool gives it to neoneon, which now waits for the toggle |

- **The setting**: `NotificationsSettingStore` (port) / `DataStoreNotificationsSettingStore`
  (`NotificationsSetting.kt`), DataStore boolean `FLAMINGO_NOTIFICATIONS_ENABLED`, **default
  false** (`parseNotificationsEnabled`). The toggle's rules are `NotificationsToggle`, plain
  Kotlin so they can be tested.
- **Turning it on** (`SettingsScreen` → `NotificationsToggle.turnOn`): if
  `lightContext.notifications.canPostNotifications()`, store `true` right away. Otherwise keep a
  pending flag (in memory) and `rememberPermissionRequestLauncher(Manifest.permission.POST_NOTIFICATIONS).launch()`.
  The launcher returns no result (`sdk/client/…/LightServiceConnection.kt`, `PermissionRequestLauncher`:
  "we don't actually care about result, going to recheck"); LightOS's permission activity is a
  separate activity, so on return `LightActivity.onResume` calls the screen's `willShow()`, which
  bumps a counter that a `LaunchedEffect` follows to run `NotificationsToggle.recheck`. With a
  pending flag: granted → store `true`; refused → **the toggle stays off**, nothing is
  registered, and the refused text shows. No toggle-on without the permission, ever. (No
  launcher at all → `recheck` straight away, which reads as refused.)
- **Registration** (`ToolEntryPoint.onToolCreate`): combine the enabled flow with the endpoint
  and player flows; `PushRegistrar.sync(endpoint, playerId, enabled)`. `enabled == false` →
  unregister the stored pair (body-form `DELETE …/push-devices`) and clear it, **without** the 5 s
  `ENDPOINT_SETTLE` wait (that wait is only for a null endpoint at launch). `enabled == true` →
  today's behaviour. Turning the toggle on therefore registers at once (the entry point's flow is
  live while the process runs), not only on the next launch.
- **Turning it off** (`NotificationsToggle.turnOff`): store `false` → the registrar unregisters
  on the server (as iOS does: `PushNotificationCoordinator.setEnabled` → `unregisterToken`), and
  `lightContext.notifications.cancel()` runs and `PostedNotification` is cleared. An unregister that fails
  keeps the stored pair, so the next launch tries again; meanwhile `onPushNotification` drops
  anything that still arrives.
- **Permission withdrawn later** (if LightOS lets the player do that): `recheck`, run on every
  show of the games list and of `SettingsScreen`, turns `enabled && !canPostNotifications()` into
  `false`, which unregisters. So the setting is on only while both hold, like iOS's
  `isDelivering`.
- **Testers on this branch's earlier build** have an endpoint registered and the permission
  granted. With the default off, the first launch of the new build unregisters it; they turn the
  toggle on again (no question, as the permission is already granted). The build isn't released,
  so there's no production migration.
- **Tests** (written, not run): `PushRegistrarTest` — nothing registered while off, turning off
  unregisters, a launch with the setting off drops an earlier registration, re-enabling registers,
  a failed unregister is retried; `FlamingoPushTest` — `shouldPost` drops every kind while off and
  still skips the open game while on; `NotificationsSettingTest` (new) — off when nothing is
  stored, showing never asks or turns on, turn on with/without the permission, granted / refused /
  answer read once, turning off clears the notification, withdrawn permission turns it off, the
  description and refused texts word for word, and the Board row's words. The DataStore adapter and the permission round trip itself can
  only be tried on the device or the emulator with LightOS as a system app (`docs/system_app`).

### 2d. Silent notification

See section 4 for the investigation. In the tool: post through the SDK's quiet path once it
exists (section 4, step S1); until then `LightNotifications.post` is all the tool can use.

### 2e. Remaining from before

- **Cold start.** `LightEntryPoint` gets no context, so `GamesListScreen` lends its own
  (`ToolContext`). A push arriving in a process LightOS started just for it, with no screen run,
  can't be posted and is only logged. Pushes do arrive in practice; whether this case shows up on
  the device (LightOS killing the tool's process between moves) is still to be watched. Fixing it
  needs Light to pass a context to `onToolCreate` / `onPushNotification` (upstream).
- **Tapping** opens nothing in particular: `LightNotifications.post` sets no intent. LightOS marks
  the tool; the player opens it from there.
- Before merging, run `./gradlew :tool:testDebugUnitTest` and `./gradlew check`.

## 3. Rollout

neoneon is already deployed with `light` support. Release the tool once section 2 has been built,
tested and tried on a device: the
setting defaults to off, so updating the tool changes nothing for a player until they turn
notifications on. The neoneon doc follow-up (section 1) can land any time.

## 4. Investigation: customising the notification, and making it silent

### How a push becomes something on the screen

1. neoneon `POST`s plain JSON to the endpoint (`UnifiedPushFlamingoPushNotifier.request`).
2. Light's relay (LightOS supplies it through `LightSdkServer.pushEndpointFetcher`, not in the
   SDK; the emulator's is `"$pushDomain/push/$token"`, `sdk/emulator/…/EmulatorApplication.kt`)
   hands the bytes to LightOS.
3. LightOS's distributor broadcasts them to the tool unchanged
   (`sdk/server/…/LightPushDistributor.kt`, `sendMessage`: `ACTION_MESSAGE` with `bytesMessage`).
   It posts nothing itself.
4. The SDK's `LightPushService.onMessage` (`sdk/client/…/LightPushService.kt`) calls the tool's
   `onPushNotification(message.content)`. Also posts nothing.
5. **The tool** decides whether to show anything: today `LightNotifications.post(title, text)`.

So nothing is shown unless the tool posts it, and what is shown is what the tool posts.

### (a) Can the notification be customised?

**Only its title and text, through the SDK as it is.** `LightNotifications.post(title, text)`
(`sdk/client/src/main/kotlin/com/thelightphone/sdk/LightNotifications.kt`) fixes everything else:

- channel `"sdk tool"` (`LightNotificationChannel`), created with
  `NotificationManager.IMPORTANCE_DEFAULT` and the default sound/vibration;
- small icon `android.R.drawable.ic_dialog_info`; no large icon, colour, style or category;
- one slot per tool (`IMMEDIATE_NOTIFICATION_ID = 1`, `LightAlertRecord.kt`): each post replaces
  the previous one, so there is **no grouping** and never more than one Flamingo notification;
- no content intent, so a tap can't open a given game.

The tool can't go around it: `SealedLightContext.androidContext` is `internal`
(`sdk/client/…/LightActivity.kt`), the entry point has no context at all, and `LocalContext` /
`LocalView` are lint errors (`lint-rules/…/ActivityAccessDetector.kt`). So no own channel, no
`NotificationManager` of our own.

**How LightOS renders it:** the SDK's LightOS half watches all notifications in
`LightNotificationListenerService` (`sdk/server/…/LightNotificationListenerService.kt`), whose
stated job is to "update the toolbox UI to show which tools have active ones" and to bring a tool
forward only for an *alert* (`EXTRA_ALERT_ID`, needs `capabilities = ["alerts"]`). The list goes
to LightOS through `LightSdkServer.onActiveNotificationsChanged`; what LightOS draws from it is
in closed LightOS code. **Open:** whether title/text appear anywhere on LightOS (lock screen, a
notification list) or only a marker on the tool — check on the device. Since one slot is all
there is, grouping is moot.

Customising beyond title/text needs an **upstream SDK change** (Light's), e.g. a `post` overload
with an icon, a tap target, or a per-notification id/tag. Not needed for this plan.

### (b) Silent: client or server?

**Client.** UnifiedPush (RFC 8030) has no FCM-style "notification message" vs "data message":
every push is opaque bytes delivered to the tool (steps 3–4 above), so the server has no flag
that makes the result loud or silent — **every neoneon push to Light is already a "silent" push
in that sense.** The RFC 8030 headers neoneon sends don't touch presentation: `Urgency` (§5.3)
lets the push service hold low-urgency messages to save battery, `TTL` (§5.2) is how long it's
kept for an offline device, `Topic` (§5.4) replaces an undelivered one
(https://www.rfc-editor.org/rfc/rfc8030). Whether Light's relay honours them is **open** and
doesn't matter for silence. Keep `Urgency: high`: lowering it could only delay the move.

What decides sound/vibration/screen is the **Android notification channel the tool posts on**, and
that's the SDK's: `IMPORTANCE_DEFAULT` "makes a sound" (Android: channels importance,
https://developer.android.com/develop/ui/views/notifications/channels#importance), while
`IMPORTANCE_LOW` makes none, and a channel's importance can't be lowered by the app once created.
The SDK's own *alert* channel shows how Light does a quiet one: `"sdk alert"`,
`IMPORTANCE_HIGH` but `setSound(null, null)` and `enableVibration(false)`. A plain post doesn't
wake the screen today (that's only for alerts, via the listener's wake lock), so screen-off is
already true.

**Open:** whether the LPIII actually makes a sound or buzzes for an `IMPORTANCE_DEFAULT`
notification. LightOS may silence tool notifications system-wide. Check on the device: if it's
already silent, no change is needed and the description's clause can ship now.

**Recommendation:**

- S1 (if the device isn't already silent) — **upstream SDK change**, Light's to make, PR'd to
  `lightphone/light-sdk` (separate PR, not opened): `LightNotifications.post(title, text, silent:
  Boolean = false)` posting a silent one on a second channel, e.g. `"sdk tool silent"` with
  `IMPORTANCE_LOW`, `setSound(null, null)`, `enableVibration(false)` (a new channel id, since the
  existing one's importance can't change). The tool then calls `post(…, silent = true)`. Until it
  lands, the tool keeps `post(title, text)`.
- **No neoneon change** for silence. The body stays as it is: `title`/`body` are what the tool
  shows, `gameID`/`kind` what it routes on.
- Rejected: not posting at all and only refreshing state on a push. That would be silent, but the
  tool wouldn't be marked in the toolbox, which is the whole point of notifying.

## Open questions

A. *(Answered.)* Plain JSON without WebPush encryption or VAPID is accepted by Light's production
   relay: pushes arrive. Encryption would still need the SDK to keep the connector's key set
   (`LightPushManager`: "TODO save pubKeySet") — an upstream change, optional hardening.
B. *(Answered.)* Silent notification, never an alert. Section 4.
C. Notify for all events (like iOS) or only moves? Plan keeps all, matching iOS.
D. Does the LPIII sound or vibrate for an `IMPORTANCE_DEFAULT` tool notification? Decides
   whether S1 is needed (section 4).
E. Does LightOS show a tool notification's title/text anywhere, or only mark the tool? Decides
   whether the copy neoneon sends matters on Light (section 4a).
F. Does LightOS let the player withdraw `POST_NOTIFICATIONS` from a tool, and does it ask again
   after a refusal? Decides whether the refused text's "Turn them on again to be asked" holds
   (section 2b/2c).
