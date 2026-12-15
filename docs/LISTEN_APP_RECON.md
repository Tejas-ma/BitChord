# Listen app recon notes

Read-only notes for the Listen Together app work. Based on `Devlopment` at
`8b55cab6`. All server addresses are written `<redacted>`. Chat backend is on
branch `test`, not on `Devlopment`.

## 1. Build setup
- Modules: `settings.gradle.kts` includes `:shared`, `:sharedUi` always;
  `:desktopUi`, `:desktopApp` unless `-Pbitchord.skipDesktop=true`; `:app`,
  `:tv`, `:wearos` only with an Android SDK and not `-Pbitchord.skipAndroid`.
- No version catalog, `buildSrc` or convention plugins: plugin versions in root
  `build.gradle.kts`, library versions in each module build file.
- Versions: Gradle `8.11.1`; AGP `8.10.1`; Kotlin `2.3.20`; Compose Multiplatform
  `1.10.3`; Compose BOM `2024.12.01`; R8 override `8.13.23`; Java target 17
  (CI JDK 21).
- `:app`: namespace `com.music.bitchord`; `compileSdk 37`, `targetSdk 36`,
  `minSdk 26`; flavors `dev`/`prod`; version from root extras (code 43, name
  "1.10.1"); CMake `3.22.1`, NDK `27.3.13750724`. `:shared` is `compileSdk 36`,
  `minSdk 26`.
- JSON: `kotlinx-serialization-json` `1.11.0` (app, jvmSharedMain), `1.7.3`
  (`commonMain`). Ktor `3.5.2` (`client-core`, `client-okhttp`,
  `client-websockets`, `client-content-negotiation`, `serialization-kotlinx-json`),
  `mockwebserver` `5.3.2`. Media3 `1.11.0`. Security Crypto `1.1.0-alpha06`.
- Coroutines: `kotlinx-coroutines-core` `1.10.2`, `guava` `1.9.0`, `test` `1.10.2`.
- DI: not present (no Hilt, Koin, Dagger); singletons are Kotlin `object`s.
- Kotlin Multiplatform: `:shared`, `:sharedUi`, `:desktopUi` (`androidTarget`,
  `jvm`, tvOS targets on macOS only).
- Shared with others: desktop (`desktopApp`) uses `:shared` + `:desktopUi`; TV
  uses `:shared` + `:sharedUi`; tvOS imports `Shared` XCFramework from `:shared`;
  Wear does not use `:shared` (only `wearos/protocol/.../WearProtocol.kt`); web
  is TypeScript with its own `web/shared`, no Kotlin module. Do not change
  `shared/src/commonMain/.../listentogether/*`, `sharedUi`, `desktopUi`,
  `tvosApp`, `wearos`, or `web` for phone-only work.

## 2. Listen-together client structure
All in `:app`, package `com.music.bitchord.data.listentogether` unless noted.
- `ListenTogether.kt` — `object ListenTogether` (1819 lines). Owns the Ktor
  `HttpClient(OkHttp)` with `WebSockets`, the single `DefaultClientWebSocketSession`
  (`session`), `socketJob`, `ServerClock`, and StateFlows `state`, `activity`,
  `customServerUrl`, `serverConnectionState`, `serverStatus`, `awaitingStart`.
  Android deps: `Context`, `SharedPreferences`, `ConnectivityManager`,
  `SystemClock.elapsedRealtime`, `BuildConfig`, `EncryptedPrefs`, `AppSettings`,
  `DebugLog`, `java.net.URI`. `State` fields: code, you, members, maxMembers,
  hostOnlyControl, playback, queue, connection, clockSynced, roundTripMs, error;
  `controlsLocked` is computed.
- `ServerClock.kt` — `:shared` `commonMain`. `class ServerClock(localNowMs)`:
  `record(sentAt, serverMs, receivedAt)` computes
  `offset = serverMs - (t0 + t1) / 2`, `roundTrip = t1 - t0`; keeps 12 samples
  with 120 s TTL; picks the smallest round trip. `expect class ClockLock` has
  actuals in `shared/src/jvmSharedMain/.../ClockLock.jvm.kt` and
  `shared/src/tvosMain/.../ClockLock.tvos.kt`. No Android dependency.
- `PartyModels.kt` — `:shared` `commonMain`. `@Serializable` wire models:
  `PartyTrack`, `PartyMember`, `PartyPlayback`, `PartyQueue`, `PartySnapshot`,
  `PartyPreview`, `PartyPreviewMember`, `PartyMembership`, `PartyActivity`,
  `JoinRequest`, `ApiError`. No Android dependency.
- Pure helpers in `:shared` `commonMain`: `PartyQueueReading.kt`
  (`partyQueueIndexOf`, `partyUpcomingAfter`) and `JamInvite.kt`
  (`object JamInvite`, public invite URL only; `ORIGIN` `<redacted>`).
- `JamInviteLink.kt` — `:app`. `object JamInviteLink` parses intents and holds
  `pending: StateFlow<ParsedJamInvite?>`; uses `android.content.Intent` and
  `java.net.URI`. `PartySecretStore.kt` and `PartyPseudonyms.kt` (`:app`) are
  pure: verified secure migration policy and pseudonym derivation.
- `PartySync.kt` — `:app` `com.music.bitchord.playback`. `class PartySync(scope,
  player)` reconciles the local player with `ListenTogether.state.playback`;
  created in `PlaybackService` (`PartySync(scope) { player }.also { it.start() }`),
  stopped on destroy. Android deps: `SystemClock`, Media3 `Player`/`ExoPlayer`.
  Drift constants: `DRIFT_LIMIT_MS = 1_200`, `DRIFT_STRIKES = 2`,
  `DRIFT_COOLDOWN_MS = 6_000`, `ALIGN_TOLERANCE_MS`. Sync logic: describe only.
- UI: `ui/screens/ListenTogetherScreen.kt` (`ListenTogetherScreen`,
  `ServerHealthRow`, `InAParty`, `PartyActivityList`), `ListenTogetherSheets.kt`
  (`CreatePartySheet`, `JoinPartySheet`, `JoinConfirmSheet`, `InviteSheet`),
  `PartyServerEditor.kt` (root-mounted card), `MainActivity.kt`.
```kotlin
// ListenTogether.kt
private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}
```
- Socket: `connect()` runs `runSocketLoop()`; connects to
  `${wsBase()}/ws/parties/$code` with `Authorization: Bearer <token>`, starts
  `pingLoop()` and `reportLoop()`, and calls `onFrame(text)`.
- Clock offset: `pingLoop()` sends `{"type":"ping","clientMs":...}` four times
  300 ms apart, then every `PING_INTERVAL_MS = 15_000`. `pong` goes to
  `clock.record`; `state.clockSynced`/`state.roundTripMs` update. `clock.reset()`
  runs on drop, leave and join.
- Reconnect: `runSocketLoop()` catches failures, resets the clock, waits a
  jittered delay, retries (section 9).
- Screen hooks: `LaunchedEffect(Unit) { ListenTogether.ensureConnected() }` and
  `DisposableEffect` calling `ListenTogether.setScreenActive(true/false)`.
- Unit-testable without a device: `ServerClock`, `PartyModels`, `JamInvite`,
  `PartyQueueReading`, `JamInviteLink.parseInvite`, `PartySecretStore`,
  `shouldSkipIdleProbe`/`computeHealthResolution`/`resolveServerConnection`, and
  `PartySync` (JVM tests with fakes). `ListenTogether` itself (Android + Ktor
  socket, private `onFrame`) is not unit-tested.

## 3. Server address
- Default: `BuildConfig.LISTEN_TOGETHER_SERVER` from `app/build.gradle.kts`
  (`LISTEN_TOGETHER_SERVER` property/env, else hardcoded `<redacted>`; blank is
  allowed) normalized into `ListenTogether.defaultServer`, invalid -> empty.
- Custom ("own server"): `_customServer`/`customServerUrl`, stored in
  `SharedPreferences("bitchord_listen_together")` key `server_url` via
  `setCustomServerUrl(normalizedUrl)`, which also runs a health resolution.
  Only one custom address is stored.
- Validation `parseAndNormalizeServerUrl(raw)`: trim; empty valid; reject
  whitespace; add `https://` if no scheme; allow only `http`/`https`; reject
  query, fragment, `.`/`..` path segments, ports outside 1..65535, bad hosts;
  return `Valid(normalized)` or `Invalid(ServerUrlError)`.
- `PartyServerEditor` (mounted from `MainActivity`) has Test (health probe),
  Save (`setCustomServerUrl`) and Remove (hidden while in a party).
- Health: `probeHealthWithLatency(serverUrl, timeoutMs)` does `GET <base>/healthz`
  and requires 2xx with body containing `"ok":true`; latency via `clock.nowMs()`.
  Timeouts `CUSTOM_SERVER_TIMEOUT_MS = 6_000`, `DEFAULT_SERVER_TIMEOUT_MS =
  30_000`, `HEALTH_TIMEOUT_MS = 45_000`. Monitor polls every 10 s only when
  screen active, socket not live, and not (off-party and metered); min gap 5 s;
  network `onAvailable` triggers one re-check.
- REST: `resolveHttpBase(server)` normalizes, uses `defaultServer` if blank, adds
  `https://` if no scheme. Endpoints: `/healthz`, `/api/parties`,
  `/api/parties/{code}` (`/join`, `/preview`, `/leave`).
- WebSocket: `wsBase()` takes active party server or effective idle server,
  `resolveHttpBase`, then `https://`->`wss://`, `http://`->`ws://`.
- Scheme: parser accepts `http` and `https`; `wsBase()` maps to `ws`/`wss`.
- Cleartext: manifest `android:usesCleartextTraffic="false"`; no
  `networkSecurityConfig` (`app/src/main/res/xml` has no network security file).
  So `http://` passes validation but the platform blocks cleartext.
- Redaction: `ListenTogether.redact()` replaces known bases and any
  `http(s)://`/`ws(s)://` strings in logs/errors with `<party server>`.
- Fallback: `resolveServerConnection` uses the default when custom is offline
  and default is online (`CustomFallback`). `createParty` retries on
  `defaultServer` after an eligible transport/5xx failure on custom; `joinParty`
  does not fall back.

## 4. Create and join flows
- Create: `CreatePartySheet` -> `ListenTogether.createParty(nickname, maxMembers)`
  -> `doCreateOnServer(effectiveIdleServerBase(), ...)`, with the fallback above.
  Posts `JoinRequest(userId, deviceId, displayName, avatarUrl)` to
  `/api/parties`, stores `activePartyServerBase`, token and code, resets clock,
  sets `State(... CONNECTING)`, calls `connect()`.
- Preview/join: `openPartyPreview(code, server)` -> `previewParty` ->
  `GET <base>/api/parties/{code}/preview`; a 404 with code `http_404` (plain-text
  router 404) becomes an empty `PartyPreview(code)`. `JoinConfirmSheet` on join:
  if `open.server != null || state.inParty`, calls
  `switchPartyWithRecovery(resolveSwitchTarget(open.server, customServer), code, nickname)`;
  else `joinParty(code, nickname)`.
- `joinParty` uses `resolveHttpBase(effectiveIdleServerBase())` and
  `doJoinOnServer`: checks 6-char code, `refuseIfRecentlyKicked`, posts to
  `/api/parties/{code}/join` with a stored token when present (`storedTokenFor`),
  commits state/token/server, calls `connect()`. No fallback.
- `JamInviteLink.parseInvite` accepts `bitchord://party/<CODE>?server=<SERVER>`
  (or `?code=`), and `https://<redacted>/invite/<CODE>?server=<SERVER>`. `server`
  is decoded and sanitized (adds `https://`, trims `/`, requires host); unknown
  scheme/host refused. `JamInvite` (`:shared`) accepts only the exact public
  invite URL prefix, cuts at `?`/`#`.
- Manifest intent filters (`app/src/main/AndroidManifest.xml`): (1) `VIEW` +
  `DEFAULT` + `BROWSABLE`, `https`, host `<redacted>`,
  `pathPattern="/invite/......"`, `autoVerify="true"`; (2) same actions/categories,
  scheme `bitchord`, host `party`.
- Invite page: backend `GET /invite/{code}` (`handleInviteLanding`) builds
  `deepLink = bitchord://party/<code>?server=<origin>` and
  `intentURI = intent://party/<code>?server=<origin>#Intent;scheme=bitchord;end`;
  `origin` is request scheme+host (`requestOrigin`; uses `X-Forwarded-Proto` only
  when `JAM_TRUST_PROXY`). The script sets `window.location.href` to `intentUri`
  on Android, else `deepLink`. The links are built in Go, not in the script.
- Reaching the app: `MainActivity.onCreate`/`onNewIntent` call
  `JamInviteLink.consume(intent)`; collected `pending` sets
  `activeJamInviteCode`/`activeJamInviteServer`, navigates to
  `Settings -> ListenTogether`, and passes them to `ListenTogetherScreen`.
- Fragment: `JamInviteLink.parseInvite` reads scheme, host, path, `rawQuery`
  only (`rawFragment` never read); `JamInvite` cuts at `#`; web `invite.ts`
  uses `URL.searchParams`, never `url.hash`; `intent://` `#Intent;...` is intent
  syntax. Any value after `#` (e.g. a future chat key) is dropped today.
- Server in invite: `inviteServer` goes to `openPartyPreview(code, server)`; if
  it differs from the active/effective server, `pendingServerSwitchInvite`
  shows a consent dialog, then preview loads from that server. Join uses
  `switchPartyWithRecovery` on that server with no idle fallback; the old party
  stays until target join succeeds.

## 5. Frame handling
- Server frames are parsed in `ListenTogether.onFrame(text)`:
  `json.parseToJsonElement(text).jsonObject`, then
  `when (frame["type"]?.jsonPrimitive?.content)` with `welcome`, `pong`, `state`,
  `queue`, `members`, `activity`, `error`, `bye`. No `else`: unknown frame types
  are ignored.
- JSON: `ignoreUnknownKeys = true`, `encodeDefaults = true`,
  `explicitNulls = false`; unknown JSON fields are ignored on every decode.
- `welcome`: `frame["party"]` decodes to `PartySnapshot` (missing/failed -> return);
  `frame["you"]` decodes to `PartyMember` (`runCatching`, nullable). Sets `code`,
  `you`, `members`, `maxMembers`, `hostOnlyControl`, `playback`, `queue`,
  `connection = LIVE`, `error = null`. Any extra top-level key, including an
  optional `features` array, is tolerated and ignored. `PartySnapshot` has no
  `features` field.
- No `features` or capability field is read anywhere in the client today.
- `state`: decodes `PartyPlayback`; drops `playback.seq < current.seq`; if
  `playback.queueSeq != queue.seq`, sends `{"type":"syncQueue"}`.
- `queue`: decodes `PartyQueue`; ignores older `seq`.
- `members`: decodes list; optional `maxMembers`/`hostOnlyControl` keep current
  when absent; refreshes `you` from the same member id.
- `pong`: reads `clientMs`/`serverMs`, calls `clock.record`.
- `activity`: appends `PartyActivity` (max 100).
- `error`: stores `message` in `state.error`; `bad_token`/`no_such_party` call
  `leaveParty()`.
- `bye`: `reason == "kicked"` records a 24 h kick block, then `leaveParty()`.

## 6. Chat integration points
- Chat would be a new `"chat"` branch in `ListenTogether.onFrame`. No chat
  model, state or UI exists.
- Messages would live on `ListenTogether.State` (or a new StateFlow in
  `ListenTogether`), with a `@Serializable` model in `shared/.../PartyModels.kt`
  if desktop/TV need it, else app-only. Note `:shared` is used by desktop/tvOS.
- Send action: a new method by `control(...)` in `ListenTogether.kt`, using the
  private `send(frame: JsonObject)` and `session` (as `control` does).
- Screens: `ListenTogetherScreen` in-party column (`InAParty`,
  `NowPlayingInTheParty`, `PartyActivityList`) or a new sheet in
  `ListenTogetherSheets.kt`. No chat view exists.
- Host-only: `State.hostOnlyControl` from `welcome.party` and `members`;
  `State.controlsLocked` gates controls; server enforces it.
- Kicked/bye path: `onFrame("bye")` with `reason == "kicked"` records the block
  then calls `leaveParty()`, which resets `State()`; `onFrame("error")` with
  `bad_token`/`no_such_party` also calls `leaveParty()`. No one-shot event flow
  exists; UI sees only reset state and `state.error`. A shared
  `StateFlow<PartyEvent>` fed from these branches could carry kick and chat
  notices.

## 7. Latency
- Ping: `pingLoop()` sends `{"type":"ping","clientMs":...}` four times at 300 ms
  on connect, then every 15 s (`PING_INTERVAL_MS`). `reportLoop()` sends
  `{"type":"report","positionMs":...,"isPlaying":...}` every 10 s
  (`REPORT_INTERVAL_MS`); it is not a ping.
- Pong: server echoes `clientMs` plus `serverMs`; `onFrame("pong")` calls
  `clock.record`. Round trip is measured and kept: `ServerClock` keeps the best
  sample's `roundTripMs`, exposed as `State.roundTripMs`.
- UI: `connectionLine(state)` shows `R.string.listen_together_in_sync` with
  `state.roundTripMs`; `ServerHealthRow` shows `/healthz` latency. A small badge
  could sit in `ServerHealthRow` trailing or beside `connectionLine` in
  `NowPlayingInTheParty`.
- Backend frame budget: on `Devlopment` (no chat) `JAM_FRAME_RATE_PER_SECOND`
  defaults to 30; `handleSocketFrame` calls `SpendFrameBudget(member)` for every
  inbound frame, including `ping` and `report`. Current load is about 0.17
  frames/s. One extra ping on resume fits (bucket 30, refill 30/s). On `test`,
  chat is handled before the frame budget and does not spend it. Recommendation:
  add no ping loop; reuse existing round trips (`state.roundTripMs`).

## 8. Server list
- Storage: `SharedPreferences` only; no DataStore, no Room in `:app`. Files:
  `bitchord_settings` (`AppSettings`), `bitchord_listen_together` (`server_url`,
  `party_code`, `device_id`, `party_nickname`, `party_kicked_until`), and
  encrypted `bitchord_party_secret` (party token, pseudonym key).
- Screens: `SettingsSheet`, `ListenTogetherScreen` (health group,
  `ServerHealthRow`), `PartyServerEditor` (one address field, Test/Save/Remove).
  No server list UI.
- Create/join pick: `effectiveIdleServerBase()` returns the single custom server
  if set, else `defaultServer`. `resolveServerConnection` can pick the default
  as health/create fallback. Invites can carry `?server=`.
- A server list with per-server status could go in the same prefs (JSON array)
  or a new file, probed with `probeHealthWithLatency`, shown in
  `ListenTogetherScreen`/`PartyServerEditor`; `resolveServerConnection` and
  `createParty` would walk the list. No service exists for this.

## 9. Lifecycle and recovery
- Socket scope: `CoroutineScope(SupervisorJob() + Dispatchers.IO)` inside the app
  process. Listen Together has no foreground service of its own. `PlaybackService`
  (`foregroundServiceType="mediaPlayback"`) hosts `PartySync` and keeps the
  process alive while music plays.
- `ListenTogetherScreen` calls `setScreenActive(true/false)` only while composed;
  that controls health polling, not the socket.
- Background: socket loop keeps retrying while the process lives. On process
  start, `ListenTogether.init()` reads `KEY_CODE`/token, then clears both and
  calls `releaseStaleSlot` for the old party. `ensureConnected()` only connects
  when `_state.value.code != null` and a token exists, so after process death the
  party is not rejoined.
- Reconnect (`runSocketLoop`): initial `backoffMs = 1_000L`; on connect success
  `backoffMs = 1_000L`; wait `delay(backoffMs / 2 + Random.nextLong(backoffMs + 1))`;
  then `backoffMs = (backoffMs * 2).coerceAtMost(30_000L)`. So first wait is
  500–1500 ms and ceiling is 15–45 s. The loop never gives up while the scope
  is active and code/token exist. It stops on `leaveParty()` (cancels
  `socketJob`) and the terminal `bye`/`error` paths. Ktor sets
  `pingInterval(20, SECONDS)` on the OkHttp engine.
- Return-to-foreground hook: not present in `ListenTogether`. `ProcessLifecycleOwner`
  is used by `AndroidPresence`, `PlaylistSync`, `DriveBackup`. Best hook: a
  `DefaultLifecycleObserver` in `ListenTogether.init()` on `ON_START` (refresh
  health / check socket), or `MainActivity.onStart`. Keep it away from
  `ServerClock`/`PartySync` logic.

## 10. Secrets and storage
- `auth/EncryptedPrefs.kt` wraps `EncryptedSharedPreferences`: `MasterKey`
  `AES256_GCM` in AndroidKeyStore, key scheme `AES256_SIV`, value `AES256_GCM`.
  `openSecure` (party token, pseudonym key) returns null on failure and callers
  fail closed; `open` has a plain fallback with stale-keyset repair/migration.
- `PartySecretStore` migrates the pseudonym key only after a verified secure
  write; no plaintext left on failure.
- Manifest: `allowBackup="true"`, `dataExtractionRules="@xml/data_extraction_rules"`,
  `fullBackupContent="@xml/backup_rules"`. Both XML files exclude
  `bitchord_listen_together.xml`, `bitchord_party_secret.xml`,
  `bitchord_party_secret_plain.xml` and other credential stores for backup and
  device transfer.
- R8: release `isMinifyEnabled = true`, `isShrinkResources = true`,
  `-dontobfuscate`; keeps `@Serializable com.music.bitchord.**` and `io.ktor.**`;
  BouncyCastle and platform crypto need no special rule.
- AES-GCM: standard `Cipher` `AES/GCM/NoPadding` + `GCMParameterSpec` is API
  19/21+, AndroidKeyStore AES keys API 23+. `minSdk` 26, so nothing extra is
  needed. 12-byte nonce matches the reference.

## 11. Tests and CI
- App unit tests: 182 files in `app/src/test`; run
  `./gradlew :app:testDevDebugUnitTest`. `unitTests.isReturnDefaultValues = true`.
- Shared tests: 50 files in `shared/src/commonTest` and `shared/src/jvmTest`; run
  `./gradlew :shared:jvmTest`. Desktop workflows also run `:desktopUi:jvmTest`,
  `:desktopApp:test`.
- Instrumented: 5 files in `app/src/androidTest`; run
  `./gradlew :app:connectedDevDebugAndroidTest`; need device/emulator; CI does
  not run them.
- CI: `android.yml` (unit tests `:app:testDevDebugUnitTest`, lint/build, APK
  upload); `check.yml` (Go backend); `web.yml` (pnpm typecheck/test/build);
  `tv.yml`; `tvos.yml`; `build-linux.yml`, `build-macos.yml`, `windows-exe.yml`
  (desktop build + JVM tests); `deploy-backend.yml`; `release.yml`.
- New unit tests for pure Kotlin/parsers run in CI without an emulator. Tests
  needing `Context`, `SharedPreferences`, a socket or real `ListenTogether`
  need fakes or instrumentation.

## 12. Plan (small pull requests, in order)
1. **(a) Server list, health/latency, create fallback.** Replace the single
   custom server with a list, probe each with `probeHealthWithLatency`, pick a
   fallback on create. Files: `ListenTogether.kt`, `ListenTogetherScreen.kt`,
   `PartyServerEditor.kt`, `strings.xml`. Medium; risk low; untestable without
   device: real probes, UI.
2. **(b) Plain chat gated on welcome features.** Read optional `features`, add
   `chat` branch, model and send action, tab only when `"chat"` listed. Files:
   `ListenTogether.kt`, `shared/.../PartyModels.kt`, `ListenTogetherScreen.kt`,
   `ListenTogetherSheets.kt`, `strings.xml`. Medium; risk none; untestable
   without device: live socket, Compose UI.
3. **(c) Encrypted chat, key in fragment, key storage, paste-key banner.**
   Preserve/parse `#` in app, backend invite page and web; store key in
   Keystore-backed storage; banner if missing. Files: `JamInviteLink.kt`,
   `JamInvite.kt`, `ListenTogether.kt`, `EncryptedPrefs.kt`, `backend/main.go`,
   `web/app/src/party/invite.ts`, `ListenTogetherScreen.kt`. Large; risk none;
   untestable without device: Keystore, invite round trips, browser/intent.
   Touches `web/`, forbidden now; needs a decision.
4. **(d) Latency badge.** Show `state.roundTripMs` in the party UI. Files:
   `ListenTogetherScreen.kt`, `strings.xml`. Small; risk none; untestable
   without device: visual.
5. **(e) Resume handling.** `ProcessLifecycleOwner` `ON_START` observer to
   re-check socket/health; no sync change. Files: `ListenTogether.kt`,
   `MainActivity.kt`. Medium; risk low; untestable without device:
   background/foreground, process death.
6. **(f) Signed server list.** Signed list with verification and trusted keys.
   Files: new shared model/verifier, `ListenTogether.kt`, `PartyServerEditor.kt`,
   tests. Large; risk none; untestable without device: real keys/rotation;
   format unclear.

## 13. Risks and open questions
Risks and possible bugs near these features:
- **Invite fragments are dropped.** `JamInviteLink.parseInvite`, `JamInvite`
  and web `invite.ts` ignore `#`. Backend `intent://...` uses
  `#Intent;scheme=bitchord;end`, so an app fragment cannot be appended without
  changing the link format. Blocks plan item (c).
- **Two invite parsers disagree.** `JamInvite` (`:shared`) accepts only the
  public origin; `JamInviteLink` (`:app`) accepts custom servers and returns
  code + server. The app uses `JamInviteLink`; update both for new links.
- **`http://` passes validation but is blocked.** Parser accepts `http` and
  `wsBase()` maps to `ws`, but manifest sets `usesCleartextTraffic="false"`
  with no network security config. Local/self-hosted plain HTTP fails.
- **Membership ends on process death.** `init()` clears code/token and releases
  the old slot; unclear whether intended.
- **Kick block uses wall clock.** `recordKick` stores `System.currentTimeMillis()
  + 24h`; changing the clock changes the block.
- **Server addresses are built into source/build scripts** (default server in
  `app/build.gradle.kts`; invite origin in `JamInvite.kt`, `JamInviteLink.kt`,
  manifest, web invite, backend). Keep them redacted.
- **Chat is not on `Devlopment`.** Backend chat is only on `test`; app must
  tolerate old servers (no `features`, unknown `chat` ignored).
- **Sync code must not change.** `ServerClock` and `PartySync` (two readings
  over 1200 ms, 6 s cooldown) are fixed; no plan item edits them.

Questions for the owner:
1. Which default servers, and how is trust decided?
2. Is `welcome.features` the only chat gate, and what should an old server show
   (hide chat, or disabled)?
3. Encrypted-chat key format and derivation, encoding in the fragment, and
   device storage?
4. Is editing `web/` allowed for the invite fragment, or only the Go page?
5. Migrate the single custom server into the list? How?
6. Should a dead process restore membership, or is ending it intended?
7. Allow plain `http://` servers (network security config)?
8. Latency badge from WebSocket RTT (`state.roundTripMs`) or `/healthz`? The
   WebSocket value is recommended.
9. Signed server list format, and who holds the signing key?
10. Chat history: memory only, or persisted?

## Recommendation
Reuse the existing client code in place and add small pieces. `ListenTogether`
already owns the socket, reconnect loop, server selection, state and invite
routing; `ServerClock` and `PartySync` already implement and test the sync
rules. A new module would duplicate the protocol and clock and create two places
that can drift. Put new pure models/parsers in `:shared` only if desktop and TV
need them; otherwise keep chat in `:app`. Do not touch `ServerClock`,
`PartySync`, `:sharedUi`, `:desktopUi`, `web`, or the Go backend except where a
plan item explicitly needs it.
