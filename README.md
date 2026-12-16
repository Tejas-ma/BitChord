<div align="center">

<br/>
<br/>

<img src="Logo.png" alt="BitChord app icon" width="200" />

# BitChord

### Aesthetic YouTube Music Client

<br/>

[![Latest release](https://img.shields.io/github/v/release/kushagrasinghx/BitChord?style=for-the-badge&labelColor=0d1117)](https://github.com/kushagrasinghx/BitChord/releases)
[![License](https://img.shields.io/github/license/kushagrasinghx/BitChord?style=for-the-badge&labelColor=0d1117)](https://github.com/kushagrasinghx/BitChord/blob/main/LICENSE)
[![Downloads](https://img.shields.io/github/downloads/kushagrasinghx/BitChord/total?style=for-the-badge&labelColor=0d1117)](https://github.com/kushagrasinghx/BitChord/releases)
[![Listening now](https://api.bitchord.kushagrasingh.in/api/stats/live/badge.svg)](https://api.bitchord.kushagrasingh.in/api/stats/live)

<br/>

[**Download**](#download) · [**Features**](#features) · [**Contributing**](#contributing) · [**Support**](#support) · [**Disclaimer**](#disclaimer)

<br/>

<a href="https://fmhy.net/mobile#youtube-music" target="_blank" rel="noopener noreferrer"><img src="https://cdn.jsdelivr.net/gh/JMcrafter26/badges@main/src/assets/available/fmhy/cozy.svg" alt="Featured on FMHY" height="55"/></a>
<a href="https://trendshift.io/repositories/177639?utm_source=repository-badge&amp;utm_medium=badge&amp;utm_campaign=badge-repository-177639" target="_blank" rel="noopener noreferrer"><img src="https://trendshift.io/api/badge/repositories/177639" alt="kushagrasinghx%2FBitChord | Trendshift" width="250" height="55"/></a>

</div>

> [!IMPORTANT]
> BitChord is not affiliated with, endorsed by, or connected to YouTube or Google in any way. Use it at your own discretion.

---

<div align="center">

<img src="Banner.png" alt="BitChord banner" width="100%" />

<h1><a id="features"></a>Features</h1>

<table>
  <tr>
    <td width="50%" valign="top">

#### Playback
- **Search, browse and play** anything available on YouTube Music.
- **One search, every source** — YouTube Music, JioSaavn, configured module and addon sources and your local library answer together, each row badged with where it came from.
- **Podcasts** — shows and episodes sit alongside your music, with a filter for when you only want music.
- **Hi-Res lossless audio** — FLAC/ALAC from a configured module source, with YouTube Music as fallback.
- **Gapless playback with true crossfade**, adjustable 0–12s.
- **Automix [Beta]** — DJ-style transitions with beat-matching and tempo-stretching.
- **Offline downloads** — save tracks with embedded metadata. A finished download is recorded once, in place, and shows up in the device's library and in search without a second copy or a re-encode; partial `.part`/`.tmp` files are ignored.
- **Local music library** integration, indexed as files land — on Android through MediaStore, on desktop by watching the music folders — so an offline track is found by text or voice search with no connection.
- **Background playback** via a proper foreground media session.
- **Apple-like lyrics animation** — credit to [binimum](https://github.com/binimum/am-lyrics).

#### Connectivity & Accounts
- **Sign in with your Google account** for personalized content.
- **Spotify integration** — connect your account to play your playlists and Liked Songs.
- **Discord Rich Presence** — in-app login, live track/artist/album and progress.
- **Scrobbling** to Last.fm and ListenBrainz.
- **Listen Together** — host or join a synced listening party, with same-account LAN sync and hand-off between devices on the same network.
- **Pluggable sources** — add, edit, test and health-check module sources.
- **Google Drive backup** (Android) — your listening history, settings and custom covers sync between your own devices through BitChord's hidden app folder in your Drive. Restoring as a device writes its custom playlist and album covers back into this device's own cover directory and re-applies them, so they appear straight away; older backups without covers still restore.
- **Proxy support** — HTTP and SOCKS5 proxies with optional authentication, plus per-source overrides. [Details](docs/PROXY.md).

    </td>
    <td width="50%" valign="top">

#### Experience
- **Voice search and Identify Song** — speak a request, or tap the microphone once to name whatever is around you: a song playing out loud, a tune you hum, or a line you sing. One tap, no mode to choose, no other app involved; the sheet shows which stage is working and how it knew. On desktop the same sheet names a track from the microphone.

#### How Identify Song listens

One recording goes through four stages in order, and the first one that answers ends it:

1. **The recording's own fingerprint** — what is playing out loud is matched against the catalogue the way a fingerprint matcher does, from the peaks in the audio.
2. **ACRCloud**, when you have added your own keys in Settings, matchers humming and singing against its catalogue.
3. **The melody** — the pitch tracking draws the semitone steps of the tune you hummed (`MelodyContour`). Steps survive a change of key, of octave and of voice, so the same tune hummed by anyone lines up. Melodies BitChord has already named are kept on the device, which is how a repeat hum is answered with no connection at all.
4. **The words** — a sung line is transcribed in the app, its filler syllables ("la la la", "ooh") are dropped, and the remaining phrase becomes the search, so your downloads and the online catalogues answer together with your own files first.

The microphone is handed from stage to stage, never held by two recorders, and it is released as soon as the recording ends. Android transcribes sung words with the platform's in-app recogniser; on Windows, macOS and Linux the lyric stage uses a local speech-to-text tool (`whisper-cli` or `whisper` on `PATH`, or whatever `BITCHORD_STT_COMMAND` names) and simply reports that it is unavailable when none is installed — the first three stages still work.
- **Every screen** — a remote-first Android TV interface, a Wear OS remote-and-speaker app, and Windows, macOS and Linux desktop builds from the same code.
- **Command palette** (desktop) — a fuzzy keyboard jump to any song, playlist, output or player action.
- **Animated album canvas** — motion artwork on the now-playing screen.
- **Word-synced lyrics** — word/syllable-level highlighting from multiple sources.
- **Lyrics providers** — credit to [lrc.red](https://lrc.red), [BiniLyrics](https://github.com/binimum), [BetterLyrics](https://github.com/better-lyrics/better-lyrics), [LyricsPlus](https://github.com/ibratabian17/YouLyPlus), [SimpMusic](https://github.com/maxrave-dev/SimpMusic), [Unison](https://unison.boidu.dev), [Megalobiz](https://www.megalobiz.com), [KuGou](https://www.kugou.com), [LRCLIB](https://lrclib.net) and [Genius](https://genius.com).
- **Dynamic, artwork-driven theming** — Material palette extracted from album art.
- **Frosted-glass UI** — Telegram-style translucent bars via Haze, Material 3 theming.
- **Custom covers** — give a playlist or an album your own artwork from its header, overflow menu or bottom sheet on Android and desktop alike; it is stored on the device, drawn on its header and cards ahead of any fetched thumbnail, and the stored hash changes with it so an open page and the library behind it redraw instead of showing the previous image. It falls back to the embedded or fetched image when the file is missing or unreadable.

#### Controls & Tweaks
- **Per-network audio quality** — separate quality ceilings for Wi-Fi and mobile data.
- **Playback speed control** (0.5×–2.0×) and **skip silence**.
- **Sleep timer** — fixed presets or "stop after this track".
- **System equalizer** integration.
- **Bit-perfect output** — exclusive output to a USB DAC or the built-in DAC, sending lossless tracks unchanged at each track's own rate and bit depth. Thanks to [Mornye](https://github.com/mornyeapp/Mornye) for the reference.
- **Stats for nerds** — codec, bit depth, sample rate, and more on the now-playing screen.

    </td>
  </tr>
</table>

</div>

---

<div align="center">

<h1><a id="download"></a>Download</h1>

<a href="https://github.com/kushagrasinghx/BitChord/releases" target="_blank" rel="noopener noreferrer"><img src="https://cdn.jsdelivr.net/gh/JMcrafter26/badges@main/src/assets/supported/android/cozy.svg" alt="Download for Android" height="55"/></a>

Grab the latest signed APK from the [Releases](https://github.com/kushagrasinghx/BitChord/releases) page. Sideloading requires enabling "Install unknown apps" for whichever app you download it with.

Desktop builds for Windows, macOS and Linux are on the same page — `.exe`, `.msi` and portable `.zip`, `.pkg` and `.dmg`, and `.run`, `.deb`, `.rpm` and `.AppImage`. Every download carries its own Java runtime, FFmpeg and ONNX natives, so nothing else has to be installed first; see [DESKTOP.md](DESKTOP.md) for install notes.

| Platform | File | Install |
|---|---|---|
| Android | `BitChord-<version>.apk` | Sideload it, with "Install unknown apps" enabled for the app you download it with. |
| Windows | `BitChord-<version>-windows-x64-setup.exe` | Run the wizard. Per-user, no administrator rights needed. |
| Windows | `BitChord-<version>-windows-x64.msi` | The same install, for deployment tools. |
| Windows | `BitChord-<version>-windows-x64-portable.zip` | Unzip anywhere and run `BitChord.bat`; needs a Java 21 runtime. |
| macOS | `BitChord-<version>-macos-<arch>.pkg` | Double-click: welcome page, macOS 12 check, installs to `/Applications`. |
| macOS | `BitChord-<version>-macos-<arch>.dmg` | Drag BitChord onto Applications. |
| Linux | `BitChord-<version>-linux-<arch>.run` | `chmod +x` and run it — GUI wizard, or `--cli` / `--unattended --prefix <dir>`; `--uninstall` removes it. |
| Linux | `BitChord-<version>-linux-<arch>.deb` | `sudo apt install ./BitChord-<version>-linux-<arch>.deb` |
| Linux | `BitChord-<version>-linux-<arch>.AppImage` | `chmod +x` and run it; nothing to install. |

`<arch>` is `arm64` or `x64`, and each desktop artifact is built on a runner of that architecture.

#### The Linux `.run` installer

It needs no package manager and no root: it carries the whole app, verifies the payload's length and SHA-256 before extracting anything, and writes an `uninstall.sh` beside the app.

```bash
chmod +x BitChord-<version>-linux-<arch>.run
./BitChord-<version>-linux-<arch>.run                       # wizard
./BitChord-<version>-linux-<arch>.run --prefix ~/apps/bitchord
./BitChord-<version>-linux-<arch>.run --unattended --prefix "$HOME/.local/opt/bitchord"
./BitChord-<version>-linux-<arch>.run --uninstall
```

- **Graphical wizard** (default when `$DISPLAY` or `$WAYLAND_DISPLAY` is set): welcome, install scope and path, menu/shortcut options, a progress window during checksum verification and extraction, and a completion page that can launch BitChord. It uses `zenity`, `yad` or `kdialog`, whichever is installed; with none of them, or with `--cli`, the same steps run as terminal prompts.
- **Scope:** user install goes to `~/.local/opt/bitchord`, with the launcher at `~/.local/bin/bitchord`, the menu entry under `$XDG_DATA_HOME/applications`, the icon under `$XDG_DATA_HOME/icons/hicolor`, and config/data in `$XDG_CONFIG_HOME/bitchord` and `$XDG_DATA_HOME/bitchord`. Choosing the system-wide scope, or running as root, installs to `/opt/bitchord` with `/usr/local/bin` and `/usr/share/applications`, asking for admin rights through `pkexec` (or `sudo`) when the session is not already root.
- **Flags:** `--unattended` (also `-y`) for CI and scripts, `--cli` for the terminal wizard, `--prefix <dir>`, `--skip-integration`, `--desktop-shortcut`, `--quiet`, `--list`, `--uninstall`, `--help`.

The Windows installers are built by the **Windows EXE** workflow and uploaded as the files themselves, not inside another archive: `BitChord-<version>-windows-x64-setup.exe`, `BitChord-<version>-windows-x64.msi` and the portable `BitChord-<version>-windows-x64-portable.zip`. When the repository has been accepted by the [SignPath Foundation](https://signpath.org/), the setup is submitted for signing during the build and the signed copy is the one published; without that approval the same build ships unsigned rather than failing.

### Build from source

A JDK 21 is the only requirement for the desktop app; the Android build also needs the Android SDK (compile SDK as configured in `app/build.gradle.kts`).

```bash
# Android: the unit tests, with the desktop modules left out
./gradlew :app:testDevDebugUnitTest -Pbitchord.skipDesktop=true

# Desktop: the shared, desktop-UI and desktop-app test suites
./gradlew :shared:jvmTest :desktopUi:jvmTest :desktopApp:test -Pbitchord.skipAndroid=true

# Desktop: a runnable image for the host platform
./gradlew :desktopApp:createDistributable -Pbitchord.skipAndroid=true
```

Windows installers are produced with `:desktopApp:packageExe`, `:desktopApp:packageMsi` and `:desktopApp:windowsPortable` (see [desktopApp/BUILDING-WINDOWS.md](desktopApp/BUILDING-WINDOWS.md)); `.github/workflows/windows-exe.yml` does the same on a Windows runner and uploads the results.

macOS and Linux are built the same way, on a runner of the target architecture (neither can be cross-packaged):

```bash
# macOS: BitChord.app, the .dmg, and the custom-installer .pkg
./gradlew :desktopApp:packageDmg :desktopApp:packageMacInstaller -Pbitchord.skipAndroid=true

# Linux: .deb, .rpm, the single-file .AppImage, and the self-extracting .run installer
./gradlew :desktopApp:packageDeb :desktopApp:packageRpm :desktopApp:packageAppImage :desktopApp:packageLinuxRunInstaller -Pbitchord.skipAndroid=true
```

Signing and notarization are opt-in through `local.properties` or the environment (`MACOS_SIGN_IDENTITY`, `APPLE_ID`, `APPLE_APP_SPECIFIC_PASSWORD`, `APPLE_TEAM_ID`); without them the disk image still builds, unsigned. Details in [desktopApp/BUILDING-MACOS.md](desktopApp/BUILDING-MACOS.md) and [desktopApp/BUILDING-LINUX.md](desktopApp/BUILDING-LINUX.md).

`BitChord-<version>-macos-arm64.pkg` and `-macos-arm64.dmg` (likewise `-macos-x64`) come from the **macOS** workflow (Apple Silicon and Intel runners); `BitChord-<version>-linux-x64.run`, `-linux-x64.deb`, `-linux-x64.AppImage` and their `-linux-arm64` counterparts come from the **Linux** workflow (`ubuntu-latest` and `ubuntu-24.04-arm`), which also installs the `.run` into a temporary prefix and uninstalls it as a smoke test.

On Windows, macOS, Linux or the web? Get **[BitChord for PC](https://github.com/TeamBitChord/BitChord-PC)**.


</div>

---

<div align="center">

<h1><a id="contributing"></a>Contributing</h1>

We welcome contributions to BitChord! Please review our [Contributing Guide](CONTRIBUTING.md) and [Code of Conduct](CODE_OF_CONDUCT.md) before submitting a Pull Request.

[**Contributing Guide**](CONTRIBUTING.md) · [**Code of Conduct**](CODE_OF_CONDUCT.md) · [**Maintainers**](MAINTAINERS.md) · [**Additional Docs**](ADDITIONAL.md)

### Thanks to all contributors ❤

<a href="https://github.com/kushagrasinghx/BitChord/graphs/contributors">
  <img src="https://raw.githubusercontent.com/kushagrasinghx/BitChord/contributors/contributors.svg" />
</a>

</div>

---

<div align="center">

<h1><a id="support"></a>Support</h1>

BitChord is free and always will be — if it's earned a spot in your rotation, you can chip in here:

<a href="https://ko-fi.com/kushagrasinghx" target="_blank" rel="noopener noreferrer"><img src="https://cdn.jsdelivr.net/gh/JMcrafter26/badges@main/src/assets/donate/kofi-singular-alt/cozy.svg" alt="Support me on Ko-fi" height="55"/></a>
<a href="https://paypal.me/kuxhagrasingh" target="_blank" rel="noopener noreferrer"><img src="https://cdn.jsdelivr.net/gh/JMcrafter26/badges@main/src/assets/donate/paypal-plural/cozy.svg" alt="Support us on PayPal" height="55"/></a>

<br/>
<img src="upi_support.jpg" alt="UPI Support" width="250" />

</div>

---

<div align="center">

<h1><a id="disclaimer"></a>Disclaimer & Legal Notice</h1>

BitChord is an independent, community-driven third-party audio player and client. It is **not** associated with Google LLC, YouTube Music, Deezer, Telegram, or any of their parent companies.

* **No Media Hosting:** BitChord does not host, upload, or store copyrighted music files. It operates strictly as an interface to scan local device storage or stream media directly from public, public-facing, or user-authenticated APIs.
* **Fair Use & API Usage:** This software is created solely for personal research, educational, and fair-use purposes. The user is entirely responsible for ensuring their usage aligns with their local copyright laws and YouTube Terms of Service.
* **No Ad-Blocking Guarantee:** While BitChord focuses on providing a clean listening environment, it does not guarantee permanent bypasses or modifications to commercial third-party platform conditions.
* **Copyleft:** BitChord is free software under the GPLv3. The license does not let anyone forbid others from selling or redistributing copies, but any distribution must come with the Corresponding Source under the same license.

</div>

---

<div align="center">

<h1><a id="license"></a>License</h1>

This project is licensed under the **GNU General Public License v3.0 (GPLv3)**. See the [LICENSE](LICENSE) file for details.

</div>
