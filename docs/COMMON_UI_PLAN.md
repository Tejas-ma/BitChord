# Common UI plan (UI-SHARE1, step 1)

Status: **step 2 in progress.** 26 of the 34 identical files now live in
`:commonUi` (see section 8). The other 8 stay duplicated until the owner decides
how to resolve their diverged call sites, which is still the open question in
section 7.

## 1. Confirmed context

- `desktopUi` and `sharedUi` each depend only on `api(project(":shared"))`. No
  edge between them, and neither depends on `:app` or `:desktopApp`.
- `settings.gradle.kts` includes `desktopUi` only when `-Pbitchord.skipDesktop`
  is not set. Android CI sets `skipDesktop=true`, so `desktopUi` has never been
  compiled for Android.
- The path overlap is **82 files**, re-counted with
  `comm -12 <(find desktopUi/src -name '*.kt' …) <(find sharedUi/src -name '*.kt' …)`.

| Module | Source set | Files |
|---|---|---|
| desktopUi | jvmMain | 8 |
| desktopUi | jvmSharedMain | 70 |
| desktopUi | jvmTest | 9 |
| sharedUi | jvmMain | 8 |
| sharedUi | jvmSharedMain | 84 |
| sharedUi | androidMain | 7 |
| sharedUi | jvmTest | 16 |

jvmSharedMain overlap: **66** paths. desktopUi-only: 4
(`VoiceSearchDialog.kt`, `GoldenLogo.kt`, `CommandPalette.kt`, `PlayerHover.kt`).
sharedUi-only: 18.

The two Skia-only files named in the task are `ui/player/PlayerPlatformUi.jvm.kt`
and `ui/graphics/ArtworkPixels.jvm.kt`. Both are in the overlap. Note that
`sharedUi` **already has Android actuals** for them:
`sharedUi/src/androidMain/…/player/PlayerPlatformUi.android.kt` and
`…/graphics/ArtworkPixels.android.kt`. So step 2 needs no new Android actual —
it needs to keep the two that exist and add a desktop-side one for
`ArtworkPixels` only if the desktop copy moves out of `desktopUi`.

## 2. How the files were classified

For each of the 82 paths: byte compare first, then a comparison with `import`
and `package` lines and blank lines removed (that is what makes a file
"trivially different"), then a line diff for the rest. Two identical files in
two modules is `IDENTICAL`; same code except imports is `TRIVIAL`; anything else
is `DIVERGED`.

## 3. Counts

| Class | Main | Test | Total |
|---|---|---|---|
| IDENTICAL | 28 | 6 | **34** |
| TRIVIALLY-DIFFERENT | 0 | 0 | **0** |
| DIVERGED | 46 | 2 | **48** |

**Only 34 of the 82 files are identical.** The premise that the two modules hold
"~82 shared files" does not hold: 48 of them are two different pieces of code
that happen to share a path. Several are large differences, not drift in a line
or two: `NowPlayingScreen.kt` differs by +1471/−604 lines, `PlayerQueue.kt` by
+901/−233, `PlayerControls.kt` by +931/−307, `PlayerLyrics.kt` by +380/−214,
`SearchScreen.kt` by +284/−89, `BitChordIcons.kt` by +285/−30.

The 34 identical files:

```
LyricAnimationWindowTest.kt, LyricFocusTest.kt, LyricsOffsetTest.kt,
QueueKeyUniquenessTest.kt,
ui/ForegroundState.kt, ui/LyricsProviderState.kt,
ui/components/BlurredBackdrop.jvm.kt, BlurredBackdrop.kt, ContextClick.jvm.kt,
ContextClick.kt, LongPressOrigin.kt, MenuAnchor.kt, SourceQualityBadge.kt,
SquirclePillShape.kt,
ui/graphics/ArtworkPixels.jvm.kt, ArtworkPixels.kt, ColorUtils.kt, FadeCurve.kt,
FadingEdges.kt, PaletteQuantizer.kt,
ui/player/ArtistCredits.kt, AudioOutputLabels.kt, FrameHeuristics.kt,
ListenTogetherMembersSheet.kt, LyricFocus.kt, LyricsControlsGesture.kt,
LyricsProviderSheet.kt, PlayerDock.kt,
ui/replay/ReplayCard.kt, ui/theme/ScreenOrientation.jvm.kt,
ScreenOrientation.kt, StatusBarContrastTest.kt, ArtworkPaletteTest.kt,
ui/utils/SheetGestureGuard.kt
```

## 4. Diverged files (awaiting a decision)

Line counts are non-blank, non-import lines (desktopUi vs sharedUi).

| File | Δ | What differs |
|---|---|---|
| `playback/PlaybackPosition.kt` | 60 / 71 | sharedUi adds `isPlaying`, the transport state captured with each reading. |
| `ui/AppUi.kt` | 46 / 59 | sharedUi adds custom playlist/album cover URLs keyed by browse id. |
| `ui/components/Common.kt` | 840 / 884 | card sizing constants differ: lead-shelf fraction and the layout that uses it. |
| `ui/components/OptimizedHaze.kt` | 53 / 74 | sharedUi adds `menuFrost` (blur live off state, not off a still). |
| `ui/components/PillSegmentedControl.kt` | 161 / 170 | sharedUi adds `disabled` segments (dimmed, taps ignored). |
| `ui/components/SearchField.kt` | 105 / 140 | sharedUi adds a no-fill mode for the top-bar pill surface. |
| `ui/components/ShelfRow.kt` | 41 / 42 | sharedUi takes a `flingBehavior` parameter. |
| `ui/components/Skeletons.kt` | 335 / 286 | desktopUi keeps lead-shelf skeleton shapes sharedUi removed. |
| `ui/components/SongText.kt` | 68 / 151 | sharedUi has the fuller explicit-badge/title implementation. |
| `ui/haptics/Haptics.jvm.kt` | 7 / 8 | sharedUi adds a `playPlayback` no-op actual. |
| `ui/haptics/Haptics.kt` | 47 / 75 | sharedUi adds a heavy "thud" haptic for big reveals. |
| `ui/icons/BitChordIcons.kt` | 711 / 966 | sharedUi has many more icons. |
| `ui/player/ArtworkMeshBackdrop.kt` | 653 / 794 | blur/cover-hold handling differs (sharedUi holds the last blur until the cover is ready). |
| `ui/player/AudioOutputSheet.kt` | 421 / 460 | sharedUi lists "BitChord on a PC" outputs via `connectOutputs`. |
| `ui/player/LandscapePlayer.kt` | 601 / 540 | desktopUi keeps its own art corners (16 dp vs 10 dp) and layout. |
| `ui/player/LiveMediaCover.kt` | 113 / 132 | sharedUi documents and implements the sway-then-settle behaviour. |
| `ui/player/LyricClock.kt` | 338 / 390 | sharedUi adds `LyricClockReading`, one reading plus transport state. |
| `ui/player/LyricsOffsetSheet.kt` | 206 / 208 | comment only: the drawer frost reference. |
| `ui/player/LyricsShare.kt` | 339 / 412 | sharedUi has synced-line share video timing. |
| `ui/player/MeshGradient.kt` | 317 / 402 | sharedUi adds a hold mode and much more documentation. |
| `ui/player/MixViewPopup.kt` | 689 / 693 | the opt-in annotation set differs. |
| `ui/player/MusicVideoLayout.kt` | 309 / 306 | desktopUi limits full-screen video to a sideways phone. |
| `ui/player/NowPlayingScreen.kt` | 3695 / 4562 | the largest split: sharedUi carries many more player features and states. |
| `ui/player/PlayerChrome.kt` | 72 / 79 | sharedUi adds a `softened` chrome flag. |
| `ui/player/PlayerControls.kt` | 1697 / 2321 | sharedUi reads `LocalPlayerChrome` and carries more controls. |
| `ui/player/PlayerDrawer.kt` | 197 / 192 | drawer height cap and scroll differ. |
| `ui/player/PlayerFrost.kt` | 87 / 127 | sharedUi adds the `softened` parameter. |
| `ui/player/PlayerHost.kt` | 419 / 505 | the host API differs: sharedUi has `autoMixVisualState`. |
| `ui/player/PlayerLyrics.kt` | 2980 / 3146 | sharedUi adds Arabic-script handling and more. |
| `ui/player/PlayerPlatformUi.jvm.kt` | 95 / 96 | different actual members (`supportsLyricStripMarquee`). |
| `ui/player/PlayerPlatformUi.kt` | 47 / 49 | sharedUi's expect adds `supportsLyricStripMarquee`. |
| `ui/player/PlayerQueue.kt` | 730 / 1398 | sharedUi has far more queue behaviour (motion, headings, rows). |
| `ui/player/PlayerSidePanels.kt` | 137 / 127 | desktopUi has no karaoke toggle. |
| `ui/player/PlayerState.kt` | 295 / 333 | sharedUi adds `disableSpotifyCanvas`. |
| `ui/player/SyncedLyricsPanel.kt` | 28 / 31 | sharedUi adds `centerFocus`. |
| `ui/player/ThinSlider.kt` | 387 / 419 | sharedUi adds colour-dodging of the bar. |
| `ui/screens/ExploreScreen.kt` | 318 / 272 | desktopUi keeps a `MoodGenreRow` that sharedUi removed. |
| `ui/screens/HomeScreen.kt` | 1183 / 1168 | mixed: visibility changes and different feed behaviour. |
| `ui/screens/LibraryScreen.kt` | 413 / 436 | grid-shelf structure differs. |
| `ui/screens/MixesScreen.kt` | 437 / 421 | layout and documentation of the Radio page differ. |
| `ui/screens/SearchScreen.kt` | 1003 / 1198 | sharedUi adds the unified all-sources search. |
| `ui/screens/TopPicksShelf.kt` | 1520 / 1535 | header style and card motion differ. |
| `ui/screens/UnifiedSearchSection.kt` | 157 / 153 | heading and loader differ. |
| `ui/theme/ArtworkPalette.kt` | 393 / 357 | desktopUi has no pale-tint accessor for player text. |
| `ui/theme/StatusBarIcons.jvm.kt` | 11 / 10 | small API difference (`HideSystemBars`). |
| `ui/theme/StatusBarIcons.kt` | 28 / 28 | one documentation line differs. |
| `LyricClockTest.kt` | test | differs with its source. |
| `ui/player/QueueHistoryDisplayTest.kt` | test | differs with its source. |

## 5. Is this duplication a maintenance burden today?

`git log --follow` on a sample of ten diverged files shows the desktop copies
are **ported in bulk, not kept in sync**:

```
NowPlayingScreen.kt   71b6a54e Add double-tap seek…        / 00da331e V1.11 (#2408)
Common.kt             06073da3 search all sources at once  / d0d78341 restore the desktop app and port it to v1.9.1
PlayerQueue.kt        d0d78341 restore the desktop app…    / e4dd63d8 remove the desktop app…
SearchScreen.kt       3609772e feat: add Blend…            / 06073da3 search all sources at once…
BitChordIcons.kt      00da331e V1.11 (#2408)               / 72ab0937 feat(queue): refresh repeat mode icons
ArtworkPalette.kt     d0d78341 restore the desktop app…    / 505f0fd9 revert back to old player
LandscapePlayer.kt    00da331e V1.11 (#2408)               / b40901f0 Add a Miscellaneous setting…
SongText.kt           d0d78341 restore the desktop app…    / e4dd63d8 chore: remove the desktop app…
MeshGradient.kt       1ad3d278 fix(player): restore normal playback rendering…
HomeScreen.kt         29420f19 Show a Speed dial skeleton…
```

The desktop copy last received a wholesale port at `d0d78341` ("restore the
desktop app and port it to v1.9.1"). Since then both sides have changed
independently and no commit updates both copies together. This is a real burden
and a real feature gap: the desktop UI is behind on icons, queue behaviour,
search, player chrome, haptics and custom covers; the desktop has a few things
Android does not (its own landscape layout, mood rows, lead-shelf skeletons).

## 6. Why step 2 cannot start yet

If `:commonUi` took the 34 identical files only, it would be a module of small
helpers and leave the 48 files that matter (every screen and the whole player)
duplicated — the extraction would not meet its goal. Picking one side for the 48
gives one platform the other's behaviour, which the task forbids ("desktop and
Android app behaviour must be IDENTICAL after this task" is only true if both
sides already agree, and they do not).

Options I can see, for you to choose:

1. **sharedUi wins, desktop ports forward.** `:commonUi` takes sharedUi's copies
   of all 82 files; `desktopUi` keeps only what is JVM-specific and gains the
   missing features one file at a time (icons, queue, chrome, haptics, covers).
   Desktop behaviour then *changes* — it catches up to Android. Largest gain,
   largest visible change on desktop, and it is a multi-task job, not a move.
2. **Two copies stay, `:commonUi` takes the 34 identical + jvmSharedMain-only
   helpers.** Small, safe, zero behaviour change, and the 48 stay duplicated
   where they are. It does not remove the burden for the files that cause it.
3. **Reconcile file by file, smallest first**, taking the superset where the
   difference is additive (e.g. `PlayerChrome.softened`, `PillSegmentedControl`
   `disabled`, `Haptics.playPlayback`, `SyncedLyricsPanel.centerFocus`,
   `PlayerPlatformUi.supportsLyricStripMarquee`): ~10 files are additive and can
   be merged without visible change on either side. The rest (NowPlayingScreen,
   PlayerControls, PlayerQueue, PlayerLyrics, SearchScreen, BitChordIcons,
   LandscapePlayer, ArtworkMeshBackdrop, MeshGradient, screens) need a per-file
   decision because they are different designs, not supersets.
4. **Change the task's premise**: keep `desktopUi` as the desktop UI and mount
   it in the desktop app only, and stop pretending the two share a tree. Then
   `:commonUi` is not needed at all.

My recommendation is **3 then 1**: merge the ~10 additive files into
`:commonUi` first (no visible change anywhere, immediately removes real
duplication), and decide the large files one by one with a side-by-side review,
because each of them changes what a user sees.

## 7. Questions blocking step 2

1. Which option? (keep two copies, reconcile per file, or make sharedUi
   authoritative and port desktop forward)
2. For the large files, is a **visible change on desktop** acceptable, or must
   the desktop UI stay exactly as it is today?
3. Should `:commonUi` also carry the tests (the 8 shared test files), so both
   platforms run them, or do the tests stay in each module?

## 8. What has shipped (2026-12-23)

The owner chose option 2 for the first pass: move only the identical files and
leave the diverged ones alone.

- `:commonUi` is a module of its own (`namespace
  com.music.bitchord.commonui`, source sets `jvmSharedMain` / `jvmSharedTest`),
  with `androidMain`, `jvmMain` and `commonMain` resource sets. `desktopUi` and
  `sharedUi` both depend on it.
- The five CI workflows (`android.yml`, `tv.yml`, `build-linux.yml`,
  `build-macos.yml`, `windows-exe.yml`) now trigger on `commonUi/**`.
- **26 of the 34 identical files moved.** The four that moved last
  (`FrameHeuristics.kt`, `LyricFocus.kt`, `LyricsControlsGesture.kt`,
  `PlayerDock.kt`) needed six declarations widened from `internal` to `public`
  so callers in `desktopUi` and `sharedUi` still compile.
- `app/src/debug/.../ui/desktop/DesktopRailPreviews.kt` adds four `@Preview`
  composables for the desktop rail: expanded and collapsed, in light and dark.
- Every one of the 91 `desktopApp` catalogues now carries `gestures` and
  `head_gestures`, using the English text as the placeholder. `en-IN` was
  missing them; `DesktopStringsTest` requires all languages to equal English.

### The 8 files that stay duplicated

Widening visibility cannot move these, because each one calls a declaration that
lives in a **diverged** file in its own module:

| File | Declaration it needs, in a diverged file |
|---|---|
| `ui/player/AudioOutputLabels.kt` | `PlayerHost.kt` |
| `ui/player/ListenTogetherMembersSheet.kt` | `PlayerDrawer.kt` |
| `ui/player/LyricsProviderSheet.kt` | `PlayerLyrics.kt` |
| `ui/replay/ReplayCard.kt` | `ArtworkPalette.kt` |
| `LyricsOffsetTest.kt` | `LyricClock.kt` |
| `ArtworkPaletteTest.kt` | `ArtworkPalette.kt` |
| `StatusBarContrastTest.kt` | `StatusBarIcons.kt` |
| `QueueKeyUniquenessTest.kt` | `PlayerQueue.kt`, `QueueSelection.kt` |

Moving any of them means first picking one side of a diverged file, which is a
visible behaviour decision on one of the two apps. That is why they wait for
section 7 question 2.

New drift found during the move: `MeshGradientBackground` and
`rememberArtworkColors` have an extra `internal` overload in `sharedUi` only.
