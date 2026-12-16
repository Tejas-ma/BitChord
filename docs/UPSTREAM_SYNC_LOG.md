# Upstream Sync Log

- Integration branch: merge/upstream-20261216-220341
- Upstream remote: https://github.com/kushagrasinghx/BitChord.git
- Upstream default branch: main
- UPSTREAM_BRANCH chosen by user: v1.11.1 (upstream/v1.11.1)
- Rollback tag: pre-upstream-sync-TS=20261216-220341 (created locally at origin/Devlopment; push to origin FAILED: no GitHub credentials in this environment)
- Start HEAD: d051be67d35f5d61deb73d607ba9eaac33425bcf

## 1. Preflight and backup

- Fork working tree: clean. No merge/rebase/cherry-pick in progress. Stash list empty.
- Local preflight HEAD: d051be67d35f5d61deb73d607ba9eaac33425bcf (Devlopment)
- Rollback tag created locally: pre-upstream-sync-TS=20261216-220341 -> d051be67. Push failed (no credentials; gh not installed).
- Integration branch created from origin/Devlopment: merge/upstream-20261216-220341.
- NOTE: all pushes to origin and PR creation are blocked in this environment. Local commits only.

## 2. Inventory

(pending)

### 2a. Divergence

- Merge base: a085ac6fa7690f017f10ad49a22992c68061cd5f (Merge PR #2044 docs/security-policy)
- `git rev-list --left-right --count upstream/v1.11.1...origin/Devlopment` = 432 123
- Incoming commits: 432 (origin/Devlopment..upstream/v1.11.1)
- Fork-only commits: 123 (upstream/v1.11.1..origin/Devlopment)

### 2b. Fork-only inventory (merge-base..origin/Devlopment)

Grouped by area; key symbols/files must survive (grep file counts on origin/Devlopment):

- **Desktop app/UI + packaging** (547 files changed/added under desktopApp/, desktopUi/):
  desktopApp/, desktopUi/, DESKTOP.md, desktopApp/packaging/*, desktopApp/native/*.
  Incoming changes to desktopApp/ and desktopUi/: NONE.
- **Desktop CI**: .github/workflows/build-linux.yml (Linux x64+arm64), build-macos.yml (macOS x64+arm64),
  windows-exe.yml (Windows x64+arm64), release.yml (Test + Windows x64/arm64 + macOS x64/arm64 + Linux + Android + publish).
  grep: build-linux.yml files=3, build-macos.yml files=3, windows-exe.yml files=6.
- **Entrance animation**: app/src/main/java/com/music/bitchord/ui/entrance/EntranceOverlay.kt,
  assets/entrance/*, app/src/main/res/raw/entrance_portrait.mp4, drawable-nodpi/entrance_poster_portrait.png.
  grep proof: EntranceOverlay files=3 (MainActivity.kt, EntranceOverlay.kt, +1).
- **Prism canvas / live wallpaper / lock-screen canvas**: data/canvas/{CanvasRepository,CanvasCache,ClipDecode,YoutubeHighlightCanvas}.kt,
  playback/{BitChordLiveWallpaperService,LiveWallpaperBridge,LiveWallpaperLauncher,LiveWallpaperVideoRenderer,LiveMediaCoverWallpaper}.kt,
  ui/player/CanvasArtworkPlayer.kt, res/xml/bitchord_live_wallpaper.xml.
  grep proof: YoutubeHighlightCanvas=5, ClipDecode=4, BitChordLiveWallpaperService=6, LiveWallpaperVideoRenderer=2,
  LiveMediaCoverWallpaper=4, CanvasRepository=13.
- **Blend**: data/blend/AndroidBlend.kt, ui/screens/BlendHubScreen.kt, BlendDetailScreen.kt, ui/components/BlendQrScanner.kt.
  grep proof: AndroidBlend=5, BlendHubScreen=4, BlendDetailScreen=4.
- **Lock screen**: data/security/LockPrefs.kt, ui/components/LockDialogs.kt. grep proof: LockPrefs=4.
- **Voice / Android Auto / Media3**: playback/VoicePlayback.kt, ui/components/VoiceInputDialog.kt, app/build.gradle.kts media3,
  AndroidManifest voice/auto entries. grep proof: VoiceInputDialog=2.
- **LAN sync**: lansync/LanSyncAndroid.kt. grep proof: LanSyncAndroid=2.
- **Backup/crypto**: data/backup/{AccountKeyVault,BackupCipher,DriveApi,DriveBackup,ReplaySync}.kt.
  grep proof: BackupCipher=4, AccountKeyVault=2.
- **Branding/covers**: data/TitleLogoStore.kt, data/PlaylistCoverStore.kt. grep proof: TitleLogoStore=4, PlaylistCoverStore=8.
- **Fork UI/i18n**: ~90 locale strings.xml, AndroidAppUiHost.kt, SettingsSheet.kt, MainActivity.kt changes.
- **tvOS**: tvosApp/, .github/workflows/tvos.yml (files=3).
- **CI/workflows**: android.yml reworked triggers/jobs, check.yml backend-only, web.yml triggers, deploy-backend.yml
  gated by vars.ENABLE_BACKEND_DEPLOY, tv.yml, tvos.yml, release.yml, build-linux.yml, build-macos.yml, windows-exe.yml.
  Fork deleted upstream workflows close-issue.yml, contributors-image.yml, update-contributors.yml.
- **Other fork features**: Rocket/Blend/entrance/title-logo/etc. in app; shared/sharedUi edits (HomeLayout untouched by fork).

### 2c. Incoming scope (merge-base..upstream/v1.11.1)

Area summary of incoming diff:
- web/: 267 lines changed (278 files; then deleted by 2e7d9d37 "move web/ to TeamBitChord/BitChord-PC")
- app/: 47 files (Plus 21 new locale translation files; Karaoke, Proxy, HomeLayout, Android Auto, keep-screen-on,
  artist-video toggle, media/proxy, baseline profiles, onnxruntime aar, etc.)
- shared/: 39 files (new ProxyConfig/ProxyRouter, karaoke FFT/stem/vocal cut, HomeLayout, TopPicks, InnertubeParser,
  LyricsRepository, etc.)
- sharedUi/: many files (Queue redesign, haptics, karaoke UI, lyrics share, home/speed dial, etc.)
- sharedUi locale strings: de/es/fa/fr/he/hi/id/it/ja/ko/pl/pt/ru/sv/th/tr/vi/zh-rHK/zh-rTW/zh/values added keys
- backend/: 4 files (main.go, main_test.go, party/party.go, party/party_test.go)
- native/onnxruntime: 3 files (build.sh, opconfig.py, required_operators.config)
- root: build.gradle.kts (version 45/1.11), settings.gradle.kts (+4), README.md
- tv/: tv/build.gradle.kts + TvUpdateDialog.kt, TvExploreScreen.kt; wearos/: 2 files
- docs/PROXY.md added; docs/web-app-build-prompt.md deleted; licenses/Vazirmatn-OFL.txt added
- .github/workflows: android.yml (+1 line ADDON_AUTH_SERVER), check.yml (+1 line ADDON_AUTH_SERVER), web.yml deleted (57 lines)

Incoming workflow files:
- android.yml (modified): Android CI, adds `ADDON_AUTH_SERVER` secret to local.properties.
- check.yml (modified): Go backend checks, adds `ADDON_AUTH_SERVER` secret to local.properties.
- web.yml (deleted): web CI (typecheck/test/build) removed because web/ moved to TeamBitChord/BitChord-PC.
- No other incoming workflow changes. No incoming desktop jobs.

Upstream first-parent checkpoints from base to upstream/v1.11.1:
1. 06b65858 Merge PR #2250 feat/desktop-electron (124 commits in segment)
2. 84e796cd Merge PR #1684 fix/1620-keep-screen-on (303 commits in segment)
3. 00da331e V1.11 (#2408) (1 commit)
4. 824b4334 chore: release v1.11 (versionCode 45, phone/watch and TV) (1 commit)
5. 2e7d9d37 chore: move web/ to TeamBitChord/BitChord-PC (#2451) (1 commit)
6. a1e50fde Merge PR #2461 fix/source-proxy-eviction-main-thread (2 commits)

### 2d. Fork identity (fork wins on conflict)

- applicationId/namespace: `com.music.bitchord` (dev flavor overrides applicationId to `com.dev.bitchord`); unchanged by upstream.
- versionName/versionCode: fork start 1.10.1 / 43; upstream bumped to 1.11 / 45. Fork did not change these, so take upstream's
  higher versionCode 45 / versionName 1.11 (same naming scheme). Reported.
- Signing/secrets: fork uses signingConfig `shared` (from keystore.properties) with debug fallback for both debug and release;
  upstream uses `release` + null. Keep fork's `shared` scheme. CI secret names kept from fork
  (`KEYSTORE_BASE64`, `LASTFM_API_KEY`, `LISTEN_TOGETHER_SERVER`, etc.); take incoming `ADDON_AUTH_SERVER` addition.
- App name/icons/branding: `app_name` = `BitChord` both sides; icons unchanged; fork strings/locale translations win on conflict.
- Default server address: `BuildConfig.LISTEN_TOGETHER_SERVER` from local.properties/env (no hardcoded default).
  Invite origin: `JamInviteLink.ORIGIN = https://bitchord.kushagrasingh.in`, manifest host `bitchord.kushagrasingh.in`,
  custom scheme `bitchord://party`. Keep fork values.
- Backend deploy config: fork deploy-backend.yml gated by `vars.ENABLE_BACKEND_DEPLOY == 'true'`, Oracle secrets
  (`ORACLE_DEPLOY_KEY`, `ORACLE_HOST`, `ORACLE_KNOWN_HOSTS`). Upstream did not change deploy-backend.yml. Keep fork.

### 3. Desktop and CI policy

- Desktop CI kept exactly as fork: build-linux.yml, build-macos.yml, windows-exe.yml, release.yml.
- Web: upstream deleted web/ and web.yml; fork had NO changes under web/ since merge base. Accept upstream web/ deletion
  and web.yml deletion (reason: files upstream deleted that fork never touched). Fork-only web.yml trigger changes dropped.
- No incoming workflow builds desktop installers/artifacts. Upstream has no desktop workflow.

### 4. Merge strategy

- Measured conflicts: `git merge --no-commit --no-ff upstream/v1.11.1` -> 35 conflicted files (>25) -> BATCHES.
- Batches are the six upstream first-parent checkpoints listed in 2c (upstream's first-parent history contains only
  these 6 commits; the large segments are single GitHub PR merge commits, so they cannot be split at first-parent).
