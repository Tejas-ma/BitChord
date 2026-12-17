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

### 5. Batches, conflicts and decisions

Note: an older integration branch `merge/upstream-20261216-114056` (upstream/v1.11) exists in the Ubuntu proot workspace at `/root/BitChord`. This run uses `upstream/v1.11.1` as selected by the user in this session. Its uncommitted localization fill was reviewed and reproduced here.

Batch commits:
1. `23ef6648` Merge upstream batch 1 (a085ac6f..06b65858)
2. `1847b7f2` Merge upstream batch 2 (06b65858..84e796cd)
3. `c6078032` Merge upstream batch 3 (84e796cd..00da331e)
4. `1c3e8512` Merge upstream batch 4 (824b4334)
5. `5dadd83f` Merge upstream batch 5 (824b4334..2e7d9d37)
6. `2c0d71d1` Merge upstream batch 6 (2e7d9d37..a1e50fde)

Batch 1 (`06b65858`, 124 commits):
- `.github/workflows/android.yml` conflict -> kept fork workflow (triggers/jobs/secrets), added incoming `ADDON_AUTH_SERVER` env and local.properties line. Reason: fork triggers/secret names win; incoming line was additive.
- `.github/workflows/check.yml` conflict -> kept fork backend-only check.yml; incoming addition belonged to the Android job the fork deliberately removed.
- `.github/workflows/desktop.yml` (incoming new) -> removed (`git rm`). Reason: desktop CI policy; incoming Electron desktop installer workflow must not be kept.
- `app/build.gradle.kts`, `AddonAuth.kt` auto-merged (ADDON_AUTH_SERVER empty fallback).

Batch 2 (`84e796cd`, 303 commits; 29 conflicts):
- `README.md` -> kept both bullets (fork Drive backup + upstream Proxy support).
- `app/build.gradle.kts` -> kept fork biometric/CameraX/ML Kit dependencies and upstream `androidx.webkit`.
- `app/src/main/AndroidManifest.xml` -> combined one `<queries>` with fork Google Sound Search package + upstream Android Auto provider.
- `MainActivity.kt` (5 hunks) -> kept both vars; kept fork unifiedSources + addonCeiling block; kept both BackHandlers; combined AcrCloud editor + upstream Resonance login + upstream LastfmSignInHost; combined trailing helper blocks (fork AcrCloud/cover/Explore helpers + upstream UpdateDialogHost/HomeLayout helpers).
- `AppSettings.kt` (5 hunks) -> both imports; both canvasEnabled/disableArtistVideo init; kept AcrCloud block + added Resonance block; both setter functions; both keys.
- `PlaybackService.kt` (8 hunks) -> lyrics keeps LiveWallpaperBridge + upstream serviceLyricsFor update; media session keeps fork playerCommands with upstream `AcceptedResultBuilder(session, controller)`; onGetChildren playlist block uses upstream new logic with fork `CollectionLocks.isGated` visibility filter; onSearch uses upstream ranked search plus fork `notifySearchResultChanged`; resolveMediaItems keeps fork voiceRequest branch (fallback adapted to upstream `voiceSongs`) and upstream `!searchQuery.isNullOrBlank()` branch; playlist/browse branches keep fork CollectionLocks guards; search/offline uses upstream ranked pipeline (superset); kept fork HIGHLIGHT_VIDEO_ID, MAX_OFFLINE_VOICE_RESULTS, ROOT_CHILDREN and upstream KARAOKE_TICK_MS.
- `AppLanguageDialog.kt` -> kept fork full language list, added upstream Swedish ("ko" already in fork list).
- `SettingsSheet.kt` (2 hunks) -> both state vals; kept both rows (fork BitChord Canvas switch + upstream disable artist video switch).
- `locales_config.xml` -> kept fork locale list, added `sv`.
- `app/src/main/res/values/strings.xml` + 19 locale strings -> combined both blocks; checked no duplicate keys / valid XML.

Batch 3 (`00da331e`, 1 commit; 6 conflicts):
- `BitChordApplication.kt` -> kept both `AndroidBlend.install(this)` and `LanConnect.init(this)`.
- `AppUpdateChecker.kt` -> kept fork repository URL (`Tejas-ma/BitChord`) in RELEASES_URL, added upstream RECENT_RELEASES_URL and TV_APK_PREFIX.
- `AppLanguageDialog.kt` -> kept fork list (already contains fa).
- `SettingsSheet.kt` -> kept both rows: fork LAN Sync + upstream Connect to PC.
- `MainActivity.kt` -> kept fork topBarTitleFor call; added upstream `AppRoute.Connect` branch to the helper.
- `app/src/main/res/values-fa/strings.xml` -> merged upstream Persian translations for matching keys + fork-only keys; 1589 keys, 0 duplicates, valid XML.

Batch 4 (`824b4334`, release v1.11) -> clean. Root version becomes versionCode 45 / versionName 1.11.

Batch 5 (`2e7d9d37`, move web/) -> `README.md` kept fork desktop docs + upstream BitChord-PC link; accepted upstream deletion of `.github/workflows/web.yml` and web/ (fork had 0 changes under web/; fork web.yml trigger tweaks dropped with the app). Deleted 278 web/* files + docs/web-app-build-prompt.md per upstream.

Batch 6 (`a1e50fde`, source proxy fix) -> clean.

### 5. Feature-loss guard (final)

Key symbol file counts (origin/Devlopment -> HEAD):
EntranceOverlay 3->4; YoutubeHighlightCanvas 5->6; ClipDecode 4->5; BitChordLiveWallpaperService 6->7;
LiveWallpaperVideoRenderer 2->3; LiveMediaCoverWallpaper 4->5; AndroidBlend 5->6; BlendHubScreen 4->5;
BlendDetailScreen 4->5; LockPrefs 4->5; LanSyncAndroid 2->3; VoiceInputDialog 2->3; BackupCipher 4->5;
AccountKeyVault 2->3; TitleLogoStore 4->5; PlaylistCoverStore 8->9; CanvasRepository 13->14; HIGHLIGHT_VIDEO_ID 1->1;
build-linux.yml 3->4; build-macos.yml 3->4; windows-exe.yml 6->7; tvos.yml 3->4.
All key files exist: EntranceOverlay.kt, YoutubeHighlightCanvas.kt, BitChordLiveWallpaperService.kt, LockPrefs.kt,
LanSyncAndroid.kt, entrance_portrait.mp4, desktop workflows, tvos.yml, desktopApp/build.gradle.kts, desktopUi/build.gradle.kts.

Deleted files vs origin/Devlopment: 280 = 278 web/* + docs/web-app-build-prompt.md + .github/workflows/web.yml.
Reasons: upstream deleted web/ (moved to TeamBitChord/BitChord-PC) and web.yml; fork never touched web/ or the docs file;
web.yml fork trigger change dropped with the web app deletion. No other deletions.

Both-side changed files: 63. Removed lines reviewed:
- PlaybackService: removed old duplicate `offlineMatches`/`searchAll()` Pair and `searchResults`/`searchBrowseResults` caches -> replaced by upstream ranked pipeline (`searchRanked`, `searchItems`, `storeSearchResults(query, List<SearchResult>)`, `voiceSongs`, upstream offlineMatches superset), which keeps fork behavior. Kept CollectionLocks guards, VoicePlayback branch, LiveWallpaperBridge, HIGHLIGHT_VIDEO_ID, MAX_OFFLINE_VOICE_RESULTS, ROOT_CHILDREN.
- AndroidAppUiHost.kt / DetailScreen.kt removed canvas lines were upstream refinements adding `disableArtistVideo` guards; fork animatedCanvas/canvasEnabled/CanvasArtwork remain.
- `values/strings.xml` removed lines were upstream string updates (e.g. Local music, Automix wording); fork strings (lock, backup, LAN sync, Diwali, custom logo/cover) remain.
- AppSettings removed lines were comment rewording only.
- No fork feature line removed by conflict resolution.
- `git grep -n -E '^(<<<<<<< |>>>>>>> )'` -> nothing. `git ls-files -u` -> empty. `git merge upstream/v1.11.1` -> Already up to date.

### 5b. Post-merge build/test pre-fix (localization)

- `values/strings.xml` had duplicate `persian` (translatable=false autonym + "Persian"). Removed the non-autonym entry; kept `R.string.persian` autonym so LocalizationTest still resolves it.
- LocaleStringsTest requires every locale catalogue to contain every translatable base key. Added 8,928 missing English fallback `<string>` entries from values/strings.xml to 75 locale files (covers 1,476 translatable strings + 29 plurals); all app locale XML valid, 0 duplicate keys, full key parity.
- No Android/desktop/web code changed.

### 5c. Post-merge compile fix (desktop Top Picks)

- `desktopApp/src/main/kotlin/com/music/bitchord/desktop/DesktopApp.kt`: upstream changed `TopPicks.build` to return `TopPicks.Build` (with `.picks`) instead of `List<TopPick>`. Updated the fork-only desktop call to `TopPicks.build(shelves, TopPicks.LocalTaste()).picks`.

### 6-7. Toolchains and builds

Toolchains found/used in Ubuntu proot (official sources or preexisting in container; no repo files):
- Go 1.27.0 auto-downloaded by Go 1.22.12 toolchain (go.mod requires 1.27.0), /root/go toolchain cache.
- Temurin JDK 21.0.13.1+2 aarch64 downloaded 196 MB from api.adoptium.net to /tmp/jdk21 (a copy also exists at /tmp/tools/jdk21 from the earlier Ubuntu setup).
- Android SDK already present at /tmp/tools/sdk from the earlier Ubuntu setup: platforms android-36/android-37/android-37.0, build-tools 35.0.0/37.0.0, NDK 27.0.12077973/27.3.13750724, cmake 3.22.1, platform-tools; aapt2 wrapper /tmp/tools/aapt2-bin/aapt2 (x86_64 via qemu).
- Gradle 8.11.1 cache and dependencies already present at /tmp/gradle-home (3.3 GB).
- Node v22.22.1/npm/corepack preexisting; web/ removed by upstream so no pnpm/web build applies.
- No system packages installed initially; no root changes outside the proot filesystem. The only user-authorized download >0 was JDK 21 (196 MB, under 2 GB).
- Later installed `libva2 libva-drm2 libdrm2` in the Ubuntu container, needed by the desktop FFmpeg (JavaCPP) native library: without them `libjniavutil.so` failed to load (`libva-drm.so.2`, `libva.so.2`, `libdrm.so.2` not found).

### 8. Build and test results

Gradle (Ubuntu proot, JDK 21, Android SDK, GRADLE_USER_HOME=/tmp/gradle-home):
- `:shared:jvmTest` -> PASS (452 tests, 0 failures).
- `:sharedUi:testDebugUnitTest` -> NO-SOURCE (no unit tests).
- `:app:testDevDebugUnitTest` -> PASS (1811 tests, 0 failures, 1 skipped).
- `:desktopUi:jvmTest` -> PASS (49 tests, 0 failures).
- `:desktopApp:test` -> PASS after the 5c fix and installing libva2/libva-drm2/libdrm2 (368 tests, 0 failures).
- `:desktopApp:compileKotlin` -> PASS.
- `:app:compileDevDebugKotlin` -> PASS.
- `:app:assembleDevDebug` -> FAIL at `:app:configureCMakeDebug[arm64-v8a]`: the Android NDK r27.3 toolchain is linux-x86_64 only and its `clang` cannot run in this arm64 proot environment (not merge-caused; no NDK wrapper is set up). Kotlin/resource compile stages before the native configure pass.

Backend (Ubuntu proot, working dir backend, Go 1.27.0):
- `go build ./...` with default cgo -> FAIL: `net/cgo_resnew.go:20: cannot use C.socklen_t(len(b)) ... as C.size_t` (Go 1.27 + container C headers; environment issue, not merge-caused). The same failure reproduces on any branch with cgo.
- `CGO_ENABLED=0 go build ./...` -> PASS (exit 0).
- `CGO_ENABLED=0 go vet ./...` -> PASS (exit 0).
- `CGO_ENABLED=0 go test ./...` -> PASS: backend, codes, config, hub, party, presence, protocol ok; clock no test files.

Desktop CI workflow static verification (fork workflows unchanged):
- build-linux.yml matrix: runner ubuntu-latest arch x64; runner ubuntu-24.04-arm arch arm64. Tasks used exist: :shared:jvmTest, :desktopUi:jvmTest, :desktopApp:test, :desktopApp:windowsNatives, :desktopApp:packageAppImage, :desktopApp:packageDeb, :desktopApp:packageLinuxRunInstaller (Compose packageDeb/Rpm from nativeDistributions targetFormats + custom tasks registered in desktopApp/build.gradle.kts). Scripts appimage.sh, linux/build-run-installer.sh, packaging/linux/install.sh exist.
- build-macos.yml matrix: runner macos-15 arch arm64; runner macos-15-intel arch x64. Tasks: windowsNatives, tests, packageDmg (Compose), packageMacInstaller (custom). Packaging scripts and entitlements.plist exist.
- windows-exe.yml matrix: runner windows-2025 arch x64; runner windows-11-arm arch arm64. Tasks: windowsNatives, tests, createDistributable, packageExe, packageMsi, windowsPortable (custom); installer.iss exists.
- release.yml jobs unchanged: test (ubuntu-24.04), windows (matrix x64 + arm64), macos (matrix arm64 + x64), linux, android, publish. No incoming desktop or web jobs were added; incoming .github/workflows/desktop.yml was removed.
