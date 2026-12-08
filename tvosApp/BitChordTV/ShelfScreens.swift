import Shared
import SwiftUI

/// Home: the listener's own front page, exactly as the phone's Home tab.
struct HomeView: View {

    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var player: TvAudioPlayerController

    var body: some View {
        ShelfScreen(
            title: "BitChord",
            shelf: model.home,
            status: model.status,
            load: { await model.loadHome() }
        ) { item in
            Task { await model.activate(item, player: player) }
        }
    }
}

/// Explore: new releases, charts and moods, flattened into one shelf.
struct ExploreView: View {

    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var player: TvAudioPlayerController

    var body: some View {
        ShelfScreen(
            title: "Explore",
            shelf: model.explore,
            status: nil,
            load: { await model.loadExplore() }
        ) { item in
            Task { await model.activate(item, player: player) }
        }
    }
}

/// Library: liked songs, saved albums and playlists.
struct LibraryView: View {

    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var player: TvAudioPlayerController

    var body: some View {
        ShelfScreen(
            title: "Library",
            shelf: model.library,
            status: nil,
            load: { await model.loadLibrary() }
        ) { item in
            Task { await model.activate(item, player: player) }
        }
    }
}

/// One page made of one shelf: a header, then its cards.
///
/// The three tabs above differ only in what they ask the facade for, so they
/// share this rather than each growing its own copy of the same layout.
private struct ShelfScreen: View {

    let title: String
    let shelf: TvShelf?
    let status: String?
    let load: () async -> Void
    let onSelect: (TvItem) -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                if let shelf, !shelf.items.isEmpty {
                    ScreenHeader(
                        title: title,
                        subtitle: shelf.title,
                        artworkUrl: shelf.artworkUrl,
                        logoUrl: shelf.logoUrl
                    )
                    ShelfSection(title: shelf.title, items: shelf.items, onSelect: onSelect)
                } else if let status {
                    Notice(title: "Nothing to show yet", message: status)
                } else {
                    Notice(title: "Loading…", message: nil)
                }
            }
            .padding(.bottom, 60)
        }
        .background(Color.black.ignoresSafeArea())
        .task {
            if shelf == nil { await load() }
        }
    }
}
