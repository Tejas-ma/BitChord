# DeX design tokens: desktopUi → D1's native rail

Task D2-DESIGN-MATCH, Step 1. This document records the design values that
`desktopUi/` and `desktopApp/` state as literals, so they can be reviewed
before D1's shell is reskinned.

Read-only extraction. No file under `desktopUi/` or `desktopApp/` is changed,
and `:app` gains no dependency on either module.

Source of truth for the desktop look:

- `desktopApp/.../DesktopNavigationSidebar.kt` — the rail (called the sidebar).
- `desktopApp/.../DesktopThemesScreen.kt`, `BitLookTheme.kt` — the look's
  colour palette and corner radius.
- `desktopApp/.../DesktopApp.kt` — role aliases (`DesktopAccent`, …) and the
  chrome divider.
- `desktopApp/.../DesktopDockedPlayerBar.kt` — the docked player bar.
- `desktopApp/.../DesktopHover.kt` — the hover wash.
- `desktopUi/.../screens/*.kt`, `components/Common.kt` — page spacing and type.
- `desktopUi/.../icons/BitChordIcons.kt` — the icon family.

Every value below is a literal in the code unless it is marked
**approximate**.

---

## 1. Colour roles

The desktop look is a theme file (`.bitlook`). Its default is **BitChord Dark**
(`BitLookTheme.kt:186-206`). A light look exists: **Paper** (`:237-255`, warm,
serif) and **Studio** (`:312-330`, neutral white). The app's own Material
scheme already uses the same roles and, in dark mode, almost the same values.

| Role | Dark (BitChord Dark) | Light (Studio) | Source |
| --- | --- | --- | --- |
| Sidebar background | `#141416` | `#F2F2F4` | `BitLookTheme.kt:71`, `:323` |
| Content background | `#202020` | `#F7F7F8` | `:68`, `:321` |
| Card / raised surface | `#0D0D0F` (surface) | `#FFFFFF` | `:69`, `:322` |
| Selected-row wash | `onSurface` at `0.12` alpha | same | `DesktopNavigationSidebar.kt:471` |
| Hover wash | white at `0.07` alpha | same | `DesktopHover.kt:128` |
| Accent (selected icon) | `#FFFFFF` | `#111111` | `BitLookTheme.kt:73`, `:325`; alias `DesktopApp.kt:410` |
| Text primary | `onSurface` `#FFFFFF` | `#101012` | `:76`, `:327` |
| Text secondary | `onSurfaceMuted` `#8E8E93` | `#66666C` | `:77`, `:329`; alias `DesktopApp.kt:441` |
| Divider / hairline | `#2C2C2E` | `#DDDDE1` | `:78`, `:330`; `DesktopApp.kt:8814` |
| Player bar background | `#0D0D0F` at `0.62` alpha | `#FFFFFF` | `:72`; `DesktopDockedPlayerBar.kt:97` |
| Playing accent (current row) | `#FB4A62` | same | `desktopUi/.../Common.kt:710` |

Notes:

- The sidebar background is painted at `0.55` alpha over frosted glass
  (`DesktopNavigationSidebar.kt:141`). Android has no equivalent window
  material, so the solid colour is used. **approximate** for the composite.
- `desktopChromeDivider()` (`DesktopApp.kt:8814`) returns the hairline, except
  that on an acrylic backdrop it returns white at `0.14` alpha. D1 has no
  backdrop setting, so the hairline is used.
- The app's `DarkColors` (`Theme.kt:26-35`) already equals the desktop dark
  roles: primary white, surface `#0D0D0F`, surfaceVariant `#1C1C1E`,
  onSurfaceVariant `#8E8E93` (equal to `onSurfaceMuted`), outline `#2C2C2E`
  (equal to `hairlineBorder`). The app's light `surfaceVariant` `#F2F2F7` is
  within 3/255 of Studio's `#F2F2F4`.

## 2. Rail geometry and spacing

| Token | Value | Source |
| --- | --- | --- |
| Rail width, labels shown | `220.dp` | `DesktopNavigationSidebar.kt:82` |
| Rail width, icons only | `64.dp` | `:83` |
| Rail breakpoint (rail below this) | `840.dp` | `:80` |
| Width animation | `tween(180)` | `:158` |
| Rail padding, expanded | `12.dp` sides, `16.dp` top, `12.dp` bottom | `:164-171` |
| Rail padding, collapsed | `8.dp` sides, `10.dp` top, `8.dp` bottom | `:164-171` |
| Brand row height | `34.dp` | `:422` |
| Brand logo | `26.dp × 17.dp` | `:440` |
| Brand row padding | `6.dp` horizontal (expanded) | `:432` |
| Brand label gap | `9.dp` | `:436` |
| Brand chevron | `17.dp` | `:449` |
| Gap brand row → account card | `10.dp` | `:175` |
| Account card corner | `10.dp` | `:340` |
| Account card padding | `8.dp` h, `7.dp` v | `:347-350` |
| Account avatar | `28.dp` (expanded), `32.dp` (collapsed) | `:358` |
| Gap account card → first destination | `12.dp` | `:183` |
| Destination row padding | `9.dp` h, `7.dp` v | `:487` |
| Destination icon | `18.dp` | `:495` |
| Destination icon → label gap | `10.dp` | `:498` |
| Gap before a group divider | `6.dp` | `:199`, `:230` |
| Gap after a group divider | `10.dp` | `:201`, `:232` |
| Playlist row padding | `8.dp` h, `4.dp` v | `:552` |
| Playlist artwork | `26.dp` (expanded), `30.dp` (collapsed) | `:556` |
| Playlist label gap | `9.dp` | `:580` |
| Status strip button | `30.dp` circle, `16.dp` icon | `:680`, `:686` |
| Rail end divider | `1.dp` full height | `:314-320` |
| Gap before Settings | `8.dp` | `:290`, `:311` |
| Page gutter | `16.dp` | `desktopUi/.../Common.kt:112` |
| Bar gutter | `16.dp` | `:119` |
| Shelf card width | `150.dp` | `:158` |
| Library grid spacing | `12.dp` | `:232` |
| Row divider inset | `16 + 68 = 84.dp` | `:122` |
| Track number column | `24.dp` | `:130` |
| Player bar corner | `22.dp` | `DesktopDockedPlayerBar.kt:91` |
| Player bar outer margin | `24.dp` h, `10.dp` v | `:95` |
| Player bar max width | `1240.dp` | `:100` |
| Player bar inner padding | `18.dp` h, `10.dp` v | `:107` |
| Player bar artwork | `46.dp`, corner `6.dp` | `:119` |

Every touch target in the rail is a desktop (mouse) row: a destination row is
about `32.dp` tall (`7 + 18 + 7`). Android needs `48.dp` minimum. This is the
one place where D1 must not copy the desktop number (see §6).

## 3. Shapes

| Shape | Value | Source |
| --- | --- | --- |
| Theme card / container corner | `cornerRadiusDp = 14` default (`6` sharp, `22` round) | `BitLookTheme.kt:44` |
| Destination row | `RoundedCornerShape(7.dp)` | `DesktopNavigationSidebar.kt:470` |
| Playlist row | `RoundedCornerShape(7.dp)` | `:538` |
| Brand row | `RoundedCornerShape(8.dp)` | `:423` |
| Account card | `RoundedCornerShape(10.dp)` | `:340` |
| Playlist artwork | `RoundedCornerShape(5.dp)` | `:558` |
| Status strip button | `CircleShape` | `:681` |
| Player bar | `RoundedCornerShape(22.dp)` | `DesktopDockedPlayerBar.kt:91` |
| Player bar artwork | `RoundedCornerShape(6.dp)` | `:119` |
| Hover wash | matches the row's own corner (`7.dp`) | `DesktopHover.kt:127` |

## 4. Icon set

`BitChordIcons` (`desktopUi/.../icons/BitChordIcons.kt`) is a stroked family:
`2.2` stroke width, round caps and joins, `24 × 24` viewport. `Home` is the one
solid glyph (`:114-150`). The `Tab*` glyphs (`TabExplore`, `TabLibrary`,
`TabSearch`, `:154-206`) are filled font outlines used only by the phone tab
bar — the desktop rail does **not** use them.

| Rail destination | Icon | Style | Source |
| --- | --- | --- | --- |
| Home | `BitChordIcons.Home` | filled + stroked house | `DesktopNavigationSidebar.kt:184` |
| New | `Icons.Rounded.NewReleases` | Material rounded, filled | `:187` |
| Search | `BitChordIcons.Search` | stroked magnifier | `:190` |
| Radio | `Icons.Rounded.Radio` | Material rounded, filled | `:193` |
| Library | `BitChordIcons.Library` | stroked four spines | `:196` |
| History | `BitChordIcons.Clock` | stroked dial | `:203-207` |
| Downloads | `BitChordIcons.Download` | stroked arrow + tray | `:211-218` |
| Local Music | `BitChordIcons.Library` | same as Library | `:222-229` |
| Settings | `Icons.Rounded.Settings` | Material rounded, filled | `:295-303` |
| Collapse control | `Icons.Rounded.ChevronLeft` | Material rounded | `:446` |
| Playlists heading | none | text only | `:237-243` |

Shape rules that come with the set:

- Selected icon is tinted with the accent; the label is `onSurface`.
- Unselected icon **and** label are `onSurfaceMuted`.
- Selected row has an `onSurface` wash at `0.12` alpha behind it.
- The collapse chevron sits in the **brand row at the top**, at its right
  edge, only when the rail is expanded. When collapsed, the row is the logo
  alone and tapping it expands the rail.

## 5. Typography

The desktop uses the app's own Material type scale (same names), so no new type
is introduced.

| Element | Style | Weight | Source |
| --- | --- | --- | --- |
| Rail brand label | `labelLarge` | SemiBold | `DesktopNavigationSidebar.kt:436-441` |
| Rail destination label | `bodyMedium` | default | `:498-504` |
| Rail playlist label | `bodyMedium` | default | `:581-586` |
| Account name | `bodyMedium` | SemiBold | `:386-392` |
| Account state | `labelSmall` | default | `:394-400` |
| Playlists heading | `labelSmall` | SemiBold, alpha `0.72` | `:237-243` |
| Status strip text | `labelSmall`, `10.sp` | default | `:661-665` |
| Page title | `headlineMedium` | default | `HomeScreen.kt:454` |
| Section header | `titleMedium` | default | `HomeScreen.kt:598`, `:673` |
| Player bar title | `titleSmall` | SemiBold | `DesktopDockedPlayerBar.kt:134` |

The app's `BitChordTypography` (`app/.../theme/Theme.kt:63-73`) defines the same
style names with SF Pro Display: `headlineMedium` 22sp/W700, `titleMedium`
16sp/W600, `bodyMedium` 14sp, `labelLarge` 14sp, `labelSmall` 11sp/W600. No
type change is needed for D1 to match.

## 6. Navigation flow

Order of destinations in the desktop rail, top to bottom
(`DesktopNavigationSidebar.kt:184-310`):

1. Brand row (logo + collapse chevron)
2. Account card
3. **Home** (`LISTEN_NOW`)
4. **New** (`NEW`)
5. **Search** (`SEARCH`)
6. **Radio** (`RADIO`)
7. **Library** (`LIBRARY`)
8. divider
9. History
10. Downloads
11. Local Music
12. divider
13. "Playlists" heading + the listener's playlists (scrollable)
14. divider
15. Status strip (LAN sync, voice search, identify song, mini player)
16. **Settings** (pinned at the foot)

How deeper pages present:

| Flow | desktopUi / desktopApp presentation |
| --- | --- |
| Album / playlist detail | Replaces the content pane; the rail stays. Not a dialog. |
| Library browsing | Its own destination in the rail; the page is the content pane. |
| Settings | `settingsOpen` flag in the shell: fills the content pane, rail stays. |
| Playlist opened from the rail | Selects the row in the rail and fills the content pane. |
| Now playing | A docked pill bar along the bottom of the **content** area (right of the rail), full width of the content, max `1240.dp`, not a full-width strip and not a sheet. A separate full player opens from it. |
| Secondary panel (lyrics, queue, output) | Side panel beside the content, opened from the docked bar. |

The Android app's DESKTOP shell already presents detail and settings the same
way: a pushed page replaces the content pane and the rail stays, and the
mini player sits inside the content column, right of the rail.

## 7. What D1 uses today (baseline)

| Token | D1 (`DesktopRail.kt`, `DesktopMode.kt`) | desktopUi | Change? |
| --- | --- | --- | --- |
| Expanded / collapsed width | `240.dp` / `72.dp` | `220.dp` / `64.dp` | yes |
| Expanded breakpoint | `1200.dp` | `840.dp` | no — D1's hysteresis is kept |
| Rail background | `surfaceVariant` | sidebar background | dark: yes, light: same |
| End divider | none | `1.dp` | yes |
| Row corner | `24.dp` | `7.dp` | yes |
| Row padding | `16.dp` h | `9.dp` h, `7.dp` v | yes |
| Icon size | `24.dp` | `18.dp` | yes |
| Icon → label gap | `12.dp` | `10.dp` | yes |
| Row min height | `48.dp` | ~`32.dp` | no — keep `48.dp` |
| Selected wash | row turns `surface` | `onSurface` at `0.12` | yes |
| Hover wash | row turns `surface` | white at `0.07` | removed (touch) |
| Selected icon tint | `primary` | accent | same in both themes |
| Selected label | `onSurface`, SemiBold | `onSurface`, default weight | yes |
| Unselected tint | `onSurfaceVariant` | `onSurfaceMuted` | same value |
| Destination icons | `TabHome/TabRadio/TabLibrary/TabSearch` | `Home/Search/Radio/Library` | yes |
| Destination order | Home, Radio, Library, Search | Home, New, Search, Radio, Library | yes |
| Collapse control | chevron row at the bottom | chevron in the brand row at the top | yes |
| Brand row | none | logo + name + chevron | yes |
| Settings entry | none in the rail | pinned at the foot | yes |
| Page gutter / cards | `16.dp` (sharedUi `PAGE_GUTTER`) | `16.dp` | already equal |

## 8. Values approximated rather than extracted literally

1. Sidebar background in the light theme in-app: the desktop ships three light
   looks (Paper, Studio and others). Studio's neutral `#F2F2F4` is the closest
   to the app's own light scheme, so the app's `surfaceVariant` `#F2F2F7` is
   used instead of hardcoding a look file's colour.
2. The frosted sidebar (`sidebarBackground` at `0.55` alpha over glass) has no
   Android counterpart; the plain sidebar colour is drawn.
3. `desktopChromeDivider()` in acrylic mode (white at `0.14` alpha) is not
   reproduced; the hairline role is used in both themes.
4. The brand logo is a `desktopApp` drawable (`logo_mark`). `:app` may not
   depend on `desktopApp` resources, so D1's rail shows the app's own wordmark
   treatment: the destination list starts at Home, and the brand row shows the
   text label `BitChord` with the collapse chevron (no bitmap).
5. The rail's `tween(180)` width animation is not copied: D1's rail changes
   width instantly today, and animating it would be a new behaviour rather
   than a reskin.
6. `compactDensity` (a per-look flag that shrinks rail padding by `2.dp` and
   `4.dp`) is not modelled; the normal-density values are used.

## 9. Deliberately not copied

| desktopUi item | Why not |
| --- | --- |
| `New`, `History`, `Downloads`, `Local Music` rail rows | `:app` has no such top-level destinations; adding screens is not a reskin. Downloads and History stay pushed pages. |
| Playlist list with custom covers and lock badges in the rail | The rail is a tab rail in D1; the playlist list is a screen. Keeping it keeps the rail short and the state model unchanged. |
| Status strip (LAN sync, voice search, identify, mini player) | No matching feature set in the app's shell; voice search and identify are reachable elsewhere. |
| Right-click "Hide from sidebar" | Mouse-only affordance; on Android hidden rows would need a restore UI. |
| Window caption drag strip and window buttons | DeX draws its own window frame. |
| Account card in the rail | The account button already lives in the top bar, shared by both shells; duplicating it would create a second entry point to the same picker. |
| Side panel for lyrics / queue / output beside the content | Touch-first layout: the app opens these from the player as full sheets. |
| 32dp row height, 34dp brand row | Below Android's 48dp minimum touch target; heights are kept at 48dp while icon, text, corner and padding values match. |
| Hover-revealed affordances | Touch has no hover. In the rail the hover wash is replaced by the selected wash only; there is no hover state. |
| Row-level hover state for play buttons | On Android the play affordance is always visible; the rail has no hover-only controls. |

## 10. The docked player bar (D4)

Read from `desktopApp/.../DesktopDockedPlayerBar.kt` and the helpers it uses.
The shape (§2) and title type (§5) rows above come from the same file and are
repeated here only where the D4 work needed the exact line.

### Shape, frame and width

| Token | Value | Source |
| --- | --- | --- |
| Bar corner | `RoundedCornerShape(22.dp)` | `DesktopDockedPlayerBar.kt:82` |
| Max bar width | `1240.dp` | `:91` |
| Outer margin around the bar | `24.dp` horizontal, `10.dp` vertical | `:86` |
| Inner padding | `18.dp` horizontal, `10.dp` vertical (compact density `7.dp`) | `:99` |
| Bar tint | `playerBarBackground` at `0.62` alpha over the frosted pane | `:97-98` |
| Bar tint, dark default look | `#0D0D0F` (same as the app's `surface`) | `BitLookTheme.kt:72`, `:103` |
| Bar tint, light default look | `#FFFBF2` | `BitLookTheme.kt:246` |
| Glass | `surface` at `0.62` alpha, tint alpha `0.55` | `DesktopApp.kt:397`, `:8758` |
| Edge | hairline border at `0.55` alpha, `0.5.dp` | `DesktopApp.kt:409`, `:8758` |

### Left block: what is playing

| Token | Value | Source |
| --- | --- | --- |
| Cover | `46.dp` square, corner `6.dp` | `:112` |
| Empty-cover placeholder | `surface` fill, `MusicNote` glyph `19.dp` at `0.6` alpha | `:122-126` |
| Cover → title gap | `12.dp` | `:130` |
| Title block max width | `260.dp` | `:131` |
| Title | `titleSmall`, SemiBold, one line, ellipsised | `:134-140` |
| Artist | `bodySmall`, one line, ellipsised, secondary colour | `:143-149` |
| Block is also the "open the full player" target | clickable, corner `8.dp`, `2.dp` vertical padding | `:104-108` |

### Centre block: transport over the seek line

| Token | Value | Source |
| --- | --- | --- |
| Centre column width share | `weight(1.35f)`, `18.dp` horizontal padding | `:154` |
| Left and right blocks | `weight(1f)` each | `:105`, `:249` |
| Transport row spacing | `2.dp` | `:159` |
| Toolbar button | `30.dp` circle; play button `34.dp` | `:164`, `:181`; `DesktopApp.kt:5599` |
| Toolbar glyph | `18.dp`; play/pause glyph `24.dp` | `:178`, `:193` |
| Shuffle and repeat icons | `16.dp` | `:170`, `:218` |
| Time labels | `labelSmall`, `38.dp` wide each side | `:228-243` |
| Seek slider | fills the centre column, `20.dp` tall | `:236` |
| Slider colours | thumb and active track `onSurface`, inactive `onSurface` at `0.24` | `DesktopApp.kt:9374-9378` |

### Right block: panels and volume

| Token | Value | Source |
| --- | --- | --- |
| Panel buttons (lyrics, queue, identify, output) | four `30.dp` circles, `18.dp` glyphs, `2.dp` apart | `:253-282`, `:159` |
| Gap before the volume glyph | `6.dp` | `:285` |
| Volume glyph | `16.dp` | `:288` |
| Gap after the volume glyph | `6.dp` | `:294` |
| Volume slider | `88.dp` wide, track `4.dp` idle / `8.dp` active | `:296-299` |
| Selected panel tint | `onSurface`; the rest secondary | `:257`, `:265` |

### What D4 applied, and where

`MiniPlayer.kt` takes a `desktop: Boolean = false` parameter. Only the one call
site in the desktop shell passes `true`; every phone call site passes nothing
and reads the same constants it always read.

| Token | Phone bar | Desktop bar now |
| --- | --- | --- |
| Corner | `percent 50` pill | `22.dp` |
| Outer margin | `BAR_GUTTER` (`16.dp`) sides | `24.dp` sides, `10.dp` vertical |
| Inner padding | `12.dp` / `8.dp` | `18.dp` / `10.dp` |
| Cover | `40.dp`, corner `8.dp` | `46.dp`, corner `6.dp` |
| Video cover width | `71.dp` | `82.dp` |
| Cover → title gap | `10.dp` | `12.dp` |
| Title block | fills | capped at `260.dp` |
| Title | `titleMedium` | `titleSmall` SemiBold |
| Artist | `bodyMedium` | `bodySmall` |
| Edge | white at `0.10`, `0.5.dp` | `outline` at `0.55`, `0.5.dp` |
| Widest the bar gets | `440.dp` (`FLOATING_BAR_MAX_WIDTH`) | `1240.dp` (`DesktopShell.PLAYER_BAR_MAX_WIDTH`) |

Touch targets stay at the phone bar's `40.dp` slots: the desktop's `30.dp`
circles are mouse-sized, and §6's 48dp rule is not relaxed for this bar.

### Not copied in D4, and why

| desktopUi item | Why not |
| --- | --- |
| Transport row with shuffle, previous, next and repeat buttons | The phone bar has one transport pair (play/pause and next) plus a swipe for previous. Adding buttons is new functionality, not a reskin. |
| Seek line with two time labels | The mini player has no seek control at all; seeking lives in the full player. |
| Volume glyph and `88.dp` slider | The phone bar has no volume slider; the full player and the system volume own it. |
| Lyrics, queue, identify-song and output buttons on the bar | Same reason: features the phone bar does not expose. They stay in the full player. |
| Loading spinner in the play button | The phone bar already shows one in the same place; unchanged. |
| Cover → title block as a click target with its own `8.dp` corner | The whole phone bar is already the tap target for opening the player. A smaller inner target would shrink it, not restyle it. |
| `compactDensity` `7.dp` vertical padding | Not modelled in `:app`; the normal-density `10.dp` is used (also §8.6). |

## 11. Content screen headers (D5)

Read from `desktopUi/.../screens/HomeScreen.kt`,
`desktopUi/.../screens/LibraryScreen.kt` and `desktopApp/.../DesktopApp.kt`.

### The page's own heading

The desktop's pages carry none. `LibraryScreen` has a `showTitle` flag whose
KDoc says so (`LibraryScreen.kt:122-125`), and the shell passes it off; the
page starts straight at its first shelf. The window's search field lives in the
**sidebar**, not in the page (`DesktopApp.kt:5693`).

| Token | Value | Source |
| --- | --- | --- |
| Phone page heading, when drawn | `displayLarge`, `PAGE_GUTTER` h, `8.dp` v | `LibraryScreen.kt:138-147` |
| Desktop page heading | none | `LibraryScreen.kt:122-125` |

### Section heading (the row above every shelf)

| Token | Value | Source |
| --- | --- | --- |
| Row padding | `PAGE_GUTTER` horizontal, `10.dp` vertical | `HomeScreen.kt:447`, `:741` |
| Title | `headlineMedium` (`22.sp` / W700 in the desktop theme) | `HomeScreen.kt:454`, `:748`; `DesktopApp.kt:571` |
| Subtitle | `titleMedium`, `onSurfaceVariant`, one line | `HomeScreen.kt:462` |
| Title block | `weight(1f)`, up to two lines, ellipsised | `:449-466` |
| "Show all" | `titleSmall`, `primary`, `12.dp` start padding, `4.dp` vertical | `:766-771` |
| View toggle (Recents) | `32.dp` circle, `19.dp` glyph, `8.dp` before it | `:470-495` |

### Settings page heading

| Token | Value | Source |
| --- | --- | --- |
| Title | `headlineMedium`, Bold | `DesktopApp.kt:6947-6951` |
| Row | `top = 20.dp`, `bottom = 12.dp`, title left, search right | `:6941-6944` |
| Search field beside it | `280.dp` wide, `24.dp` start gap | `:6952-6958` |

### Release (album / playlist) heading

| Token | Value | Source |
| --- | --- | --- |
| Type label | `labelMedium`, SemiBold, upper case, letter spacing `1.2.sp` | `DesktopApp.kt:8340-8345` |
| Title (no wordmark) | `displaySmall`, Bold, up to two lines | `:8368-8375` |
| Credit line | `titleMedium` in the accent colour, `6.dp` under the title | `:8377-8383` |
| Metadata line | `bodySmall`, `8.dp` under the credit | `:8384-8386` |

### The desktop search field

Moved to the sidebar in the desktop shell, so it is not part of a page header
here at all — recorded for reference only.

| Token | Value | Source |
| --- | --- | --- |
| Field | `36.dp` tall, corner `7.dp` | `DesktopApp.kt:6066-6070` |
| Fill and edge | `onSurface` at `0.07`, border `1.dp` at `0.10` | `:6070-6071` |
| Inner padding | `9.dp` horizontal | `:6073` |
| Search glyph → text | `18.dp` glyph, `8.dp` gap | `:6095-6101` |
| Text | `bodyMedium` | `:6085` |

### What D5 applied, and where

One flag, `LocalDesktopContentHeader` (`sharedUi/.../Common.kt`), is provided
by the shell around the content area and read by the headings below. False on
every phone screen, so each one draws the constant it drew before.

| Heading | Phone | Desktop shell now |
| --- | --- | --- |
| Section heading (`SectionHeader`) | `titleMedium` | `headlineMedium` |
| Section subtitle | `bodyMedium` | `titleMedium` |
| Settings page title | `displayLarge` | `headlineMedium` Bold |
| Release title (`DetailScreen`) | `displayLarge` | `displaySmall` Bold |

The headings, their padding, the "Show all" action and the section rows are
otherwise untouched: `PAGE_GUTTER` and the `10.dp` vertical padding were
already the desktop's own numbers.

### Not copied in D5, and why

| desktopUi item | Why not |
| --- | --- |
| Removing the page heading entirely | A reskin, not a restructure: the app's pages are told whether to draw a heading by their callers, and turning it off per shell would move every list up a row. The heading is restyled instead. |
| Search field in the sidebar | The rail has no search field, and adding one would be a new control in the rail. Search stays a destination. |
| Search field beside the Settings title | Same reason: a second place to search settings the phone does not have. |
| Release page's left-aligned header with a type label, credit and metadata lines | A different layout of the header, not a different style of it. The centred hero keeps its structure; only the title's type changed. |
| Library's `displayLarge` heading, as drawn when `showTitle` is on | That is the phone's own heading, drawn by the same composable; the desktop shell uses the app's page heading and restyles it, so there is nothing separate to copy. |
