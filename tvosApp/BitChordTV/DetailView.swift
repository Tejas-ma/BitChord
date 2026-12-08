import Shared
import SwiftUI

/// An album or a playlist: its header art, its title logo when there is one,
/// and its rows as a focusable grid.
///
/// The page is whatever the facade resolved for the browse id, so an album with
/// one release and a playlist with forty tracks are the same screen.
struct DetailView: View {

    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var player: TvAudioPlayerController

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 40) {
                ScreenHeader(
                    title: model.detailItem?.title ?? "BitChord",
                    subtitle: model.detailItem?.subtitle,
                    artworkUrl: model.detail?.artworkUrl ?? model.detailItem?.artworkUrl,
                    logoUrl: model.detail?.logoUrl
                )

                if let items = model.detail?.items, !items.isEmpty {
                    grid(items)
                } else if model.isLoading {
                    Notice(title: "Loading…", message: nil)
                } else {
                    Notice(
                        title: "Nothing here yet",
                        message: model.status ?? "This page has no tracks to show."
                    )
                }
            }
            .padding(.bottom, 80)
        }
        .background(Color.black.ignoresSafeArea())
        .task {
            guard let item = model.detailItem, model.detail == nil else { return }
            await model.open(item)
        }
    }

    private func grid(_ items: [TvItem]) -> some View {
        LazyVGrid(
            columns: Array(repeating: GridItem(.fixed(300), spacing: 40), count: 5),
            spacing: 40
        ) {
            ForEach(Array(items.enumerated()), id: \.offset) { _, item in
                Button {
                    Task { await model.activate(item, player: player) }
                } label: {
                    ItemCard(
                        title: item.title,
                        subtitle: item.subtitle,
                        artworkUrl: item.artworkUrl,
                        isRound: item.type.name.lowercased() == "artist"
                    )
                    .frame(width: 300)
                }
                .buttonStyle(.card)
            }
        }
        .padding(.horizontal, 60)
    }
}
