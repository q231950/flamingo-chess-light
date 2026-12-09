# Plan: push notifications for Flamingo Chess on the Light Phone

Goal: like the iOS app, the Light Phone tool tells you when your opponent moves (or offers a
draw, accepts/declines one, resigns), even when the tool isn't open.

## What already exists

- neoneon already pushes every recorded move/action to every device the other player
  registered (FlamingoPostRecordHook -> FlamingoPushNotifier port -> APNSFlamingoPushNotifier).
  FlamingoPushDevice even says a Light Phone channel would be "a second Platform case plus a
  second FlamingoPushNotifier adapter". So the server side is mostly a new adapter.
- The Light SDK delivers pushes through UnifiedPush, with LightOS as the distributor.
  The tool receives an endpoint URL in ToolEntryPoint.onToolCreate (serverData.pushCredentials)
  and incoming push bytes in ToolEntryPoint.onPushNotification. Both are stubs today that only log.
- LightNotifications.post(title, text) posts a plain notification (needs POST_NOTIFICATIONS).

## 1. neoneon (server)

- FlamingoPushDevice.Platform: add `light`. For it, `token` holds the UnifiedPush endpoint URL
  and `environment` is ignored (or a new `none` value).
- PushDeviceController: validation per platform — ios keeps hex <= 200; light requires an
  https URL (longer limit, e.g. 2048), stored as sent, not lower-cased. Column may need widening
  (migration) if it's length-limited. DELETE takes the token in the path, so for light the URL
  must be percent-encoded, or add DELETE with a JSON body / delete by device id.
- New adapter UnifiedPushFlamingoPushNotifier: HTTP POST to the endpoint with a small JSON body
  {gameID, n, kind, title, body}, TTL header 24h, Urgency high, Topic = gameID (collapses like
  apns-collapse-id). 404/410 -> .deviceGone so the row is deleted. Encryption/VAPID: see open
  question A.
- A routing notifier that picks APNs or UnifiedPush by target.platform, installed in configure.
- Tests: controller validation for light, payload shape, routing, deviceGone handling, with the
  existing fake notifier. Update docs/flamingo-api.md.

## 2. flamingo-chess-light (tool)

- ToolEntryPoint.onToolCreate: collect pushCredentials; when an endpoint appears or changes and
  the player is registered, PUT /flamingo/players/:id/push-devices {token: url, platform: "light"}
  (signed, like other calls in FlamingoApi). Remember the last registered URL in DataStore,
  unregister the old one when it changes; retry later on failure.
- onPushNotification: decode the JSON; if that game is currently on screen (socket already
  shows the move) skip; otherwise LightNotifications.post(title, body), e.g.
  "blueberry764" / "played Nf3". Tapping it opens the tool (ideally that game).
- lighttool.toml / manifest: make sure POST_NOTIFICATIONS is declared and requested.
- Optional: Info -> Notifications on/off, which unregisters/registers the device.
- Tests: JSON decoding, the register-on-endpoint-change logic, "skip if game open" logic.
  Real delivery can only be tried on a Light Phone III or the emulator with LightOS installed as
  a system app (docs/system_app).
- Keep the change in tool/ and docs only (the repo rule: sdk/ and plugin/ follow light/main).

### Progress (tool side, on feat/light-push-notifications)

**Written, not compiled or tested here.** The machine it was written on has no JDK, no Android
SDK and no Gradle cache, and its disk was nearly full. Before merging:

```bash
./gradlew :tool:testDebugUnitTest
./gradlew check
```

- Done: `enablePushNotifications = true`; `PushRegistrar` (register once per launch once the
  player is registered, swap on a new endpoint, unregister when it goes away, retry on failure)
  with `FlamingoApi.registerPushDevice` / `unregisterPushDevice` (signed, body-form DELETE);
  `decodeFlamingoPush`; `shouldNotify` + `OpenGame` (skip the game on screen); a plain
  `LightNotifications.post`; `POST_NOTIFICATIONS` in `lighttool.toml`, asked once per install
  from the games list once it lists a game; the notification is cleared by the games list, or by
  opening its game. CLAUDE.md, "Push notifications", describes it all.
- Tests: `FlamingoPushTest` (decoding, skip-if-open), `PushRegistrarTest` (register / swap /
  unregister / retry against a fake API and store).
- **Gap — cold start.** `LightEntryPoint` gets no context, so `GamesListScreen` lends its own
  (`ToolContext`). A push that arrives in a process LightOS started just for it, with no screen
  run, can't be posted and is only logged. Registration is unaffected (it waits for a screen,
  which is where the player id comes from anyway). Fixing it needs Light to pass a context to
  `onToolCreate` / `onPushNotification` (or expose an application-scoped `SealedLightContext`).
- Tapping opens nothing in particular: `LightNotifications.post` sets no intent, so there is no
  opening a given game. LightOS marks the tool; the player opens it from there.
- Skipped: the optional notifications toggle.
- Untried: real delivery. Only a Light Phone III, or the emulator with LightOS as a system app
  (`docs/system_app`), with neoneon's branch deployed, can show it. Open question A (whether
  Light's relay accepts plain bodies) is still open.

## 3. Rollout

Deploy neoneon first (until then the PUT with platform "light" is a 422), then release the tool.

## Open questions

A. Does Light's push server expect WebPush (RFC 8291) encrypted bodies and VAPID? The SDK
   registers with an optional VAPID key and LightPushManager has "TODO save pubKeySet", so the
   tool can't currently hand the server the keys needed to encrypt. If Light's relay accepts a
   plain POST, we send plain JSON (it carries only a name and a move); otherwise we need the
   SDK to expose the key set, which is an upstream Light change.
B. Plain notification, or an "alert" that wakes the screen and brings the tool forward? Plan
   assumes a plain, quiet notification, in keeping with the Light Phone's spirit.
C. Notify for all events (like iOS) or only moves? Plan assumes all, matching iOS.
