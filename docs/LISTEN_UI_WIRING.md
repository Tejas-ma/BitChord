# Listen Together UI wiring guide

Read-only analysis for the owner. Based on local branch `listen-clean` (`origin/Devlopment` plus 28 commits: 25 carried commits, F3 `14c72776` with a manual conflict fix in `ListenTogether.kt`, and two guide commits). All server addresses are written `<redacted>`. Snippets are suggestions only; nothing here is in source.

## 1. Server list screen

Existing pieces:
- `ui/screens/PartyServerEditor.kt:38-163` is a root-mounted card. It edits one address: `customServer` (41), `save` (53-88), `remove` (90-104), `onTest` (125-147), `onRemove` guarded by `!party.inParty` (152). It is mounted from `MainActivity.kt:6717-6721`; the screen opens it through `onEditServer` (`MainActivity.kt:3597`).
- Saving calls `ListenTogether.setCustomServerUrl` (`ListenTogether.kt:833-845`). That writes legacy pref `KEY_SERVER = "server_url"` (841, 1873) and calls `serverPool?.setLegacyServer` (843). `ServerPool.setLegacyServer` keeps one `"My server"` entry in step (`ServerPool.kt:187-251`). Migration is `ServerMigration.kt` via `createServerPool` (`ServerPoolSetup.kt:9-21`).
- Settings UI is `ListenTogetherScreen.kt:537-565` (one row for the custom server, locked in a party at 558). `ServerHealthRow` (591-629) is defined but not called (not present as a live row). `ServerConnectionLine` is 633-667.
- Models: `ServerEntry` (`servers/ServerEntry.kt:11-19`), `ServerSource` / `ServerTier` / `ServerStatus` / `PoolServer` (`servers/ServerModels.kt:3-26`). `ServerPool` exposes `servers` (33, user + registry combined), `best` (38), `add` (115), `remove` (130), `reorder` (141), `setEnabled` (152), `rename` (173), `refresh` (254), `invalidate` (256), `onForeground` (258), `setRegistryEntries` (60). The pool is private in `ListenTogether.kt:407`; no public accessor exists (not present). Add one (`ListenTogether.servers`, `bestServer`, wrappers for the six mutators) before a screen can observe it.

Where the list fits: replace or extend the `SettingsGroup` at `ListenTogetherScreen.kt:537-565` (or add a group before line 566). Keep `PartyServerEditor` for the add-by-address path, or open it from "Add server". Observe `pool.servers`, `pool.best`, and registry status if exposed.

Every row state (from `ServerStatus`, `ServerModels.kt:9-15`):

| State | UI |
| --- | --- |
| `Unknown` | gray dot, label + address |
| `Checking(wakingUp = true)` | gray dot + "Waking up..." |
| `Checking(wakingUp = false)` | gray dot + spinner |
| `Up(latencyMs)` | green under 100 ms, amber 100-250 ms, red over 250 ms; show ms |
| `Down(reason)` | gray/red dot + `reason` |
| `Full(untilMs)` | "Full" badge; still list the entry |

`ServerStatus.Up.latencyMs` uses the same thresholds as `LatencyLevel` (`latency/LatencyTracker.kt:15-23`). Also show: label, address, enabled switch (`setEnabled`; registry ids store an override), source label (`ServerSource`: USER, BUILTIN, REGISTRY), tier label (`ServerTier`: OFFICIAL, COMMUNITY), "Best" on `pool.best.id`, and registry switches. Registry entries default on only for OFFICIAL (`ServerPool.kt:71`), so COMMUNITY entries are off by default; `setEnabled` persists overrides (`ServerPool.kt:152-171`), and overrides for ids absent from the latest registry are pruned (60-68).

New strings: `listen_together_servers_title` "Party servers"; `listen_together_server_add` "Add server"; `listen_together_server_add_title` "Add a party server"; `listen_together_server_name` "Name"; `listen_together_server_address` "Address"; `listen_together_server_rename` "Rename"; `listen_together_server_remove` "Remove"; `listen_together_server_default_badge` "Default"; `listen_together_server_best_badge` "Best"; `listen_together_server_status_waking` "Waking up…"; `listen_together_server_status_unknown` "Unknown"; `listen_together_server_status_up` "Online · %1$d ms"; `listen_together_server_status_down` "Down: %1$s"; `listen_together_server_status_full` "Full"; `listen_together_server_source_user` "Yours"; `listen_together_server_source_builtin` "Built in"; `listen_together_server_source_registry` "Registry"; `listen_together_server_tier_official` "Official"; `listen_together_server_tier_community` "Community"; `listen_together_server_registry_official` "Official servers"; `listen_together_server_registry_community` "Community servers"; `listen_together_server_registry_community_off` "Community servers are off by default."; `listen_together_server_add_duplicate` "That server is already in the list."; `listen_together_server_add_full` "You can add up to %1$d servers."; `listen_together_server_add_invalid` "That address is not valid."

Risks: legacy `server_url` / `setLegacyServer` can move or remove "My server" while editing; `add` rejects duplicates and caps at 12 (`ServerPoolOptions.MAX_SERVERS`); changing server in a party is blocked at 558; show registry addresses only from verified entries.

## 2. Chat tab or sheet inside the party screen

Current state: **not present**. No UI reads `ListenTogether.chat` (grep of `ui` finds no `chat.messages`, `chat.availability`, `submitKeyText`, or `sendChat`).

Engine: `ListenTogether.chat = ChatInbox()` (`ListenTogether.kt:286`); `messages`, `availability`, `mode` are `StateFlow`s and `events` is a `SharedFlow` (`chat/ChatInbox.kt:66-83`); send with `ListenTogether.sendChat(text)` (`ListenTogether.kt:1220-1221`); `ChatMessage`/`ChatContent` (`chat/ChatModels.kt:9-43`), `ChatAvailability` (45-59), `ChatMode` (61-65), `ChatEvent` (84-98), `SendResult` (72-82). Cap is `ChatInbox.MAX_MESSAGES = 200` (`chat/ChatInbox.kt:404`); `appendLocked` keeps the last 200 (384-391). `events` buffer is 16 with `DROP_OLDEST` (78-82).

Hook: inside the `else` party branch at `ListenTogetherScreen.kt:497-509` (where `InAParty` is drawn), add a tab row or a sheet action "Chat". Only build it when `ListenTogether.chat.availability` is not `Unavailable`. Collect the three `StateFlow`s with `collectAsStateWithLifecycle`; collect `events` in a `LaunchedEffect`.

Engine lines already touched for this screen (chat UI only, no behaviour change): `ui/screens/ChatUiLogic.kt` maps `SendResult.RateLimited` to `ChatNotice.RateLimited` and ignores the two new events; `ui/screens/ListenTogetherChat.kt` ignores `ChatEvent.KeyRequested` and `ChatEvent.SafetyCode` in its event collector. The panel, request card and safety code below replace that plain handling.

Key sharing (new). With the server listing `chat-e2ee` and the mode Encrypted, `ChatInbox` runs one key-sharing session per party. Observe `ListenTogether.chat.keyStatus` (`chat/ChatModels.kt`): `Idle`, `Waiting` ("Getting the key..."), `Received(version)`, `Refused(reason)`, `NoKey`, `ServerLimitTooLow`. Observe `ListenTogether.chat.events` for `KeyRequested(memberId, displayName)` (ASK policy: show "Allow <name> to read the chat?" with allow/deny, call `chat.allowKey(id)` / `chat.denyKey(id)`) and `SafetyCode(code)` (show the six digits with "Compare this code in person with the others."). `chat.safetyCode()` returns the current code; `chat.keyVersionLimitReached` warns that no newer key can be made. `chat.setSharePolicy(AUTO | ASK | PRIVATE)` sets the host policy: AUTO gives everyone the key, ASK asks the host first, PRIVATE needs the invite link. `availability` becomes `EncryptedReady` as soon as a key arrives; do not render the paste field before that point.

Rows: `ChatContent.Text(text, encrypted = false)` -> plain row, no lock; `Text(..., encrypted = true)` -> lock icon; `Unreadable(NoKey)` -> "Encrypted message - waiting for the key." (the manual paste field stays as a fallback); `Unreadable(AuthFailed)` -> "Encrypted message - the key does not match."; `Unreadable(BadFormat)` -> "Encrypted message could not be read." Show the mode (Encrypted / Plain) and a control if the user may switch it. Scroll: `LazyColumn`, on `messages.size` change scroll to the last item while the user is near the bottom.

Send budget (`chat/ChatOptions.kt`): this device sends at most **4 frames at once** and refills **0.6 per second**. The Go server allows 5 at once and 0.7 per second; the listen-hub allows 5 per 7000 ms. Chat frames and key-sharing frames spend the same budget, and key-sharing keeps its own cap of 3 frames per 5 s. When the server still answers `chat_rate_limited`, the client empties its budget and backs off 1 s, then 2 s, 4 s, up to 8 s.

Handle `SendResult`: `Sent` clear field (a message that waits up to 5 s for the shared send budget also counts as `Sent`); `RateLimited` show a short "Slow down" hint (`listen_together_chat_err_rate_limited_send`) and say that the message was **not** sent: it is not queued and not retried, so keep the text in the field; `Empty` / `TooLong` show the matching error; `ChatUnavailable` hide or disable input; `EncryptionUnavailable` show the plain-only message; `NeedsKey` show the key banner; `NotConnected` show "Reconnecting...". Map `ChatEvent.Rejected(code)`: `chat_empty` "Message is empty."; `chat_too_long` "Message is too long."; `chat_rate_limited` "Too many chat messages at once."; `chat_invalid` "Encrypted chat frame is invalid."; `chat_plaintext_refused` "This party only accepts encrypted messages."

New strings: `listen_together_key_waiting` "Getting the key…"; `listen_together_key_needs_link` "This room needs the invite link."; `listen_together_key_ask` "Allow %1$s to read the chat?"; `listen_together_key_ask_allow` "Allow"; `listen_together_key_ask_deny` "Don't allow"; `listen_together_key_no_key` "No key yet. Ask someone in the room for the invite link."; `listen_together_key_limit_low` "This server's message limit is too small for encrypted chat."; `listen_together_key_safety_title` "Safety code"; `listen_together_key_safety_hint` "Compare this code in person with the others. If it matches, no one else has the key."; `listen_together_key_policy_title` "Who gets the key"; `listen_together_key_policy_auto` "Everyone in the room"; `listen_together_key_policy_auto_hint` "The key is sent to each member as they join."; `listen_together_key_policy_ask` "Ask me first"; `listen_together_key_policy_ask_hint` "You approve each member before they get the key."; `listen_together_key_policy_private` "Invite link only"; `listen_together_key_policy_private_hint` "Only people who open the invite link get the key."; `listen_together_chat_err_rate_limited_send` "Wait a moment, then send again."; `listen_together_chat_tab` "Chat"; `listen_together_chat_hint` "Message"; `listen_together_chat_send` "Send"; `listen_together_chat_mode_encrypted` "Encrypted"; `listen_together_chat_mode_plain` "Plain text"; `listen_together_chat_locked` "Encrypted"; `listen_together_chat_plain_badge` "Plain text"; `listen_together_chat_unreadable_no_key` "Encrypted message - paste the key to read it."; `listen_together_chat_unreadable_auth_failed` "Encrypted message - the key does not match."; `listen_together_chat_unreadable_bad_format` "Encrypted message could not be read."; `listen_together_chat_err_empty` "Message is empty."; `listen_together_chat_err_too_long` "Message is too long."; `listen_together_chat_err_rate_limited` "Too many chat messages at once."; `listen_together_chat_err_invalid` "Encrypted chat frame is invalid."; `listen_together_chat_err_plaintext_refused` "This party only accepts encrypted messages."; `listen_together_chat_err_needs_key` "Enter the room key to send encrypted messages."; `listen_together_chat_err_not_connected` "Reconnecting to the party…"; `listen_together_chat_cap_hint` "Only the latest 200 messages are kept."

Risks: history is memory only and resets on leave or a different welcome (`ChatInbox.onLeave` 296-317, `onWelcome` 105-160); `events` can drop old events; `send` is fire-and-forget (`ListenTogether.kt:1223-1229`), so `Sent` does not prove delivery; never log text or keys.

## 3. Key banner and key controls

Current state: **not present** in UI. The room key now arrives by itself: a code-only joiner asks for it and a link joiner proves it in the invite link. Read `ListenTogether.chat.keyStatus` and render one of these states instead of a single paste banner:

| `keyStatus` | What the screen shows |
| --- | --- |
| `Idle` | nothing (no encrypted chat in this party) |
| `Waiting` | "Getting the key…" with a spinner |
| `Received` | the safety code and the policy toggle |
| `Refused(NeedsInviteLink)` | "This room needs the invite link." |
| `Refused(Declined)` | "The host did not let this device in." |
| `Refused(Other)` | "The key could not be shared." |
| `NoKey` | "No key yet. Ask someone in the room for the invite link." |
| `ServerLimitTooLow` | "This server's message limit is too small for encrypted chat." |

When `ChatEvent.KeyRequested` arrives (ASK policy), show "Allow <name> to read the chat?" with two buttons that call `ListenTogether.chat.allowKey(memberId)` and `ListenTogether.chat.denyKey(memberId)`. When `ChatEvent.SafetyCode` arrives, show the code with the hint to compare it in person. Offer the policy toggle (`setSharePolicy`) only to the host: AUTO "Everyone in the room", ASK "Ask me first", PRIVATE "Invite link only".

The manual paste field stays as a fallback under `EncryptedNeedsKey`. Submit with `ListenTogether.chat.submitKeyText(text)` (`chat/ChatInbox.kt`): accepts a bare 43-character key or an invite link, returns `false` on bad input (show an inline error, keep the text), and clears on `true`. Observe `ListenTogether.chat.events` for `ChatEvent.KeyAccepted` (`chat/ChatModels.kt:92`, emitted at `ChatInbox.kt:198`) and dismiss the banner or show a brief confirmation.

Hook: in the party branch near the chat section (`ListenTogetherScreen.kt:497-509`), or immediately above the chat rows. Do not show it when there is no party.

New strings: `listen_together_key_banner_title` "Room key"; `listen_together_key_banner_subtitle` "Paste the key or invite link to read and send encrypted chat."; `listen_together_key_banner_hint` "Room key or invite link"; `listen_together_key_banner_action` "Use key"; `listen_together_key_banner_error` "That is not a valid key or invite link."; `listen_together_key_accepted` "Key accepted."

Risks: a link with `?k=` in the query is rejected for https links (only `#k=` is read), so an old link shows the error; `clearKey` removes the persisted key (`ChatInbox.kt:203-211`), so the banner must reappear when availability drops; never display the key or link.

## 4. Invite sheet

Current build: `ListenTogetherScreen.kt:189-190` has the helper `val inviteLinkFor: (String) -> String = ListenTogether::inviteLink`. `shareInvite` (193-208) builds the chooser text at 195-197 from `inviteLinkFor(partyCode)` plus `listen_together_share_text`; 198-206 opens the system chooser with `Intent.EXTRA_TEXT = message`. `PartySheet.Invite -> InviteSheet(...)` at 445-460 passes `link = inviteLinkFor(state.code.orEmpty())` (447); `onShareLink` (448-451) calls `shareInvite`; `onCopyCode` (452-459) copies only the code. The existing `ListenTogether.inviteLink(code)` helper (`ListenTogether.kt:437-441`) stays for flows without a key; it calls `JamInviteLink.url` (`JamInviteLink.kt:87-94`) and never includes a key. `InviteSheet` is `ListenTogetherSheets.kt:662-726`: "Share link" button (676-685), text at 694-702, QR at `QrCode(content = link, size = 132.dp)` (724). Other paths: `onCopy` at `ListenTogetherScreen.kt:501` copies the code only; clipboard link action is not present; separate app-link display is not present. `JamInviteLink.links` (`JamInviteLink.kt:108-116`) calls `url` and `schemeUrl`; without a key it returns exactly `url` / `schemeUrl`, and with a key it adds `#k=` and `&k=`. `JamInviteLink.schemeUrl` exists (`JamInviteLink.kt:96-105`) but has no production caller (tests only).

Replacement on this branch: `ListenTogether.activeInviteLinks()` (`ListenTogether.kt:443-446`, carried from F3 `14c72776`):

```kotlin
fun activeInviteLinks(): InviteLinks? = _state.value.code?.let { code ->
    val host = activePartyServerBase()
    JamInviteLink.links(code, if (host == null || host == defaultServer) null else host, chat.keyFor(code))
}
```

It returns `InviteLinks?` with `webLink` and `appLink`, or `null` when there is no party. Owner switch: in `PartySheet.Invite` (445-460), capture `val links = ListenTogether.activeInviteLinks()` and pass `link = links?.webLink.orEmpty()` at line 447; change `shareInvite` (193-208) to use `links?.webLink`; keep `inviteLinkFor` / `inviteLink(code)` for flows without a key. Suggested shape:

```kotlin
val links = ListenTogether.activeInviteLinks()
// web link: links?.webLink (already has #k=<key> when held)
// app link: links?.appLink (already has server and &k=<key> when held)
// chooser text -> links?.webLink; QR content -> links?.webLink
// add copy actions for links?.webLink and links?.appLink
```

States: no party (`null`) hide invite actions; party without key (plain room or old server) show links without key; party with key show `#k=` web link and `&k=` app link, plus note "Anyone with this link can read the chat. The server cannot." After a rekey in PRIVATE mode the links carry the current key, so read `ListenTogether.activeInviteLinks()` again whenever `chat.keyStatus` changes; an old link is then refused by the room. New strings: `listen_together_invite_key_note` "Anyone with this link can read the chat. The server cannot."; `listen_together_share_app_link` "Share app link"; `listen_together_copy_link` "Copy link"; `listen_together_copy_app_link` "Copy app link"; `listen_together_link_copied` "Link copied."

Paths that drop the key without the switch: share intent, QR, and any new clipboard-link action built from old `inviteLinkFor`. `onCopyCode` is safe (code only). Risks: reconcile `activeInviteLinks` with Devlopment's `inviteLink`; `InviteLinks.toString()` is redacted, but never put a key in UI text; a web fragment key is never sent to the server; old links may lack a key.

## 5. Join by typed code

Current flow: `JoinPartySheet` (`ListenTogetherSheets.kt:430-467`), `PartyCodeField` (448), submit (457-466); opened from `PartyLanding.onJoin` (`ListenTogetherScreen.kt:495`). `PartySheet.JoinCode` at `ListenTogetherScreen.kt:374-389` filters to letters/digits, uppercase, 6 chars; `onSubmit` (388) calls `openPartyPreview(codeInput, null)`. `openPartyPreview` (216-226) calls `ListenTogether.previewParty` (`ListenTogether.kt:1734-1772`) and opens `PartySheet.Confirm` (`JoinConfirmSheet`, `ListenTogetherSheets.kt:544-...`). On confirm (391-443), a named server or an active party calls `switchPartyWithRecovery` (419); else `joinParty` (432). Invite with a named server: `MainActivity.kt:1091-1101` stores `activeJamInviteCode`/`Server` from `JamInviteLink.pending`; the `LaunchedEffect(inviteCode, inviteServer, signedIn)` at `ListenTogetherScreen.kt:240-267` compares servers, shows the consent dialog at 270-336, then previews the target. `JamInviteLink.consume` stores a parsed fragment key in `InviteKeyHolder`. `ListenTogether.findServerForCode(code)` exists at `ListenTogether.kt:1774-1781` but has **no caller** (not present); it returns `RouteResult` (`router/RouteModels.kt:27-49`).

Hook: replace `onSubmit = { openPartyPreview(codeInput, null) }` at `ListenTogetherScreen.kt:388` with a lookup that calls `ListenTogether.findServerForCode(codeInput)` when no invite server is named, then opens preview with the found address or shows an error.

| Result | Message / next step |
| --- | --- |
| `Found` | Open confirm preview on `address` |
| `Ambiguous(matches)` | List matching servers by `hostName` or label; let user pick, then preview |
| `NotFound(partial = false)` | "No party with that code was found."; let user edit |
| `NotFound(partial = true)` | "No party with that code was found on all servers. Some servers did not answer."; offer retry |
| `InvalidCode` | "A party code is six letters or digits." |
| `NoServers` | "No party servers are enabled."; link to the server list |

New strings: `listen_together_code_searching` "Looking for the party…"; `listen_together_code_not_found` "No party with that code was found."; `listen_together_code_not_found_partial` "No party with that code was found on all servers. Some servers did not answer."; `listen_together_code_ambiguous` "That code exists on more than one server. Choose one."; `listen_together_code_invalid` "A party code is six letters or digits."; `listen_together_code_no_servers` "No party servers are enabled."; `listen_together_code_pick_server` "Join on %1$s"; `listen_together_code_retry` "Try again".

Risks: `findServerForCode` only sees `serverPool` candidates and enabled entries; negative cache lasts 10 seconds (`RouterOptions`); it bypasses the `pendingServerSwitchInvite` consent, so keep that dialog for named-server invites; untrusted community servers are skipped unless `includeUntrusted = true`, which the UI should not pass by default.

## 6. Latency badge

Current state: **not present** using `ListenTogether.latency`. `latency` is a `LatencyTracker` at `ListenTogether.kt:266`; `latencyMs` and `latencyLevel` `StateFlow`s are at `latency/LatencyTracker.kt:36-39`; levels are `Disconnected`, `Good` (<100 ms), `Fair` (<=250 ms), `Poor` (else), from `LatencyLevel.from` (18-24). Nothing in UI collects `latency.latencyLevel` (not present).

Hook near the connection line: `connectionLine(state)` at `ListenTogetherScreen.kt:978-985`, drawn in `NowPlayingInTheParty` at 948 and 967-971 (uses `state.connection`, `state.clockSynced`, `state.roundTripMs`). `ServerConnectionLine` (`ListenTogetherScreen.kt:633-667`) is drawn under the custom server row at line 561 and uses `/healthz` latency. Add the badge beside `connectionLine` (`ListenTogetherScreen.kt:941-973`), or in the party header near the code. Collect `ListenTogether.latency.latencyMs` and `.latencyLevel`. Render `Disconnected` gray, `Good` green, `Fair` amber, `Poor` red, with ms when non-null. New strings: `listen_together_latency_disconnected` "Disconnected"; `listen_together_latency_good` "Good"; `listen_together_latency_fair` "Fair"; `listen_together_latency_poor` "Poor"; `listen_together_latency_ms` "%1$d ms"; `listen_together_latency_description` "Connection quality: %1$s".

Risks: `NowPlayingInTheParty` ticks every 250 ms for the playhead; only read flows there. `latency` can be `Disconnected` before the first pong even when live; `state.roundTripMs` is a different clock sample, so keep the badge on `latency`.

## 7. Strings and translations

`LocaleStringsTest` (`app/src/test/java/com/music/bitchord/LocaleStringsTest.kt:17-97`) parameterises over `SUPPORTED_LANGUAGES` (`ui/components/AppLanguageDialog.kt:73`) minus `en`, `morse`, `binary`, and asserts every translatable key in `values/strings.xml` exists in every `values-<qualifier>/strings.xml`. `AllLocaleCataloguesTest` (same file, after line 99) scans every `values-*` directory and checks the same keys. Keys with `translatable="false"` are excluded from both. There is no translation script for existing catalogues; `tools/gen_batch2_locales.py` only seeded new Batch 2 folders from English.

Process to keep the test green: (1) add each `<string name="...">English text</string>` to `app/src/main/res/values/strings.xml`; (2) add the same key to every `app/src/main/res/values-*/strings.xml` folder (75+ catalogues; an English placeholder is acceptable, as Batch 2 did); (3) escape apostrophes and keep `%1$s` / `%1$d` placeholders; (4) run `./gradlew :app:testDevDebugUnitTest --tests "com.music.bitchord.LocaleStringsTest" --tests "com.music.bitchord.AllLocaleCataloguesTest"`. English-only is allowed only if marked `translatable="false"`; otherwise no. Desktop catalogues (`desktopApp/src/main/resources/strings/*.xml`) are separate and not checked by `LocaleStringsTest`. All new strings are listed in items 1-6 above.

## 8. Build configuration to add by hand

Locations: default server today is `app/build.gradle.kts:50-54` (reads `LISTEN_TOGETHER_SERVER` from root `local.properties` or env, default `<redacted>`), exposed as `BuildConfig.LISTEN_TOGETHER_SERVER` at 107-111 and read in `ListenTogether.kt:397-399`. `local.properties` is gitignored (`.gitignore:11-12`); `gradle.properties` is committed, so do not put private values there. Existing private values use `local.properties` or env and become `BuildConfig` fields: `LASTFM_API_KEY` / `LASTFM_SECRET` (`app/build.gradle.kts:27-37,104-105`), `ADDON_AUTH_SERVER` (57-71,112-116), signing via `keystore.properties` (17-22, example `keystore.properties.example`, gitignored at `.gitignore:32-35`).

Suggested default-servers property beside `listenTogetherServer`:

```kotlin
val listenTogetherServers: String = (
    localProps.getProperty("LISTEN_TOGETHER_SERVERS")
        ?: System.getenv("LISTEN_TOGETHER_SERVERS")
        ?: ""
    ).trim()
```

Add a `buildConfigField("String", "LISTEN_TOGETHER_SERVERS", "\"${...}\"")` near line 107. The default-servers parameter is now clear from this branch's code. Current call in `ListenTogether.init` (`ListenTogether.kt:752-758`):

```kotlin
val serverStore = PrefsServerListStore(appContext)
val overrideStore = PrefsRegistryOverrideStore(appContext)
serverPool = createServerPool(scope, serverStore, { address ->
    probeHealthWithLatency(address, 3_000L).let {
        if (it.isOnline) PoolProbeResult.Up(it.latencyMs) else PoolProbeResult.Failed("offline")
    }
}, clock::nowMs, normalizedSaved.ifBlank { null }, defaultServer, overrideStore)
```

`createServerPool` (`ServerPoolSetup.kt:7-18`) takes one `defaultServer: String` (line 13) and already passes a lambda to migration at line 16: `migrateIfNeeded(store, legacyCustom) { listOf(defaultServer) }`. `migrateIfNeeded` itself takes `defaults: () -> List<String>` (`ServerMigration.kt:54-58`) and creates one built-in entry per address, named "Default", "Default 2", "Default 3", ... (`ServerMigration.kt:6-34`). To support several defaults, change the parameter on line 13 to `defaults: () -> List<String>` (or add a list parameter), change line 16 to `migrateIfNeeded(store, legacyCustom, defaults)`, and in the `ListenTogether.kt:758` call pass `{ parsedDefaults }` (split `BuildConfig.LISTEN_TOGETHER_SERVERS` on commas/newlines, keeping `defaultServer` as one entry) in place of `defaultServer`. Keep `defaultServer` unchanged for `resolveHttpBase` and the single-server fallback.

CI note: pushes to `listen-clean` trigger no GitHub Actions workflow. The dev debug APK is built by `.github/workflows/check.yml` after `Devlopment` is updated (artifact `bitchord-dev-debug`).

Registry: `RegistryConfig(url, keys)` is `registry/RegistryModels.kt:23-27`; `TrustedKey(keyId, publicKey)` is at 21. `RegistryClient` is built at `ListenTogether.kt:759` with `configProvider = { null }`, so the registry is off today. Turn it on with a URL and keys from `local.properties` / env:

```kotlin
val registryUrl: String = (
    localProps.getProperty("LISTEN_REGISTRY_URL")
        ?: System.getenv("LISTEN_REGISTRY_URL")
        ?: ""
    ).trim()
// plus LISTEN_REGISTRY_KEYS (e.g. id|base64,id|base64) or separate fields
```

```kotlin
registryClient = RegistryClient(
    registryFetch(http),
    AndroidRegistryCacheStore(appContext),
    { if (registryUrl.isBlank() || registryKeys.isEmpty()) null else RegistryConfig(registryUrl, registryKeys) },
    clock::nowMs,
)
```

If the repository is public, do not commit the registry URL or keys (and do not commit new server addresses); use `local.properties` or CI secrets, like `LISTEN_TOGETHER_SERVER` and `LASTFM_*`. The built-in default server is already in the committed build file today (`<redacted>`), so treat that as a known issue, not a pattern to copy.

## 9. Manual test plan for two devices

| Test | Steps | Expected |
| --- | --- | --- |
| Create | A signs in, taps Create, size 5 | Code appears, state live; with e2ee a room key is created at welcome (`markCreatedParty` / `createForNewParty`), invite links include `#k=`, invite sheet opens after delay |
| Join by link | B opens the web link with `#k=` | App opens Listen Together, preview shows host; confirm joins A; no key paste needed; QR/share show the same link |
| Join by typed code | B enters 6 chars, no link | Preview finds server via pool; confirm joins; no key -> `EncryptedNeedsKey` and key banner |
| Chat plain | Both on a server with only `"chat"`, mode Plain | Messages appear both devices without lock; plain mode label shown |
| Chat encrypted | Both on `"chat" + "chat-e2ee"` with key | Messages decrypt both devices with lock; no plaintext in logs |
| Join code then paste key | B joins by code, pastes A's key or invite link | `submitKeyText` true; `KeyAccepted`; retained messages decrypt; `EncryptedReady` |
| Kick | Host removes B | B leaves; cannot rejoin for 24 h (`KICK_BLOCK_MS`) |
| Background 1 minute | A backgrounds while B stays | A reconnects on return; resume check pings once; state stays in party; playback catches up |
| Airplane mode 10 seconds | Toggle flight mode on A | Socket drops, connection goes CONNECTING/offline; on return `onNetworkChanged` invalidates pool and reconnects; no duplicate membership |
| Kill first server and create | Stop primary/deprioritized server, create a room | `createWithFallback` tries next candidate; room is created on a healthy server; invite points at that server |
| Old server without chat | Join a server with no `features` | `chat.availability == Unavailable`; chat tab hidden; plain join/create still works; `chat-e2ee` absent drops any stored key |

## 10. Risks and open questions

- **F3 conflict (resolved):** `listen-clean` carries F3 as `14c72776`. `ListenTogether.inviteLink(code)` (`ListenTogether.kt:437-441`) stays for key-less flows; `ListenTogether.activeInviteLinks()` (`443-446`) adds links with the room key; `ListenTogetherScreen.kt:190` still calls `inviteLink` until the invite sheet is wired.
- **No public pool access:** `serverPool` is private (`ListenTogether.kt:407`); no flow exposes `PoolServer`, `best`, or registry status. A server list needs new API first. `servers` combines user and registry entries.
- **Two server stores:** `PartyServerEditor` writes `server_url` and calls `setLegacyServer`, while the list uses `server_list_v1`; edits can move or delete "My server". Decide whether the legacy row stays or is removed.
- **Chat history is memory only**, cleared on leave/different welcome, capped at 200. The engine and `sendChat` exist, but no UI calls them yet.
- **Invite keys:** `#k=` is read only from the fragment for https links; old links and `?k=` are rejected. Wire `activeInviteLinks` into share, QR, and any clipboard action or those paths drop the key.
- **Registry is off** (`configProvider = { null }`, `ListenTogether.kt:753`) until URL/keys are added; community entries are disabled by default.
- **Latency sources differ:** `latency.latencyLevel` is WebSocket pong median, `state.roundTripMs` is the clock sample, `ServerConnectionLine` is `/healthz`. Show one source on screen.
- **Translations:** `LocaleStringsTest` fails for any new English key missing from any `values-*` catalogue; `translatable="false"` is the only escape.
- **Secrets:** never display or log room keys, `#k=` invite links, tokens, or server addresses; reuse `redact` and redacted `toString` models.
- **Open questions:** chat tab or sheet; show key banner for old servers; show disabled servers in the list; ambiguous code routing: server picker or prefer the current reliable server; how `LISTEN_TOGETHER_SERVERS` merges with the legacy single server on upgrade?

## 11. Chat notifications

The engine, the notifier and the tracker are in source. The screen work is not: no composable reads the badge yet, and no setting exposes the switches. This section says what the owner must wire.

### What to observe

- `ListenTogether.chat.unreadCount` (`ChatInbox`, backed by `ChatUnreadTracker`): a `StateFlow<Int>` for the in-app badge. It counts other people's messages only while the chat is not visible, and it counts a muted party too.
- `ChatInbox.messages` stays the list the chat sheet draws. A message is not marked read by drawing it; only the calls below clear the count.

### What to call

| When | Call |
| --- | --- |
| The chat sheet opens | `ListenTogether.chat.setChatVisible(true)` |
| The chat sheet closes or leaves the composition | `ListenTogether.chat.setChatVisible(false)` |
| The user reads the list (e.g. the sheet pauses, or a "mark read" action) | `ListenTogether.chat.markAllRead()` |
| The user mutes this party | `ListenTogether.chatNotifications.muteParty(code, true/false)` |
| The user changes the switches | `ChatNotificationPrefs(context).enabled = ...` / `.showText = ...` |

`setChatVisible(true)` also marks everything read. Leaving the party clears the tracker (`ListenTogether.leaveParty`), and so does going to the foreground or opening the chat.

### Settings the owner should expose

1. **Chat notifications** on or off (`chat_notifications_enabled`, default on) — the master switch.
2. **Show message text** on or off (`chat_notification_show_text`, default off). With it off every line reads "Alex sent a message".
3. **Mute this party** — in memory only, per party code; a muted party still shows the in-app badge and never posts a notification.

`ChatNotificationPrefs` reads and writes both switches in `bitchord_listen_together.xml`, which `app/src/main/res/xml/backup_rules.xml:32` and `app/src/main/res/xml/data_extraction_rules.xml:25,56` already exclude from cloud backup and device transfer. Never add message content to that file; the notifier never does.

### Permission on Android 13 and newer

`POST_NOTIFICATIONS` is already declared (`app/src/main/AndroidManifest.xml:22`), so no manifest change is needed. The system still asks the user, and on Android 13+ the app must request it at runtime before anything shows:

```kotlin
// Ask once, from the Listen Together settings, with the usual rememberLauncherForActivityResult.
val allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !allowed) {
    requestPermission(Manifest.permission.POST_NOTIFICATIONS)
}
```

`ChatNotifier.notificationsAllowed()` is the same check, for code that already holds a notifier. The notifier itself never asks: it simply posts nothing while the answer is no. Suggested strings: `listen_chat_permission_title` "Party chat notifications", `listen_chat_permission_body` "Get a notification when someone writes in your party.", `listen_chat_permission_action` "Allow".

### The tap: `open_chat_party`

The notification opens the launcher activity with `Intent` extra `open_chat_party=<party code>` (`ChatNotifier.EXTRA_OPEN_CHAT_PARTY`). The app does not read that extra today.

Owner-only changes found (read, not edited):

- `app/src/main/java/com/music/bitchord/MainActivity.kt:482` `onCreate` already consumes deep links at lines 488-491 (`PlayerDeepLink`, `JamInviteLink`, `MusicLink`). Read `open_chat_party` there and open the party screen with that code.
- `app/src/main/java/com/music/bitchord/MainActivity.kt:646` `onNewIntent` does the same at lines 651-653; because the activity is `singleTask`, the extra arrives here and not in `onCreate` when the app is already running.
- The deep-link filters are `bitchord://party` (`app/src/main/AndroidManifest.xml:302-310`) and the verified `https://bitchord.kushagrasingh.in` link (292-300). A notification tap needs no filter: it targets the class directly.

Suggested shape, beside the other three:

```kotlin
ChatOpenRequest.consume(intent) // reads getStringExtra("open_chat_party"), keeps it in a StateFlow
```

Then open Listen Together with that party once the screen can do a named-server join (section 5). Do not put the code in a log line.

### The text constants

`ChatNotificationTexts` holds every English string, so the new package needs no resources. Move each to `res/values/strings.xml` and every `values-*` catalogue (see section 7):

| Constant | English | Suggested string name |
| --- | --- | --- |
| `CHANNEL_NAME` | Party chat | `listen_chat_channel_name` |
| `CHANNEL_DESCRIPTION` | Messages from people in your Listen Together party | `listen_chat_channel_description` |
| `TITLE` | Party chat | `listen_chat_title` |
| `LOCK_SCREEN_TEXT` | New message | `listen_chat_lock_screen` |
| `LINE_WITHOUT_TEXT` | %1$s sent a message | `listen_chat_line_hidden` |
| `LINE_WITH_TEXT` | %1$s: %2$s | `listen_chat_line_text` |
| `SENDER_UNKNOWN` | Someone | `listen_chat_sender_unknown` |
| `COUNT_ONE` | 1 new message | `listen_chat_count_one` |
| `COUNT_MANY` | %1$d new messages | `listen_chat_count_many` |

The channel is `listen_chat`, importance `DEFAULT`, small icon `R.drawable.ic_notification_logo` — the icon every other notification in the app uses (`data/webdav/WebDavUploadNotifications.kt:48,64`). The notification is `MessagingStyle`, category `message`, `setOnlyAlertOnce(true)`, `setAutoCancel(true)`, visibility `PRIVATE`, with a public version that shows only "New message".

### When a notification arrives and when it does not

A notification appears only when all of these hold: notifications are on, the party is not muted, the app is **not** in the foreground, and at least one message is unread. The first message after a quiet period posts at once; later ones are batched into one update per 2 s.

Never: a message from yourself, a key-sharing frame, a rejected frame, a message while the chat sheet is on screen, a message while the app is in the foreground, a message in a muted party. An unreadable message (no key yet) notifies once as "Alex sent a message" and is not shown again when it becomes readable.

How long the socket lives (this decides what can arrive at all): the party socket is owned by the process, not a screen (`ListenTogether.init` runs from `BitChordApplication.kt:202`, the loop is `ListenTogether.kt` `runSocketLoop`). Two things keep it up in the background:

1. **Playback.** `PlaybackService` (`playback/PlaybackService.kt:357`) is a media3 `MediaLibraryService` and runs as a foreground service while music plays. It starts `PartySync` (`PlaybackService.kt:2330`), whose 700 ms ticker calls `ListenTogether.ensureConnected()` (`playback/PartySync.kt:231`) — so a dropped socket is put back with no screen and no user action.
2. **The party itself.** `ListenTogether` reconnects with jittered backoff up to 30 s while the process lives (`runSocketLoop`).

So: while music plays the connection is expected to survive — playback holds the foreground service and the process. With **no music playing** there is no foreground service, and Android may stop the process at any time (Doze, App Standby, memory pressure, or the user swiping the task away with "stop on task removed" on — `PlaybackService.onTaskRemoved`, `PlaybackService.kt:9550-9562`, calls `stopSelf()`). Expect no chat notification in those conditions: nothing in this feature is stored, so nothing is replayed on the next start either. A future step, if the owner wants background chat with no playback, is a small foreground service — not part of this change.

### Files

- `data/listentogether/notify/ChatUnreadTracker.kt` (pure Kotlin): counts, mutes, coalescing, in-memory list.
- `data/listentogether/notify/ChatNotificationPresenter.kt` (pure Kotlin): text model and `ChatNotificationTexts`.
- `data/listentogether/notify/ChatNotifier.kt` (Android): the channel, the post and the cancel.
- `data/listentogether/notify/ChatNotificationPrefs.kt` (Android): the two switches.
- Hooks: `chat/ChatInbox.kt` (`unreadCount`, `setChatVisible`, `markAllRead`, calls the tracker after an append) and `ListenTogether.kt` (creates the tracker and the notifier, feeds foreground state, clears on leave).
