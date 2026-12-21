import SwiftUI

/// The Apple TV app.
///
/// Two long-lived objects, both at the root: the catalogue model (shelves,
/// search, pages) and the audio player, because a TV app is expected to keep
/// playing while the listener is on the home screen and to answer the remote's
/// play/pause button from anywhere in the UI.
@main
struct BitChordTVApp: App {

    @StateObject private var model = AppModel()
    @StateObject private var player = TvAudioPlayerController()

    var body: some Scene {
        WindowGroup {
            ZStack {
                RootView()
                    .environmentObject(model)
                    .environmentObject(player)
                    .task { await model.loadInitial() }
                    // `bitchord://play/<type>/<id>` and `bitchord://open/<type>/<id>`,
                    // from a Top Shelf card or the Siri Remote.
                    .onOpenURL { url in
                        Task { await model.handle(url: url, player: player) }
                    }
                // Top-most root overlay: plays the TV entrance once per cold start.
                EntranceLayer()
            }
        }
    }
}

/// The four tabs, plus the two full-screen surfaces the tabs open.
struct RootView: View {

    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var player: TvAudioPlayerController

    var body: some View {
        TabView {
            HomeView()
                .tabItem { Label("Home", systemImage: "house") }
            ExploreView()
                .tabItem { Label("Explore", systemImage: "square.grid.2x2") }
            SearchView()
                .tabItem { Label("Search", systemImage: "magnifyingglass") }
            LibraryView()
                .tabItem { Label("Library", systemImage: "music.note.list") }
        }
        // An album or playlist page, opened from any tab.
        .fullScreenCover(
            isPresented: Binding(
                get: { model.detailItem != nil },
                set: { presented in if !presented { model.closeDetail() } }
            )
        ) {
            DetailView()
                .environmentObject(model)
                .environmentObject(player)
        }
        // Now Playing takes the whole screen, which is what a TV wants: no
        // chrome competing with the artwork.
        .fullScreenCover(isPresented: $player.isPresented) {
            NowPlayingView()
                .environmentObject(player)
        }
    }
}
