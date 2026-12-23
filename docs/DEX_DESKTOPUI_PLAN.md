# UI-SHARE2 — Render desktopUi's screens on Android under DeX (Phase 2b)

Status: **Step 1 (recon) done. Stopped before Step 2.**

Two preconditions do not hold exactly, and the recon found one blocker that no
small change can fix. Both are listed at the top of this file because they
decide whether the rest of the task can start at all.

Branch: `feature/dex-desktopui`, cut from `origin/Devlopment` at `bd5b70d9`.

---

## 0. Preconditions

### 0.1 `:commonUi` on `origin/Devlopment`: present, but 30 of the 34 files

`:commonUi` exists and both `:sharedUi` and `:desktopUi` depend on it with no
build regression. It holds **28 main + 2 test = 30** files, not the 28 main + 6
test the task states.

| Source set | Files |
| --- | --- |
| `androidMain` | 4 |
| `jvmMain` | 5 |
| `jvmSharedMain` | 19 |
| `jvmSharedTest` | 2 (`LyricAnimationWindowTest`, `LyricFocusTest`) |

The four test files that are not there are exactly the ones UI-SHARE1B left
duplicated, because the production file each one tests is DIVERGED and could
not move:

| Missing test file | Blocked by |
| --- | --- |
| `LyricsOffsetTest.kt` | `player/PlayerLyrics.kt` |
| `ArtworkPaletteTest.kt` | `theme/ArtworkPalette.kt` |
| `StatusBarContrastTest.kt` | `theme/StatusBarIcons.kt` |
| `QueueKeyUniquenessTest.kt` | `player/PlayerQueue.kt`, `player/QueueSelection.kt` |

So UI-SHARE1B's verify step is **30/34**, not 34/34. Whether that blocks this
task is your call: nothing in UI-SHARE2 reads those four tests, and all four
test files are in the DIVERGED set's shadow, not in the 34-name "identical"
set as cleanly as the task text assumes.

### 0.2 D1 (DeX shell): present, except the user setting

| D1 piece | Where | State |
| --- | --- | --- |
| Detection | `app/.../ui/desktop/DesktopMode.kt:54` `isDesktopLike(uiMode, widthDp)` | present |
| `shellMode()` + 40 dp hysteresis | `DesktopMode.kt:68`, used at `MainActivity.kt:1611` and `:1619` | present |
| Manifest | `app/src/main/AndroidManifest.xml:186-187` (`resizeableActivity`, `configChanges` incl. `uiMode`) | present |
| Collapsible sidebar | `ui/desktop/DesktopRail.kt`, mounted at `MainActivity.kt:3394`, toggle persisted as `railPinned` (`MainActivity.kt:3381`) | present |
| COMPACT / DESKTOP chrome switch | `MainActivity.kt:3410` (`if (desktopShell) desktopRail()`) and `:5021` (`if (!desktopShell)` hides the bottom tab bar) | present, single tree |
| "Desktop layout" Auto / Always / Never **setting** | `UserShell` enum exists at `DesktopMode.kt:17` and is tested (`app/src/test/.../DesktopModeTest.kt:71-73`) | **missing**: nothing outside `DesktopMode.kt` and its test names `UserShell`; no stored preference, no Settings row, `shellMode()` is always called with the `Auto` default |

So the setting D1 promised was never wired. It is also one of the two things
Step 3 says to keep. This is a D1 gap, not a UI-SHARE2 one, and it is not fixed
here.

---

## 1. desktopUi's root composable

**There is none in `:desktopUi`.**

`desktopApp`'s `main()` (`desktopApp/src/main/kotlin/com/music/bitchord/desktop/Main.kt:36`)
opens an AWT `Window`, hoists the window chrome, and calls
**`BitChordDesktopApp()`**, which is defined in **`:desktopApp`**, not
`:desktopUi`:

- `desktopApp/src/main/kotlin/com/music/bitchord/desktop/DesktopApp.kt:618` — `fun BitChordDesktopApp()`

That function is the shell: sidebar, top bar, destination switching, the docked
player bar, and the calls into the screens, e.g. `HomeScreen(...)` at
`DesktopApp.kt:4940` and `:4982`, `SearchScreen(...)` at `:5018`,
`LibraryScreen(...)` at `:5207`, `NowPlayingScreen(...)` at `:3954`.

`:desktopUi` is a **library of screens and player parts with no entry point**.
Step 1's question "what does desktopUi's root composable render" has no answer
in the current tree, and Step 3's "render desktopUi's root composable" has
nothing to call. See ARCHITECTURAL A2.

---

## 2. Inventory of `:desktopUi` (61 Kotlin files)

Composition of the module, measured by comparing every path against
`:sharedUi` at `origin/Devlopment`:

| Kind | Count | Note |
| --- | --- | --- |
| Byte-identical to `sharedUi` | 8 | the identical files still blocked from moving (UI-SHARE1B leftovers) |
| Diverged from `sharedUi` | 48 (46 main + 2 test) | every screen, every player file |
| Only in `desktopUi` | 5 | `dialogs/VoiceSearchDialog.kt`, `festive/GoldenLogo.kt`, `palette/CommandPalette.kt`, `player/PlayerHover.kt`, `palette/CommandFuzzyTest.kt` |

### 2.1 The scan

Each row is a `grep -rn` over `desktopUi/src/**/*.kt` on this branch.

| Capability the task asked about | Hits |
| --- | --- |
| `java.awt.*` / `javax.swing.*` | **0** |
| `java.awt.Toolkit` / `Toolkit.getDefaultToolkit()` | **0** |
| `SystemTray` / `TrayIcon` | **0** |
| `java.awt.Desktop` / `java.awt.datatransfer` | **0** |
| drag-and-drop (`dragAndDropSource`, `dragAndDropTarget`, `DragAndDropTarget`, `transferData`) | **0** |
| clipboard (`ClipboardManager`, `systemClipboard`) | **0** |
| `java.io.File`, `java.nio.*`, `Paths`, `.toFile()` | **0** |
| `Robot`, `MouseInfo`, `PointerIcon`, `pointerHoverIcon` | **0** |
| `androidx.compose.ui.window.*`, `LocalDesktopWindowScope`, `LocalDesktopWindowActions`, `DesktopPlatform`, `LocalWindowInfo` | **0** |
| `java.util.Locale` | 10 files (`HomeScreen.kt:86`, `SearchScreen.kt:92`, `PlayerControls.kt:117`, `PlayerLyrics.kt:141`, `ReplayCard.kt:43`, `AudioOutputSheet.kt:59`, `LyricsOffsetSheet.kt:63`, `MixViewPopup.kt:98`, `PlayerPlatformUi.jvm.kt:11` (jvm actual), `CommandPalette.kt:50`) — portable |
| `java.text.Normalizer` | `palette/CommandPalette.kt:49` — portable |
| `java.util.concurrent.TimeUnit` | `player/PlayerControls.kt:118` — portable |
| `org.jetbrains.skia.*` (`Matrix33`, `ImageFilter`, `FilterMipmap`, `FilterMode`, `MipmapMode`, `Paint`, `Rect`) | `jvmMain/.../player/PlayerPlatformUi.jvm.kt:14-20` only, inside the jvm actual of `clipShiftedDown` |

Hover-only interactions:

| Hit | Where |
| --- | --- |
| `collectIsHoveredAsState` | `components` none; `palette/CommandPalette.kt:354`, `player/PlayerHover.kt:27`, `screens/HomeScreen.kt:549` |
| `.hoverable(...)` | `player/PlayerControls.kt:1038`, `player/PlayerHover.kt:47`, `screens/HomeScreen.kt:558` |

Right-click / long-press menus all go through **one** abstraction,
`contextClick` / `longPressMenuClickable`, which lives in `:commonUi` and
already has both actuals (`commonUi/src/{jvmSharedMain,androidMain}/.../components/ContextClick.kt`):
`components/Common.kt` 1 use, `screens/HomeScreen.kt` 5, `screens/SearchScreen.kt` 4,
`screens/MixesScreen.kt` 3, `screens/TopPicksShelf.kt` 2. No raw
`PointerButton`/`secondary` click anywhere in the module.

Keyboard-only navigation:

| Hit | Where |
| --- | --- |
| `onPreviewKeyEvent` | `palette/CommandPalette.kt:218` |
| `Key.Escape` / `Key.DirectionDown` / `Key.DirectionUp` / `Key.Enter, Key.NumPadEnter` | `CommandPalette.kt:221`, `:225`, `:229`, `:233` |

That is the whole keyboard surface, and `CommandPalette.kt` is one of the 5
files that exist only on the desktop. Compose's `onPreviewKeyEvent` works on
Android for a hardware keyboard (DeX, Chromebook), so this needs no change to
compile; whether the DeX shell exposes the palette at all is a design question,
not a portability one.

**Conclusion for 2.1:** the module is clean. No AWT, no Swing, no raw file I/O,
no tray, no drag-and-drop, no clipboard, no window-chrome assumption, and no
hover or key handling outside the three places listed.

### 2.2 What does need an Android actual

`:desktopUi` already uses the same expect/actual shape as `:sharedUi`: expects
in `jvmSharedMain`, actuals in `jvmMain`. The full set, with the jvm actual that
must be left untouched:

| Expect | Declared | jvm actual |
| --- | --- | --- |
| `uptimeMillis(): Long` | `player/PlayerPlatformUi.kt` | `jvmMain/.../PlayerPlatformUi.jvm.kt` |
| `renderEffectBlurSupported: Boolean` | same | same |
| `KeepScreenOn(enabled)` | same | same |
| `appLanguageTag(): String` | same | same |
| `PlayerBackHandler(enabled, onBack)` | same | same |
| `drawerFollowsListScroll: Boolean` | same | same |
| `DrawScope.clipShiftedDown(...)` | same | same (uses `org.jetbrains.skia.*`) |
| `expect class Haptics { fun play(haptic) }` | `haptics/Haptics.kt:56` | `jvmMain/.../Haptics.jvm.kt` |
| `rememberHaptics(): Haptics` | `haptics/Haptics.kt:62` | same |
| `StatusBarIcons(dark)` | `theme/StatusBarIcons.kt` | `jvmMain/.../StatusBarIcons.jvm.kt` |
| `HideStatusBar(hidden)`, `HideSystemBars(hidden)`, `stableStatusBarInsets()` | same | same |

Compare `:sharedUi`, which already has these Android actuals:
`sharedUi/src/androidMain/kotlin/com/music/bitchord/ui/{player/PlayerPlatformUi.android.kt, haptics/Haptics.android.kt, theme/StatusBarIcons.android.kt}`.
Differences to respect when writing `:desktopUi`'s copies:

- `sharedUi`'s expect file has `supportsLyricStripMarquee`; `desktopUi`'s does **not**.
- `sharedUi`'s `Haptics` expect has `play` **and** `playPlayback`; `desktopUi`'s has `play` only.
- `clipShiftedDown` on Android must not use `org.jetbrains.skia.Matrix33`; the sharedUi actual is the reference implementation.

---

## 3. How the screens reach state

They do not reach state through expect/actual, and there is no shared
ViewModel anywhere in `:shared`. They are plain composables that take state and
callbacks as parameters, and read two installed host objects:

| Route | Definition | Portable? |
| --- | --- | --- |
| `AppUi.host` | `desktopUi/.../ui/AppUi.kt:16` `interface AppUiHost` (settings flows + `downloadedIds()` + optional `releaseMotion`/`artistMotion`), installed at `desktopApp/.../Main.kt` via `AppUi.install(DesktopAppUiHost)` | needs an Android `AppUiHost` implementation, which `:app` can supply from `AppSettings` / `Downloads` |
| `PlayerPlatform` | `desktopUi/.../player/PlayerHost.kt` (a DIFFERENT copy from `sharedUi`'s, 48-diverged), installed by the host app | needs an Android host for **desktopUi's** copy, in addition to the one `:app` already installs for `sharedUi` (`BitChordApplication.kt:77` `PlayerPlatform.install(AndroidPlayerHost(this))`) |
| Library / Home / Search / Mixes data | `com.music.bitchord.data.*` from `:shared` (`YtMusicRepository`, `UiState<…>`, `LibraryPage`, `HomeShelf`, `ShelfItem`) | PORTABLE |
| Artwork, blur, context menu, haptics | `:commonUi` | PORTABLE |

The desktop shell keeps its own screen state as Compose state inside
`BitChordDesktopApp` — e.g. `var homeState by remember { mutableStateOf<UiState<List<HomeShelf>>>(…)) }`
at `DesktopApp.kt:698` — filled by direct calls into `:shared` repositories.
There is no state holder to share with `:app`, whose state is in its own
ViewModel.

The diverged signatures are the real work in crossing the boundary: the desktop
`HomeScreen` takes parameters the phone's does not (`leadHero`, `topPicks`,
`topPicksLoading`, `recentlyPlayedLoading`, `listenerName`, `onTopPickClick`,
`animatedCanvas`, …) — see `DesktopApp.kt:4940-4975`. Feeding them from `:app`
is adapter code in `:app`, not an expect/actual. See ARCHITECTURAL A3.

---

## 4. Dependencies

- `desktopUi/build.gradle.kts` declares `api(project(":shared"))`,
  `api(project(":commonUi"))`, Compose, Coil, Haze, lifecycle-compose,
  coroutines, serialization, and `ui-desktop` on the jvm side only.
- **No reference to `:desktopApp`, `:app`, or any Android-build-only module:**
  `grep -rn "com\.music\.bitchord\.desktop\." desktopUi/src` → 0 hits.
- `settings.gradle.kts:41-43` still guards `:desktopUi` and `:desktopApp`
  together inside `if (!skipDesktop)`.
- The one non-module dependency that reaches outside the JVM target:
  `dialogs/VoiceSearchDialog.kt:45` imports
  `com.music.bitchord.audio.DesktopMicrophones`, which lives in
  `shared/src/jvmMain/kotlin/com/music/bitchord/audio/MicrophoneDiscovery.kt`.
  That is `jvmMain`, not `jvmSharedMain`, so an Android target cannot see it.

**Blocker: duplicate classes.** `:app` already depends on `:sharedUi`
(`app/build.gradle.kts:311`). `:desktopUi` defines **56 file paths that
`:sharedUi` also defines**, under the same packages with the same names
(`com.music.bitchord.ui.screens.HomeScreen`, `com.music.bitchord.ui.player.PlayerHost`,
`com.music.bitchord.ui.AppUi`, …), and both configure
`packageOfResClass = "com.music.bitchord.sharedui.resources"`, so both generate
the same `Res` class. `desktopUi/build.gradle.kts`'s own header says the two
share packages and the resource class "**only because no module depends on
both**". Adding `implementation(project(":desktopUi"))` to `:app` breaks that.

---

## 5. The 48 DIVERGED files are the screens

Point 5 of the task asks which of the 48 diverged files appear in the inventory
of "the screens themselves, outside the 48". The answer is: **all of them**.

Every screen is in the diverged set — `ui/screens/{HomeScreen,ExploreScreen,
LibraryScreen,SearchScreen,MixesScreen,TopPicksShelf,UnifiedSearchSection}.kt` —
and so is every player file (27 under `ui/player/`, plus `ui/components/Common.kt`,
`theme/ArtworkPalette.kt`, `theme/StatusBarIcons.kt`, `player/PlayerHost.kt`, …).

The module's files that are **not** diverged are the 8 identical leftovers and
the 5 desktop-only files. So this task cannot be scoped to "desktopUi outside
the 48": that leaves 13 files which contain no screens at all. The screens
themselves must be compiled for Android as they stand, diverged or not.

---

## Classification

### PORTABLE (nothing to do)

- All UI data: `UiState`, `HomeShelf`, `ShelfItem`, `LibraryPage`, `Song`,
  `SearchResult`, `KeyedMix`, `LibrarySort`, `LibraryViewType` — all from
  `:shared`.
- `contextClick` / `longPressMenuClickable` (`:commonUi`, both actuals exist).
- `rememberBlurredBackdrop`, `rememberArtworkPalette`, `SourceQualityBadge`,
  haptics call sites — `:commonUi`.
- Coil3 `AsyncImage` / `SingletonImageLoader` (Coil3 has an Android artifact).
- `java.util.Locale`, `java.text.Normalizer`, `java.util.concurrent.TimeUnit`.
- `onPreviewKeyEvent` in `CommandPalette.kt` (hardware keys reach Compose on
  Android).

### NEEDS-ANDROID-ACTUAL

- `player/PlayerPlatformUi.kt` — 7 expects (see 2.2).
- `haptics/Haptics.kt` — `Haptics` class and `rememberHaptics()`.
- `theme/StatusBarIcons.kt` — `StatusBarIcons`, `HideStatusBar`,
  `HideSystemBars`, `stableStatusBarInsets`.

All three have exact reference implementations in
`sharedUi/src/androidMain`, minus the two shape differences noted in 2.2.

### ARCHITECTURAL (stopped for your decision — no workaround invented)

**A1. `:app` cannot depend on both `:sharedUi` and `:desktopUi`.**
56 duplicate file paths and a duplicate generated `Res` class. Options, none of
them small:

1. Rename `:desktopUi`'s packages and its resource package — touches every file
   in the module and the desktop app's imports, and is a visible-behaviour risk
   for the desktop app, which Step 4 forbids.
2. Give `:desktopUi` new packages **only** for the Android target — Kotlin has
   no per-target package renaming; not possible.
3. Shadow/relocate the duplicate classes in the APK build (jarjar-style
   transformation) — new build machinery, and it breaks the `Res` class lookup.
4. Move the *shared* 56 files out of both modules instead (finish UI-SHARE1B's
   DIVERGED fold) so only one module defines them, then have `:app` depend on
   `:desktopUi` for the DeX branch and `:sharedUi` for the phone branch — the
   packages still collide, so this needs option 1 as well.
5. Do not render `:desktopUi` on Android. Port the *visual result* instead.

**A2. `:desktopUi` has no root composable.** The shell is
`BitChordDesktopApp()` in `:desktopApp` (`DesktopApp.kt:618`). To make Step 3
possible, something must own "sidebar + content + player bar" for the Android
build. Options: (a) move the shell into `:desktopUi` and have `:desktopApp`
call it — a large move inside the desktop app, which Step 4's "behaviourally
unchanged" only allows if the composable is identical; (b) write a second shell
in `:app` for the DeX branch, which is exactly the bridging code Step 3 tells
me not to add; (c) keep D1's shell and swap only the *content* composables
(rail already exists, so `HomeScreen` and friends replace the phone pages).

**A3. No shared state holder to cross the boundary with.** The desktop keeps
screen state as Compose state in its shell and fills it from `:shared`
repositories directly (`DesktopApp.kt:698`, `:2880-2901`). `:app`'s state is in
its ViewModel. The diverged screen signatures (`leadHero`, `topPicks`,
`topPicksLoading`, `recentlyPlayedLoading`, `listenerName`, `onTopPickClick`, …)
mean an adapter must be written in `:app` to feed desktopUi's `HomeScreen`.
Step 3 assumes "no new bridging code is needed beyond what already exists"; that
assumption does not hold — there is no shared ViewModel at all, and the
signatures differ.

**A4. `DesktopMicrophones` is jvm-only.**
`dialogs/VoiceSearchDialog.kt:45` uses it; it lives in `shared/src/jvmMain`
(`MicrophoneDiscovery.kt:37`). Android has its own microphone path inside
`:app`, not in `:shared`. Decide: give `:desktopUi` an Android voice-search
path, or show "Not available in this mode" for that dialog on DeX (and then
`VoiceSearchDialog` must not be in the reachable set).

**A5. `PlayerPlatform` and `AppUi` are separate objects per module.** `:app`
installs `AndroidPlayerHost` into `sharedUi`'s copy (`BitChordApplication.kt:77`);
desktopUi's copy is a different object with a diverged `PlayerHost` interface.
Rendering desktopUi's player bar on Android means a second host installed for
the same underlying `MediaController`, or one host class implementing both
diverged interfaces. Needs a decision, because two hosts on one controller can
drift (one gets callbacks the other does not).

---

## What Step 2/3 would do, once A1–A5 are decided

Recorded so the shape of the work is fixed even though it cannot start.

1. `desktopUi/build.gradle.kts`: `androidTarget()` + `com.android.library`
   `android { namespace = "com.music.bitchord.desktopui" }`, `androidMain`
   depends on `jvmSharedMain`, the `androidx.*` deps `:sharedUi` already lists,
   `minSdk 26`, `compileSdk 36` — mirroring `:sharedUi` line for line.
2. `settings.gradle.kts`: keep `:desktopUi` inside the guard **until A1 is
   answered**; moving it out is the step that must not drag `:desktopApp` along.
3. Three `androidMain` actual files, one commit each:
   `ui/player/PlayerPlatformUi.android.kt`, `ui/haptics/Haptics.android.kt`,
   `ui/theme/StatusBarIcons.android.kt`.
4. `LocalDexInputMode` CompositionLocal — but only if A1 leaves `:desktopUi`
   renderable on Android at all.
5. Step 3 wiring at `MainActivity.kt:3394-3412` (the `desktopRail()` site) and
   `:5021`, keeping `DesktopRail` behind a debug-only toggle.
6. Step 4 gates as written, plus `git diff --stat origin/Devlopment...HEAD`.

## Device-only checks (cannot be done here)

- `InputDevice` reports a mouse vs touch on DeX, and switches live when one is
  attached or detached.
- `UiModeManager` reports `UI_MODE_TYPE_DESK` on a real DeX session (the
  emulator reports it only through `adb shell cmd uimode`).
- Hysteresis while dragging a DeX window across 840/880 dp.
- State survives COMPACT ↔ DESKTOP with a track playing (single content tree,
  no activity recreation).
- Haptics and system bars behave on DeX (both are no-ops or window-inset
  questions there).
- Legend / keyboard-only navigation in the desktop shell.
