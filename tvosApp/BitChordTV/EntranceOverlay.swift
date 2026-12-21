import AVFoundation
import SwiftUI
import UIKit

/// The entrance plays once per cold start, at the root of the app.
@MainActor
final class EntranceOnce {
    static let shared = EntranceOnce()
    private var played = false

    func claim() -> Bool {
        if played { return false }
        played = true
        return true
    }
}

/// Sits above the app in the root ZStack and owns the one entrance play.
struct EntranceLayer: View {
    @State private var show = false

    var body: some View {
        ZStack {
            if show {
                EntranceOverlayView { show = false }
                    .zIndex(100)
            }
        }
        .onAppear {
            if EntranceOnce.shared.claim() { show = true }
        }
    }
}

/// Plays the TV clip on black, or shows the poster for reduce motion.
private struct EntranceOverlayView: View {
    let onFinish: () -> Void

    @StateObject private var playback = EntrancePlayback()
    @State private var opacity = 1.0
    @State private var finished = false
    @FocusState private var focused: Bool

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if UIAccessibility.isReduceMotionEnabled {
                if let poster = UIImage(named: "entrance_poster_tv") {
                    Image(uiImage: poster)
                        .resizable()
                        .scaledToFit()
                        .ignoresSafeArea()
                }
            } else {
                EntrancePlayerLayerView(player: playback.player)
            }
        }
        .opacity(opacity)
        .contentShape(Rectangle())
        // Siri Remote Select, Menu and Play/Pause skip the entrance.
        .onTapGesture { skip() }
        .onExitCommand { skip() }
        .onPlayPauseCommand { skip() }
        .focusable()
        .focused($focused)
        .onAppear {
            focused = true
            print("entrance: start tv")
            if UIAccessibility.isReduceMotionEnabled {
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                    fadeOut()
                    DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { finish() }
                }
            } else if let url = Bundle.main.url(forResource: "entrance_tv", withExtension: "mp4") {
                playback.start(
                    url: url,
                    onFade: { fadeOut() },
                    onFinish: { finish() }
                )
            } else {
                print("entrance: skipped(no video)")
                finish()
            }
        }
        .onDisappear {
            playback.stop()
        }
    }

    private func fadeOut() {
        withAnimation(.easeOut(duration: 0.25)) { opacity = 0 }
    }

    private func skip() {
        guard !finished else { return }
        print("entrance: skipped(user skip)")
        playback.skip(onFade: { fadeOut() }, onFinish: { finish() })
    }

    private func finish() {
        guard !finished else { return }
        finished = true
        playback.stop()
        onFinish()
    }
}

/// The AVPlayerLayer on black. The layer stays black until the first frame.
private struct EntrancePlayerLayerView: UIViewRepresentable {
    let player: AVPlayer

    func makeUIView(context: Context) -> PlayerHostView {
        let view = PlayerHostView()
        view.backgroundColor = .black
        view.playerLayer.backgroundColor = UIColor.black.cgColor
        view.playerLayer.videoGravity = .resizeAspect
        view.playerLayer.player = player
        return view
    }

    func updateUIView(_ uiView: PlayerHostView, context: Context) {
        uiView.playerLayer.player = player
    }
}

private final class PlayerHostView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

/// Owns the player, the 1.5 s first-frame timeout and the end fade timers.
@MainActor
private final class EntrancePlayback: ObservableObject {
    let player = AVPlayer()

    private var statusObservation: NSKeyValueObservation?
    private var timeout: DispatchWorkItem?
    private var fadeWork: DispatchWorkItem?
    private var endWork: DispatchWorkItem?
    private var started = false
    private var stopped = false
    private var onFade: (() -> Void)?
    private var onFinish: (() -> Void)?

    func start(url: URL, onFade: @escaping () -> Void, onFinish: @escaping () -> Void) {
        self.onFade = onFade
        self.onFinish = onFinish

        let session = AVAudioSession.sharedInstance()
        let otherAudio = session.isOtherAudioPlaying
        try? session.setCategory(.ambient, mode: .default)
        try? session.setActive(true)
        player.isMuted = otherAudio
        print(otherAudio ? "entrance: sound off(music active)" : "entrance: sound on")

        let item = AVPlayerItem(url: url)
        player.replaceCurrentItem(with: item)
        statusObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            Task { @MainActor in
                guard let self else { return }
                switch item.status {
                case .readyToPlay:
                    self.ready()
                case .failed:
                    print("entrance: skipped(playback failed)")
                    self.finish()
                default:
                    break
                }
            }
        }

        let timeout = DispatchWorkItem { [weak self] in
            Task { @MainActor in
                guard let self, !self.started else { return }
                print("entrance: skipped(no first frame)")
                self.finish()
            }
        }
        self.timeout = timeout
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5, execute: timeout)
    }

    private func ready() {
        guard !started, !stopped else { return }
        started = true
        timeout?.cancel()
        timeout = nil
        print("entrance: first frame 0 ms")
        player.play()

        let seconds = player.currentItem?.duration.seconds ?? 0
        let duration = (seconds.isFinite && seconds > 0.5) ? seconds : 3.4
        let fadeAt = max(0, duration - 0.25)
        let fade = DispatchWorkItem { [weak self] in
            Task { @MainActor in self?.onFade?() }
        }
        fadeWork = fade
        DispatchQueue.main.asyncAfter(deadline: .now() + fadeAt, execute: fade)

        let end = DispatchWorkItem { [weak self] in
            Task { @MainActor in
                print("entrance: done")
                self?.finish()
            }
        }
        endWork = end
        DispatchQueue.main.asyncAfter(deadline: .now() + duration, execute: end)
    }

    func skip(onFade: @escaping () -> Void, onFinish: @escaping () -> Void) {
        guard !stopped else { return }
        self.onFinish = onFinish
        onFade()
        let work = DispatchWorkItem { [weak self] in
            Task { @MainActor in self?.finish() }
        }
        endWork?.cancel()
        endWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25, execute: work)
    }

    func stop() {
        stopped = true
        timeout?.cancel()
        fadeWork?.cancel()
        endWork?.cancel()
        statusObservation?.invalidate()
        statusObservation = nil
        player.pause()
        player.replaceCurrentItem(with: nil)
    }

    private func finish() {
        guard !stopped else { return }
        stop()
        onFinish?()
    }
}
