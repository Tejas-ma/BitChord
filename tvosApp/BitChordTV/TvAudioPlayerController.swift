import AVFoundation
import Foundation
import MediaPlayer
import Shared

/// One thing that can be played, in the terms the player needs.
///
/// Deliberately a Swift struct rather than a Kotlin `TvItem`: the player must
/// also play from a deep link, where only an id is known, and the Kotlin class
/// has no empty constructor for that case.
struct Playable: Equatable {
    let id: String
    let title: String
    let subtitle: String
    let artworkUrl: String?
    let kind: String

    init(id: String, title: String, subtitle: String, artworkUrl: String?, kind: String) {
        self.id = id
        self.title = title
        self.subtitle = subtitle
        self.artworkUrl = artworkUrl
        self.kind = kind
    }

    init(_ item: TvItem) {
        self.init(
            id: item.id,
            title: item.title,
            subtitle: item.subtitle,
            artworkUrl: item.artworkUrl,
            kind: item.type.name.lowercased()
        )
    }
}

/// One line of synced lyrics.
struct NowPlayingLine: Identifiable, Equatable {
    let id = UUID()
    let time: Double
    let text: String

    /// Parses LRC (`[mm:ss.xx] words`) into timed lines, ignoring the metadata
    /// tags and anything without a timestamp.
    static func parse(_ lrc: String) -> [NowPlayingLine] {
        var lines: [NowPlayingLine] = []
        for raw in lrc.split(separator: "\n") {
            let line = raw.trimmingCharacters(in: .whitespaces)
            guard line.hasPrefix("["), let close = line.firstIndex(of: "]") else { continue }
            let stamp = line[line.index(after: line.startIndex)..<close]
            let text = line[line.index(after: close)...].trimmingCharacters(in: .whitespaces)
            guard !text.isEmpty, let seconds = seconds(from: String(stamp)) else { continue }
            lines.append(NowPlayingLine(time: seconds, text: text))
        }
        return lines.sorted { $0.time < $1.time }
    }

    static func plain(_ text: String) -> [NowPlayingLine] {
        text.split(separator: "\n")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .map { NowPlayingLine(time: -1, text: $0) }
    }

    private static func seconds(from stamp: String) -> Double? {
        let parts = stamp.split(separator: ":")
        guard parts.count == 2, let minutes = Double(parts[0]) else { return nil }
        let tail = parts[1].split(separator: ".")
        guard let whole = Double(tail[0]) else { return nil }
        let fraction = tail.count > 1 ? (Double("0." + tail[1]) ?? 0) : 0
        return minutes * 60 + whole + fraction
    }
}

/// Plays a track's audio and keeps the system's Now Playing card in step.
///
/// Audio only: the TV app has no video surface, so the AVPlayer is fed the
/// progressive audio URL the shared client resolves. The remote's play, pause,
/// next, previous and scrub commands all route here, which is what makes the
/// Siri Remote work while the app is not on screen.
@MainActor
final class TvAudioPlayerController: ObservableObject {

    @Published private(set) var current: Playable?
    @Published private(set) var isPlaying = false
    @Published private(set) var position: Double = 0
    @Published private(set) var duration: Double = 0
    @Published private(set) var lines: [NowPlayingLine] = []
    @Published private(set) var message: String?
    @Published var isPresented = false

    /// The line being sung, for the highlight and the scroll position.
    var currentLine: NowPlayingLine? {
        let timed = lines.filter { $0.time >= 0 }
        return timed.last { $0.time <= position }
    }

    private let player = AVQueuePlayer()
    private let bridge = BitChordTvBridge()
    private var timeObserver: Any?
    private var lyricsJob: Task<Void, Never>?

    init() {
        configureAudioSession()
        configureRemoteCommands()
        timeObserver = player.addPeriodicTimeObserver(
            forInterval: CMTime(seconds: 0.5, preferredTimescale: 600),
            queue: .main
        ) { [weak self] time in
            Task { @MainActor [weak self] in
                self?.tick(time)
            }
        }
    }

    // ── Transport ───────────────────────────────────────────────────────────

    func play(_ item: Playable) async {
        current = item
        position = 0
        duration = 0
        lines = []
        message = nil
        isPresented = true
        do {
            guard let stream = try await bridge.streamUrl(videoId: item.id),
                  let url = URL(string: stream) else {
                message = "This track cannot be streamed here."
                return
            }
            player.removeAllItems()
            let asset = AVURLAsset(url: url)
            player.insert(AVPlayerItem(asset: asset), after: nil)
            player.play()
            isPlaying = true
            publishNowPlaying()
            loadLyrics(for: item)
        } catch {
            message = "Playback failed: \(error.localizedDescription)"
        }
    }

    func toggle() {
        isPlaying ? pause() : resume()
    }

    func pause() {
        player.pause()
        isPlaying = false
        publishNowPlaying()
    }

    func resume() {
        player.play()
        isPlaying = true
        publishNowPlaying()
    }

    func seek(to seconds: Double) {
        let target = CMTime(seconds: max(0, seconds), preferredTimescale: 600)
        player.seek(to: target)
        position = max(0, seconds)
        publishNowPlaying()
    }

    func skip(by seconds: Double) {
        seek(to: position + seconds)
    }

    /// The queue is one track at a time — the shelf decides what is next — so
    /// "next" is a restart rather than a queue advance. A TV listener pressing
    /// it expects to hear the song again, not silence.
    func restart() {
        seek(to: 0)
        resume()
    }

    // ── Lyrics ──────────────────────────────────────────────────────────────

    private func loadLyrics(for item: Playable) {
        lyricsJob?.cancel()
        let title = item.title
        let artist = item.subtitle
        lyricsJob = Task { @MainActor [weak self] in
            guard let self else { return }
            guard let lyrics = try? await self.bridge.lyrics(
                title: title,
                artist: artist,
                durationSeconds: nil
            ) else {
                self.lines = []
                return
            }
            if let synced = lyrics.synced, !synced.isEmpty {
                self.lines = NowPlayingLine.parse(synced)
            } else if let plain = lyrics.plain {
                self.lines = NowPlayingLine.plain(plain)
            } else {
                self.lines = []
            }
        }
    }

    // ── Now Playing / remote ────────────────────────────────────────────────

    private func tick(_ time: CMTime) {
        guard time.seconds.isFinite else { return }
        position = max(0, time.seconds)
        if let itemDuration = player.currentItem?.duration.seconds,
           itemDuration.isFinite, itemDuration > 0 {
            duration = itemDuration
        }
        publishNowPlaying()
    }

    private func configureAudioSession() {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .default)
        try? session.setActive(true)
    }

    private func publishNowPlaying() {
        guard let current else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: current.title,
            MPMediaItemPropertyArtist: current.subtitle,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: position,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? 1.0 : 0.0,
        ]
        if duration > 0 {
            info[MPMediaItemPropertyPlaybackDuration] = duration
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }

    private func configureRemoteCommands() {
        let center = MPRemoteCommandCenter.shared()

        center.playCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.resume() }
            return .success
        }
        center.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.pause() }
            return .success
        }
        center.togglePlayPauseCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.toggle() }
            return .success
        }
        center.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.restart() }
            return .success
        }
        center.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor [weak self] in self?.skip(by: -15) }
            return .success
        }
        center.changePlaybackPositionCommand.addTarget { [weak self] event in
            guard let event = event as? MPChangePlaybackPositionCommandEvent else {
                return .commandFailed
            }
            Task { @MainActor [weak self] in self?.seek(to: event.positionTime) }
            return .success
        }
    }
}
