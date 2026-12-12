import Shared
import SwiftUI

/// Full-screen playback: the sleeve blown up as a backdrop, the transport, a
/// scrub bar, and the synced line the singer is on.
///
/// Nothing here polls: every value comes from the player's published state, so
/// a paused app draws nothing and the TV's compositor stays idle.
struct NowPlayingView: View {

    @EnvironmentObject private var player: TvAudioPlayerController
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        ZStack {
            backdrop
            HStack(alignment: .center, spacing: 72) {
                sleeve
                VStack(alignment: .leading, spacing: 28) {
                    titles
                    scrubber
                    transport
                    lyrics
                }
                .frame(maxWidth: 720, alignment: .leading)
            }
            .padding(80)
        }
        .background(Color.black.ignoresSafeArea())
        .onExitCommand { dismiss() }
    }

    // ── Pieces ──────────────────────────────────────────────────────────────

    @ViewBuilder
    private var backdrop: some View {
        if let artwork = player.current?.artworkUrl, let url = URL(string: artwork) {
            AsyncImage(url: url) { phase in
                if let image = phase.image {
                    image.resizable().scaledToFill()
                        .blur(radius: 70)
                        .opacity(0.45)
                } else {
                    Color.black
                }
            }
            .ignoresSafeArea()
        }
    }

    @ViewBuilder
    private var sleeve: some View {
        if let artwork = player.current?.artworkUrl, let url = URL(string: artwork) {
            AsyncImage(url: url) { phase in
                if let image = phase.image {
                    image.resizable().scaledToFill()
                } else {
                    Color(white: 0.16)
                }
            }
            .frame(width: 420, height: 420)
            .clipShape(RoundedRectangle(cornerRadius: 20))
            .shadow(radius: 40)
        }
    }

    private var titles: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(titleText)
                .font(.largeTitle.weight(.bold))
                .lineLimit(2)
            if let subtitle = player.current?.subtitle, !subtitle.isEmpty {
                Text(subtitle)
                    .font(.title3)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            if let message = player.message {
                Text(message).font(.callout).foregroundStyle(.orange)
            }
        }
    }

    private var scrubber: some View {
        VStack(spacing: 8) {
            // tvOS has no Slider; the progress bar shows the position and the
            // ±15 s buttons in the transport row do the seeking.
            ProgressView(
                value: min(player.position, max(player.duration, 1)),
                total: max(player.duration, 1)
            )
            .tint(.white)
            HStack {
                Text(timeText(player.position))
                Spacer()
                Text(timeText(player.duration))
            }
            .font(.caption.monospacedDigit())
            .foregroundStyle(.secondary)
        }
    }

    private var transport: some View {
        HStack(spacing: 28) {
            Button {
                player.skip(by: -15)
            } label: {
                Image(systemName: "gobackward.15").font(.system(size: 30))
            }
            Button {
                player.toggle()
            } label: {
                Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 44))
            }
            Button {
                player.skip(by: 15)
            } label: {
                Image(systemName: "goforward.15").font(.system(size: 30))
            }
        }
        .buttonStyle(.bordered)
    }

    @ViewBuilder
    private var lyrics: some View {
        if player.lines.isEmpty {
            Text("No lyrics for this track.")
                .font(.callout)
                .foregroundStyle(.tertiary)
        } else {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 14) {
                        ForEach(player.lines) { line in
                            lyricLine(line)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(height: 260)
                .onChange(of: player.currentLine?.id) { _, current in
                    guard let current else { return }
                    withAnimation(.easeInOut(duration: 0.25)) {
                        proxy.scrollTo(current, anchor: .center)
                    }
                }
            }
        }
    }

    private func lyricLine(_ line: NowPlayingLine) -> some View {
        let active = line.id == player.currentLine?.id
        return Text(line.text)
            .font(.title3)
            .fontWeight(active ? .semibold : .regular)
            .foregroundStyle(active ? Color.primary : Color.secondary)
            .id(line.id)
    }

    private var titleText: String {
        guard let title = player.current?.title, !title.isEmpty else { return "BitChord" }
        return title
    }

    private func timeText(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds >= 0 else { return "--:--" }
        let total = Int(seconds.rounded())
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}
