package com.music.bitchord.ui.player

import com.music.bitchord.wear.WearBridge
import com.music.bitchord.connect.LanConnect
import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.music.bitchord.ui.theme.SFProDisplay
import com.music.bitchord.ui.theme.Vazirmatn
import java.io.File
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.listentogether.ListenTogether
import com.music.bitchord.data.lyrics.LyricLine
import com.music.bitchord.data.lyrics.LyricsTranslation
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.LastPlayerScreen
import com.music.bitchord.playback.MusicOnlyPlayback
import com.music.bitchord.playback.AudioCache
import com.music.bitchord.playback.AudioOutputStatus
import com.music.bitchord.playback.smart.AutomixAnalysisSource
import com.music.bitchord.playback.smart.VersionAudioAligner
import com.music.bitchord.playback.AudioRouting
import com.music.bitchord.playback.AutoMixVisualFeed
import com.music.bitchord.playback.audio.bitperfect.BitPerfectOutput
import com.music.bitchord.playback.audio.bitperfect.DacVolume
import com.music.bitchord.playback.cast.CastController
import com.music.bitchord.ui.components.backdrop.backdrops.SnapshotBackdrop
import com.music.bitchord.ui.components.backdrop.backdrops.rememberSnapshotBackdrop
import com.music.bitchord.ui.components.backdrop.backdrops.snapshotBackdropSource
import com.music.bitchord.ui.components.isGlassSupported
import com.music.bitchord.ui.components.menuBackdropFrost
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.Locale
import kotlin.math.roundToInt

private fun queryFontDisplayName(context: Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

/**
 * The phone's answers to [PlayerHost]: AppSettings, the Media3 Canvas decoder,
 * AudioRouting and the music stream's volume, the party, and the lyric
 * translation endpoint — each exactly what the player read directly before it
 * moved into the shared module.
 */
class AndroidPlayerHost(context: Context) : PlayerHost {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())

    override val autoMixVisualState get() = AutoMixVisualFeed.state

    override fun onAutoMixScrubIntent() = AutoMixVisualFeed.cancel()

    @Composable
    override fun autoMixIncomingReveal(
        eased: () -> Float,
        reducedMotion: () -> Boolean,
        generation: Long,
        blur: Boolean,
    ): Modifier = androidAutoMixIncomingReveal(eased, reducedMotion, generation, blur)

    override val supportsAutoMixCanvas: Boolean get() = true


    override val settings: PlayerSettingsSource = object : PlayerSettingsSource {
        override val animatedCanvas get() = AppSettings.animatedCanvas
        override val disableArtistVideo get() = AppSettings.disableArtistVideo
        override val audioQualityCellular get() = AppSettings.audioQualityCellular
        override val audioQualityWifi get() = AppSettings.audioQualityWifi
        override val canvasOverCellular get() = AppSettings.canvasOverCellular
        override val canvasEnabled get() = AppSettings.canvasEnabled
        override val fullBleedArtwork get() = AppSettings.fullBleedArtwork
        override val portraitCoverArt get() = AppSettings.portraitCoverArt
        override val showTotalDuration get() = AppSettings.showTotalDuration
        override val hideSongStatus get() = AppSettings.hideSongStatus
        override val hideLyricsPreview get() = AppSettings.hideLyricsPreview
        override val showQueueHistory get() = AppSettings.showQueueHistory
        override val hideVolumeBar get() = AppSettings.hideVolumeBar
        override val hidePlayerHandle get() = AppSettings.hidePlayerHandle
        override val hideStatusBar get() = AppSettings.hideStatusBarInPlayer
        override val lastPlayerScreen get() = AppSettings.lastPlayerScreen
        override val playerTheme get() = AppSettings.playerTheme
        override val lyricsBlur get() = AppSettings.lyricsBlur
        override val lyricsOffsetMs get() = AppSettings.lyricsOffsetMs
        override val lyricsSourceOrder get() = AppSettings.lyricsSourceOrder
        override val meteredConnection get() = AppSettings.meteredConnection
        override val streamCeilingOverride get() = AppSettings.streamCeilingOverride
        override val preferUsbDac get() = AppSettings.preferUsbDac
        override val disableSpotifyCanvas get() = AppSettings.disableSpotifyCanvas
        override val prioritizeSpotifyCanvas get() = AppSettings.effectivePrioritizeSpotifyCanvas
        override val reduceAnimation get() = AppSettings.reduceAnimation
        override val musicVideoFill get() = MusicVideoEngine.videoFill
        override fun setMusicVideoFill(value: Boolean) = MusicVideoEngine.setVideoFill(value)
        override val videoLyricOffsets get() = AppSettings.videoLyricOffsets
        override val videoLyricStyle get() = AppSettings.videoLyricStyle
        override val importedLyricsFonts get() = AppSettings.importedLyricsFonts
        override fun setVideoLyricOffsetMs(key: String, value: Int) =
            AppSettings.setVideoLyricOffsetMs(key, value)
        override fun setVideoLyricStyle(style: VideoLyricStyle) =
            AppSettings.setVideoLyricStyle(style)

        @Composable
        override fun rememberLyricsFontFamily(fontId: String, weight: FontWeight): FontFamily? {
            val imported by AppSettings.importedLyricsFonts.collectAsStateWithLifecycle()
            return remember(fontId, weight, imported) {
                when {
                    fontId == VideoLyricFonts.SF_PRO -> SFProDisplay
                    fontId == VideoLyricFonts.VAZIRMATN -> Vazirmatn
                    fontId.startsWith(VideoLyricFonts.IMPORTED_PREFIX) -> {
                        val option = imported.firstOrNull { it.id == fontId }
                        val file = option?.path?.let(::File)
                        if (file != null && file.isFile) {
                            FontFamily(Font(file = file, weight = weight))
                        } else {
                            null
                        }
                    }
                    else -> null
                }
            }
        }

        @Composable
        override fun rememberLyricsFontImport(onImported: (LyricsFontOption) -> Unit): () -> Unit {
            val context = LocalContext.current
            val current = rememberUpdatedState(onImported)
            val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                val name = queryFontDisplayName(context, uri) ?: "font.ttf"
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext != "ttf" && ext != "otf") return@rememberLauncherForActivityResult
                runCatching {
                    val dir = File(context.filesDir, "lyrics_fonts").apply { mkdirs() }
                    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "font.$ext" }
                    val dest = File(dir, safe)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    val option = LyricsFontOption(
                        id = VideoLyricFonts.importedId(dest.absolutePath),
                        name = name,
                        path = dest.absolutePath,
                    )
                    AppSettings.addImportedLyricsFont(option)
                    current.value(option)
                }
            }
            return remember(launcher) { { launcher.launch(arrayOf("*/*")) } }
        }
        override val liveMediaCoverEnabled get() = AppSettings.liveMediaCoverEnabled
        override val animatedLiveCoverEnabled get() = AppSettings.animatedLiveCoverEnabled
        override val liveCoverLyricsEnabled get() = AppSettings.liveCoverLyricsEnabled
        override val reduceDynamicBlur get() = AppSettings.reduceDynamicBlur
        override val disableBlendEffects get() = AppSettings.disableBlendEffects
        override val showNerdStats get() = AppSettings.showNerdStats
        override val showBestPart get() = AppSettings.showBestPart
        override val showListenTogetherButton get() = AppSettings.showListenTogetherButton
        override val smartAnalysis get() = AppSettings.smartAnalysis
        override val automixDetail get() = AppSettings.automixDetail
        override val automixCooling get() = AppSettings.automixCooling
        override val smartFadeEnabled get() = AppSettings.smartFadeEnabled
        override val autoMixArtwork get() = AppSettings.autoMixArtwork
        override val smartMixInProgress get() = AppSettings.smartMixInProgress
        override val smartMixBlend get() = AppSettings.smartMixBlend
        override val smartMixView get() = AppSettings.smartMixView
        override val smartMixProgress get() = AppSettings.smartMixProgress
        override val smartMixPreview get() = AppSettings.smartMixPreview
        override val smartTransitionWindow get() = AppSettings.smartTransitionWindow
        // The countdown is not conditional on Spotify: it governs whichever
        // Canvas is presenting, Spotify's or BitChord's own.
        override val spotifyCanvasAutoHide get() = AppSettings.spotifyCanvasAutoHide
        override val syncedLyrics get() = AppSettings.syncedLyrics
        override val translationLanguage get() = AppSettings.translationLanguage
        override val versionAlignmentInProgress get() = AppSettings.versionAlignmentInProgress

        override fun setLastPlayerScreen(value: LastPlayerScreen) = AppSettings.setLastPlayerScreen(value)
        override fun setLyricsOffsetMs(value: Int) = AppSettings.setLyricsOffsetMs(value)
        override val karaokeFeature get() = AppSettings.karaokeFeature
        override val karaokeEnabled get() = AppSettings.karaokeEnabled
        override val karaokeMix get() = AppSettings.karaokeMix
        override val karaokeStatus get() = AppSettings.karaokeStatus
        override val karaokeUnsupported get() = com.music.bitchord.playback.karaoke.KaraokeDevice.unsupported
        override val karaokeVocalsOnly get() = com.music.bitchord.playback.karaoke.KaraokeDevice.vocalsOnly
        override fun setKaraokeEnabled(on: Boolean) {
            // A phone that can't run it never switches it on; the button says why instead.
            AppSettings.karaokeEnabled.value = on && AppSettings.karaokeFeature.value &&
                !com.music.bitchord.playback.karaoke.KaraokeDevice.unsupported.value
        }
        override fun setKaraokeLevel(stem: com.music.bitchord.ui.player.KaraokeStem, value: Float) =
            AppSettings.setKaraokeLevel(stem, value)
        override fun setMixViewOpen(open: Boolean) {
            AppSettings.mixViewOpen.value = open
        }
    }

    override fun cachedCanvas(song: Song): CanvasArtwork? = CanvasRepository.cached(song)

    override suspend fun canvasFor(song: Song): CanvasArtwork? = CanvasRepository.canvasFor(song)

    override suspend fun versionLyricAlignment(
        videoSong: Song,
        audioSong: Song,
    ): com.music.bitchord.data.model.VersionAlignment.LyricAlignment? {
        if (videoSong.videoId == audioSong.videoId) {
            return com.music.bitchord.data.model.VersionAlignment.LyricAlignment(offsetMs = 0L, confidence = 1.0)
        }
        return try {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    val sourceUri = Uri.parse(videoSong.localUri ?: AutomixAnalysisSource.opusUri(videoSong.videoId))
                    val targetUri = Uri.parse(audioSong.localUri ?: AutomixAnalysisSource.opusUri(audioSong.videoId))
                    val sourceReady = async {
                        videoSong.localUri != null || AudioCache.awaitAnalysisHead(sourceUri, 8_000L)
                    }
                    val targetReady = async {
                        audioSong.localUri != null || AudioCache.awaitAnalysisHead(targetUri, 8_000L)
                    }
                    sourceReady.await()
                    targetReady.await()
                }
            }
            withTimeoutOrNull(20_000L) {
                VersionAudioAligner.findLyricAlignment(app, videoSong, audioSong)
            }
        } catch (failure: Exception) {
            null
        }
    }

    override suspend fun versionAlignmentOffsetMs(videoSong: Song, audioSong: Song): Long? {
        if (videoSong.videoId == audioSong.videoId) return 0L
        VersionAudioAligner.getCachedOffsetMs(videoSong.videoId, audioSong.videoId)?.let { return it }
        return try {
            withContext(Dispatchers.IO) {
                coroutineScope {
                    val sourceUri = Uri.parse(videoSong.localUri ?: AutomixAnalysisSource.opusUri(videoSong.videoId))
                    val targetUri = Uri.parse(audioSong.localUri ?: AutomixAnalysisSource.opusUri(audioSong.videoId))
                    val sourceHead = async {
                        videoSong.localUri != null || AudioCache.awaitAnalysisHead(sourceUri, 8_000L)
                    }
                    val targetHead = async {
                        audioSong.localUri != null || AudioCache.awaitAnalysisHead(targetUri, 8_000L)
                    }
                    sourceHead.await()
                    targetHead.await()
                }
            }
            withTimeoutOrNull(15_000L) {
                VersionAudioAligner.findOffsetMs(app, videoSong, audioSong)
            }
        } catch (failure: Exception) {
            null
        }
    }

    override val canvasRevision: StateFlow<Int> get() = CanvasRepository.canvasRevision

    override suspend fun bestPartMs(song: Song): Long? =
        com.music.bitchord.ui.replay.year.BestParts.startFor(app, song)
            .takeIf { it.source != com.music.bitchord.ui.replay.year.BestPartStart.Source.FALLBACK }
            ?.startMs

    @Composable
    override fun CanvasVideo(spec: CanvasVideoSpec, modifier: Modifier) = AndroidCanvasVideo(spec, modifier)

    override val musicVideoSupported: Boolean get() = true

    @Composable
    override fun MusicVideo(videoId: String, fit: Boolean, onRenderedChanged: (Boolean) -> Unit, modifier: Modifier) =
        AndroidMusicVideo(videoId, fit, onRenderedChanged, modifier)

    override fun showsMusicVideoPicture(videoId: String): Boolean = MusicOnlyPlayback.showsPicture(videoId)

    override val musicVideoAspect: StateFlow<Float> get() = MusicVideoEngine.aspect

    override val musicVideoUnavailable: StateFlow<Boolean> get() = MusicVideoEngine.unavailable

    override fun retryMusicVideo() = MusicVideoEngine.retry()

    override val musicVideoQuality: StateFlow<MusicVideoQualityUi> get() = MusicVideoEngine.quality

    override fun setMusicVideoQuality(height: Int?) = MusicVideoEngine.setQuality(height)

    @Composable
    override fun rememberRemoteArtworkUrl(song: Song?): String? =
        com.music.bitchord.ui.components.rememberRemoteArtworkUrl(song)

    // Lazy, all three: the player is not the first thing the process does, and
    // none of these objects should be woken for a launch that never opens it.
    override val volume: SystemVolume by lazy { CastAwareVolume(MusicStreamVolume(app), scope) }

    @Composable
    override fun rememberAudioOutputs(): List<AudioOutputDevice> {
        val outputs = rememberAndroidAudioOutputs()
        val cast by CastController.state.collectAsStateWithLifecycle()
        val watch by WearBridge.watchOutput.collectAsStateWithLifecycle()
        val pc by LanConnect.speakerPeer.collectAsStateWithLifecycle()
        // While a receiver is the speaker no output of this phone is the one
        // playing, so none of them is lit; the Cast, watch or PC row is.
        return if (cast.casting || watch.active || pc != null) outputs.map { it.copy(isActive = false) } else outputs
    }

    @Composable
    override fun rememberOutputPicker(onOpen: () -> Unit): () -> Unit = rememberAndroidOutputPicker(onOpen)

    override fun selectAudioOutput(id: Int?) {
        // Picking an output of this phone is picking this phone: the receiver
        // is let go of, and the music carries on here if it was playing.
        if (CastController.state.value.casting) CastController.disconnect(resumeHere = true)
        AudioRouting.select(id)
        WearBridge.leaveWatchOutput()
        LanConnect.leavePeer(resumeHere = true)
    }

    override val connectOutputs: StateFlow<List<ConnectOutputUi>> by lazy {
        combine(LanConnect.peers, LanConnect.speakerPeer) { peers, speaker ->
            peers.map { peer ->
                ConnectOutputUi(
                    id = peer.id,
                    name = peer.name,
                    form = peer.form,
                    active = peer.id == speaker,
                    playing = peer.state?.takeIf { it.active && it.playing && peer.id != speaker }?.track?.title,
                )
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    override fun selectConnectOutput(id: String) = LanConnect.selectPeer(id)

    override val watchOutput: StateFlow<WatchOutputUi> by lazy {
        WearBridge.watchOutput
            .map { WatchOutputUi(available = it.available, name = it.name, active = it.active) }
            .stateIn(scope, SharingStarted.Eagerly, WatchOutputUi())
    }

    override fun refreshWatchOutput() = WearBridge.refreshWatchOutput(app)

    override fun selectWatchOutput() {
        // One speaker at a time: a receiver lets go first, quietly, and the
        // watch picks the queue up from where the phone's player is.
        if (CastController.state.value.casting) CastController.disconnect(resumeHere = false)
        LanConnect.leavePeer(resumeHere = false)
        WearBridge.selectWatchOutput()
    }

    override val outputFormat: StateFlow<OutputFormatUi> by lazy {
        combine(AudioOutputStatus.current, BitPerfectOutput.status) { status, bitPerfect ->
            status.toOutputFormat(bitPerfect)
        }.stateIn(
            scope,
            SharingStarted.Eagerly,
            AudioOutputStatus.current.value.toOutputFormat(BitPerfectOutput.status.value),
        )
    }

    override val party: StateFlow<PartyUi> by lazy {
        ListenTogether.state
            .map { it.toPartyUi() }
            .stateIn(scope, SharingStarted.Eagerly, ListenTogether.state.value.toPartyUi())
    }

    override suspend fun translateLyrics(
        trackId: String,
        lines: List<LyricLine>,
        targetLanguageTag: String,
    ): LyricsTranslationResult =
        when (val result = LyricsTranslation.translate(trackId, lines, targetLanguageTag)) {
            is LyricsTranslation.Result.Translated -> LyricsTranslationResult.Translated(result.lines)
            is LyricsTranslation.Result.SameLanguage -> LyricsTranslationResult.SameLanguage(result.language)
            LyricsTranslation.Result.Unavailable -> LyricsTranslationResult.Unavailable
        }

    override suspend fun romanizeLyrics(
        trackId: String,
        lines: List<LyricLine>,
        targetLanguageTag: String,
    ): LyricsRomanizationResult =
        when (val result = LyricsTranslation.romanize(trackId, lines, targetLanguageTag)) {
            is LyricsTranslation.RomanizationResult.Romanized -> LyricsRomanizationResult.Romanized(result.lines)
            LyricsTranslation.RomanizationResult.AlreadyRomanized -> LyricsRomanizationResult.AlreadyRomanized
            LyricsTranslation.RomanizationResult.Unavailable -> LyricsRomanizationResult.Unavailable
        }

    override fun showMessage(message: String) {
        main.post { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
    }

    override suspend fun podcastSummary(song: Song): com.music.bitchord.data.podcast.PodcastSummary? {
        val id = song.videoId.removePrefix("podcast:")
        val episode = com.music.bitchord.data.PodcastStore.episode(id) ?: return null
        val transcript = withContext(Dispatchers.IO) {
            com.music.bitchord.data.PodcastRepository.fetchTranscript(episode)
        }
        val audioTranscript = if (transcript.isNullOrBlank()) {
            com.music.bitchord.data.PodcastTranscription.transcribe(app, episode)
        } else {
            null
        }
        val source = com.music.bitchord.data.podcast.PodcastSummarySources.select(
            saved = null,
            publisherTranscript = transcript,
            audioTranscript = audioTranscript,
            showNotes = episode.description,
            deviceSlow = true,
        ) ?: return null
        val text = when (source) {
            com.music.bitchord.data.podcast.PodcastSummarySource.PublisherTranscript -> transcript
            com.music.bitchord.data.podcast.PodcastSummarySource.AudioTranscription -> audioTranscript
            com.music.bitchord.data.podcast.PodcastSummarySource.ShowNotes -> episode.description
            else -> null
        } ?: return null
        return com.music.bitchord.data.podcast.SentencePickerSummarizer.summarize(text, source)
    }

    private fun speechModelUi(): PodcastSpeechModelUi =
        when (val state = com.music.bitchord.data.PodcastTranscription.state.value) {
            is com.music.bitchord.data.PodcastTranscription.State.Missing -> PodcastSpeechModelUi()
            is com.music.bitchord.data.PodcastTranscription.State.Downloading ->
                PodcastSpeechModelUi(downloading = true, fraction = state.fraction)
            is com.music.bitchord.data.PodcastTranscription.State.Ready -> PodcastSpeechModelUi(ready = true)
            is com.music.bitchord.data.PodcastTranscription.State.Transcribing ->
                PodcastSpeechModelUi(ready = true, transcribing = true)
            is com.music.bitchord.data.PodcastTranscription.State.Failed ->
                PodcastSpeechModelUi(failed = state.message)
        }

    override val podcastSpeechModel: StateFlow<PodcastSpeechModelUi> by lazy {
        com.music.bitchord.data.PodcastTranscription.state
            .map { state ->
                when (state) {
                    is com.music.bitchord.data.PodcastTranscription.State.Missing -> PodcastSpeechModelUi()
                    is com.music.bitchord.data.PodcastTranscription.State.Downloading ->
                        PodcastSpeechModelUi(downloading = true, fraction = state.fraction)
                    is com.music.bitchord.data.PodcastTranscription.State.Ready -> PodcastSpeechModelUi(ready = true)
                    is com.music.bitchord.data.PodcastTranscription.State.Transcribing ->
                        PodcastSpeechModelUi(ready = true, transcribing = true)
                    is com.music.bitchord.data.PodcastTranscription.State.Failed ->
                        PodcastSpeechModelUi(failed = state.message)
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, speechModelUi())
    }

    override fun downloadPodcastSpeechModel() {
        com.music.bitchord.data.PodcastTranscription.download()
    }

    private val podcastSummaryCache = com.music.bitchord.data.podcast.PodcastSummaryCache()

    override suspend fun translatePodcastSummary(
        summary: com.music.bitchord.data.podcast.PodcastSummary,
        targetLanguage: String,
    ): com.music.bitchord.data.podcast.PodcastSummaryTranslationResult =
        com.music.bitchord.data.podcast.PodcastSummaryTranslation.translate(
            original = summary,
            targetLanguage = targetLanguage,
            cache = podcastSummaryCache,
            online = true,
            providerOnline = true,
        ) { text, language ->
            when (val result = LyricsTranslation.translate(
                "podcast-summary:${summary.source.name}:${summary.overview.hashCode()}",
                listOf(LyricLine(0L, text)),
                language,
            )) {
                is LyricsTranslation.Result.Translated ->
                    Result.success(result.lines.firstOrNull()?.text ?: text)
                is LyricsTranslation.Result.SameLanguage -> Result.success(text)
                LyricsTranslation.Result.Unavailable ->
                    Result.failure(IllegalStateException("translation unavailable"))
            }
        }

    override suspend fun exportPodcastSummaryPdf(
        song: Song,
        summary: com.music.bitchord.data.podcast.PodcastSummary,
        language: String,
    ): String? = withContext(Dispatchers.IO) {
        val id = song.videoId.removePrefix("podcast:")
        val episode = com.music.bitchord.data.PodcastStore.episode(id)
        val export = if (episode != null) {
            com.music.bitchord.data.podcast.PodcastSummaryDocuments.export(
                episode, summary, language, summary.source, complete = true,
            )
        } else {
            com.music.bitchord.data.podcast.PodcastSummaryExport(
                title = song.title,
                show = song.artist,
                date = null,
                artworkUrl = song.thumbnailUrl,
                summary = summary,
                source = summary.source,
                episodeLink = song.videoId,
                language = language,
                partial = summary.partial,
            )
        }
        val dir = File(
            app.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: app.filesDir,
            "podcast_summaries",
        ).apply { mkdirs() }
        val file = File(dir, com.music.bitchord.data.podcast.PodcastSummaryDocuments.fileName(export.title, export.language))
        val doc = android.graphics.pdf.PdfDocument()
        try {
            val body = android.graphics.Paint().apply {
                textSize = 11f
                isAntiAlias = true
                color = android.graphics.Color.BLACK
            }
            val titlePaint = android.graphics.Paint(body).apply {
                textSize = 18f
                isFakeBoldText = true
            }
            val headingPaint = android.graphics.Paint(body).apply {
                textSize = 13f
                isFakeBoldText = true
            }
            val lines = mutableListOf<Pair<String, android.graphics.Paint>>()
            fun addWrapped(text: String, paint: android.graphics.Paint) {
                for (paragraph in text.split('\n')) {
                    var line = ""
                    for (word in paragraph.split(' ')) {
                        val test = if (line.isEmpty()) word else "$line $word"
                        if (paint.measureText(test) > 515f && line.isNotEmpty()) {
                            lines += line to paint
                            line = word
                        } else {
                            line = test
                        }
                    }
                    if (line.isNotEmpty()) lines += line to paint
                }
            }
            addWrapped(export.title, titlePaint)
            addWrapped(export.show, body)
            addWrapped(export.summary.source.label + " • " + export.language, body)
            lines += "" to body
            addWrapped(export.summary.overview, body)
            if (export.summary.keyPoints.isNotEmpty()) {
                lines += "" to body
                addWrapped("Key points", headingPaint)
                export.summary.keyPoints.forEach { addWrapped("• $it", body) }
            }
            export.summary.sections.forEach { section ->
                lines += "" to body
                addWrapped(section.heading, headingPaint)
                addWrapped(section.text, body)
            }
            var pageNumber = 1
            var page = doc.startPage(
                android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, pageNumber).create(),
            )
            var y = 50f
            for ((line, paint) in lines) {
                val step = paint.textSize + 5f
                if (y + step > 800f) {
                    doc.finishPage(page)
                    pageNumber++
                    page = doc.startPage(
                        android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, pageNumber).create(),
                    )
                    y = 50f
                }
                page.canvas.drawText(line, 40f, y, paint)
                y += step
            }
            doc.finishPage(page)
            file.outputStream().use { doc.writeTo(it) }
            file.absolutePath
        } catch (_: Exception) {
            null
        } finally {
            doc.close()
        }
    }

    override val castState: StateFlow<CastUi> by lazy {
        CastController.ensureStarted(app)
        CastController.state
            .map { CastUi(supported = it.supported, connectedName = it.connectedName, connecting = it.connecting) }
            .stateIn(scope, SharingStarted.Eagerly, CastUi())
    }

    @Composable
    override fun CastDialog(hazeState: HazeState, onDismiss: () -> Unit) =
        com.music.bitchord.ui.components.CastDialog(hazeState = hazeState, onDismiss = onDismiss)

    @Composable
    override fun AudioPipelineDialog(hazeState: HazeState, isPlaying: Boolean, onDismiss: () -> Unit) =
        com.music.bitchord.ui.components.AudioPipelineDialog(
            hazeState = hazeState,
            onDismiss = onDismiss,
            isPlaying = isPlaying,
        )

    // The ⋯ menu's own material: a still of the player, blurred under each
    // panel exactly as [menuBackdropFrost] blurs it under the menu. Below
    // Android 12 there is no RenderEffect to blur it with.
    @Composable
    override fun rememberPlayerFrost(): PlayerFrost? {
        if (!isGlassSupported()) return null
        val backdrop = rememberSnapshotBackdrop()
        return remember(backdrop) { BackdropPlayerFrost(backdrop) }
    }

    // The phone is the platform that can turn picked lyrics into a picture: a
    // bitmap, a canvas, the gallery and the chooser are all Android's here. The
    // desktop has no answer to it, so it never sees the pick mode at all.
    override val lyricsShareAvailable: Boolean get() = true

    @Composable
    override fun LyricsShareSheet(
        hazeState: HazeState,
        request: LyricsShareRequest,
        onDismiss: () -> Unit,
    ) = AndroidLyricsShareSheet(hazeState = hazeState, request = request, onDismiss = onDismiss)
}

/**
 * The output's format line, and whether the track is reaching the DAC
 * bit-perfect. On the exclusive output the format is the one written to
 * the DAC, not the ordinary AudioTrack's, which is idle meanwhile.
 */
private fun AudioOutputStatus.Snapshot.toOutputFormat(bitPerfect: BitPerfectOutput.Status): OutputFormatUi {
    val encoding = if (bitPerfect.active) "${bitPerfect.outputBits}-bit PCM" else AudioOutputStatus.encodingLabel(this)
    val rate = (if (bitPerfect.active) bitPerfect.sampleRateHz else actualSampleRateHz)?.takeIf { it > 0 }
    val format = if (rate == null) {
        encoding
    } else {
        "$encoding · ${"%.1f".format(Locale.ROOT, rate / 1000f).removeSuffix(".0")} kHz"
    }
    val dacLimited = bitPerfect.active && bitPerfect.dacLimited
    return OutputFormatUi(
        summary = if (dacLimited) "$format · DAC max" else format,
        bitPerfect = bitPerfect.active && bitPerfect.exact,
        dacLimited = dacLimited,
    )
}

private fun ListenTogether.State.toPartyUi() = PartyUi(
    inParty = inParty,
    controlsLocked = controlsLocked,
    members = members,
    you = you,
    code = code,
)

/**
 * The volume bar's level: the receiver's while the music is on one, the DAC's
 * own while direct USB output drives it, the music stream's otherwise. The two are different numbers on different devices, and
 * the bar must never show one while moving the other.
 */
private class CastAwareVolume(
    private val system: SystemVolume,
    scope: CoroutineScope,
) : SystemVolume {
    override val level: StateFlow<Float> = combine(
        system.level,
        CastController.volume,
        CastController.state.map { it.casting },
        WearBridge.watchOutput,
        DacVolume.level,
        LanConnect.speakerVolume,
    ) { values ->
        val phone = values[0] as Float
        val receiver = values[1] as Float
        val casting = values[2] as Boolean
        val watch = values[3] as com.music.bitchord.wear.WatchOutputState
        val dac = values[4] as Float?
        val pc = values[5] as Float?
        when {
            casting -> receiver
            pc != null -> pc
            watch.active -> watch.volume
            // Direct USB: the music stream no longer reaches the DAC, so its
            // own hardware volume is the only one that means anything.
            dac != null -> dac
            else -> phone
        }
    }
        .stateIn(scope, SharingStarted.Eagerly, system.level.value)

    override fun set(level: Float) {
        when {
            CastController.state.value.casting -> CastController.setVolume(level)
            LanConnect.speakerPeer.value != null -> LanConnect.setPeerVolume(level)
            WearBridge.watchOutput.value.active -> WearBridge.setWatchVolume(level)
            DacVolume.level.value != null -> DacVolume.set(level)
            else -> system.set(level)
        }
    }

    override fun refresh() = system.refresh()
}

/**
 * The music stream's volume. Hardware keys and the system panel change it
 * behind the app's back, so Settings is watched and the level follows.
 */
private class MusicStreamVolume(private val context: Context) : SystemVolume {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val _level = MutableStateFlow(read())
    override val level: StateFlow<Float> = _level.asStateFlow()

    init {
        context.contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refresh()
            },
        )
    }

    private fun max(): Int = manager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15

    private fun read(): Float =
        (manager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toFloat() / max()

    override fun set(level: Float) {
        manager?.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max()).roundToInt(), 0)
    }

    override fun refresh() {
        _level.value = read()
    }
}

private class BackdropPlayerFrost(private val backdrop: SnapshotBackdrop) : PlayerFrost {
    @Composable
    override fun Modifier.frostSource(): Modifier = snapshotBackdropSource(backdrop)

    override fun capture() = backdrop.capture()

    override fun release() = backdrop.release()

    override fun Modifier.frostPanel(shape: Shape, fill: Color): Modifier = menuBackdropFrost(backdrop, shape, fill)
}
