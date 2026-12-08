import Shared
import SwiftUI

/// One card in a shelf row: the sleeve, its title and one line of credit.
///
/// Fixed size with a focusable button around it, because a row that reflows as
/// the remote moves is the one thing that makes a TV UI feel broken.
struct ItemCard: View {

    let title: String
    let subtitle: String
    let artworkUrl: String?
    let isRound: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            artwork
                .frame(width: 260, height: 260)
                .clipShape(clip)
            Text(title.isEmpty ? "Untitled" : title)
                .font(.callout)
                .lineLimit(2)
            if !subtitle.isEmpty {
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .frame(width: 260, alignment: .leading)
    }

    private var clip: some Shape {
        isRound ? AnyShape(Circle()) : AnyShape(RoundedRectangle(cornerRadius: 14))
    }

    @ViewBuilder
    private var artwork: some View {
        if let artworkUrl, let url = URL(string: artworkUrl) {
            AsyncImage(url: url) { phase in
                if let image = phase.image {
                    image.resizable().scaledToFill()
                } else {
                    placeholder
                }
            }
        } else {
            placeholder
        }
    }

    private var placeholder: some View {
        ZStack {
            Rectangle().fill(Color(white: 0.16))
            Image(systemName: "music.note")
                .font(.system(size: 64))
                .foregroundStyle(.tertiary)
        }
    }
}

/// A titled row of cards, horizontally scrolling as a shelf should.
struct ShelfSection: View {

    let title: String
    let items: [TvItem]
    let onSelect: (TvItem) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(title)
                .font(.title3.weight(.semibold))
                .padding(.leading, 60)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 32) {
                    ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                        Button {
                            onSelect(item)
                        } label: {
                            ItemCard(
                                title: item.title,
                                subtitle: item.subtitle,
                                artworkUrl: item.artworkUrl,
                                isRound: item.type.name.lowercased() == "artist"
                            )
                        }
                        .buttonStyle(.card)
                    }
                }
                .padding(.horizontal, 60)
                .padding(.vertical, 20)
            }
        }
    }
}

/// The page header: cover art behind, title logo or title text in front.
struct ScreenHeader: View {

    let title: String
    let subtitle: String?
    let artworkUrl: String?
    let logoUrl: String?

    var body: some View {
        ZStack(alignment: .bottomLeading) {
            backdrop
            HStack(alignment: .bottom, spacing: 32) {
                if let artworkUrl, let url = URL(string: artworkUrl) {
                    AsyncImage(url: url) { phase in
                        if let image = phase.image {
                            image.resizable().scaledToFill()
                        } else {
                            Color(white: 0.16)
                        }
                    }
                    .frame(width: 220, height: 220)
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                    .shadow(radius: 24)
                }
                VStack(alignment: .leading, spacing: 12) {
                    if let logoUrl, let url = URL(string: logoUrl) {
                        AsyncImage(url: url) { phase in
                            if let image = phase.image {
                                image.resizable().scaledToFit().frame(maxHeight: 76)
                            } else {
                                Text(title).font(.largeTitle.weight(.bold))
                            }
                        }
                        .frame(maxWidth: 640, alignment: .leading)
                    } else {
                        Text(title).font(.largeTitle.weight(.bold))
                    }
                    if let subtitle, !subtitle.isEmpty {
                        Text(subtitle).font(.title3).foregroundStyle(.secondary)
                    }
                }
            }
            .padding(60)
        }
        .frame(height: 380)
    }

    @ViewBuilder
    private var backdrop: some View {
        if let artworkUrl, let url = URL(string: artworkUrl) {
            AsyncImage(url: url) { phase in
                if let image = phase.image {
                    image.resizable().scaledToFill()
                        .blur(radius: 60)
                        .opacity(0.4)
                } else {
                    Color.black
                }
            }
            .clipped()
            .ignoresSafeArea(edges: .top)
        } else {
            Color.black.opacity(0)
        }
    }
}

/// The one-line explanation shown when a screen has nothing to draw.
struct Notice: View {

    let title: String
    let message: String?

    var body: some View {
        VStack(spacing: 16) {
            Text(title).font(.title2.weight(.semibold))
            if let message, !message.isEmpty {
                Text(message).font(.callout).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// Clamps a shape either way, so `clipShape` can take one modifier.
struct AnyShape: Shape {

    private let path: (CGRect) -> Path

    init<S: Shape>(_ shape: S) {
        path = { rect in shape.path(in: rect) }
    }

    func path(in rect: CGRect) -> Path {
        path(rect)
    }
}
