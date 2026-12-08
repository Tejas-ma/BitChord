import Shared
import SwiftUI

/// Search across songs, albums, artists and playlists.
///
/// `.searchable` is the typed and dictated path on tvOS: the remote raises the
/// system keyboard, the Siri Remote's microphone feeds dictation, and `submit`
/// fires once per query rather than once per letter — which matters when every
/// keystroke would otherwise be an InnerTube request.
struct SearchView: View {

    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var player: TvAudioPlayerController

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 36) {
                results
            }
            .padding(.top, 40)
            .padding(.bottom, 60)
        }
        .background(Color.black.ignoresSafeArea())
        .searchable(text: $model.query, prompt: "Songs, albums, artists, playlists")
        .onSubmit(of: .search) {
            Task { await model.runSearch() }
        }
    }

    @ViewBuilder
    private var results: some View {
        if let found = model.searchResults {
            // Counted here rather than through the Kotlin `isEmpty` computed
            // property, whose Swift spelling depends on how the framework is
            // exported.
            let nothing =
                found.songs.isEmpty && found.albums.isEmpty &&
                found.artists.isEmpty && found.playlists.isEmpty
            if nothing {
                Notice(title: "Nothing matched", message: "Try a shorter query, or the artist's name.")
            } else {
                if !found.songs.isEmpty {
                    ShelfSection(title: "Songs", items: found.songs) { item in
                        Task { await model.activate(item, player: player) }
                    }
                }
                if !found.albums.isEmpty {
                    ShelfSection(title: "Albums", items: found.albums) { item in
                        Task { await model.activate(item, player: player) }
                    }
                }
                if !found.artists.isEmpty {
                    ShelfSection(title: "Artists", items: found.artists) { item in
                        Task { await model.activate(item, player: player) }
                    }
                }
                if !found.playlists.isEmpty {
                    ShelfSection(title: "Playlists", items: found.playlists) { item in
                        Task { await model.activate(item, player: player) }
                    }
                }
            }
        } else {
            Notice(title: "Search BitChord", message: "Hold the Siri Remote's button to dictate.")
        }
    }
}
