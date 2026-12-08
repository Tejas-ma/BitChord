import Foundation
import Shared

/// What the app is showing, and the only place that talks to Kotlin.
///
/// Every call here goes through `BitChordTvBridge`, so the iOS-side networking,
/// parsing and caching stay in `:shared` and the Swift layer never sees an
/// InnerTube response. Failures surface as one line of text rather than an
/// error screen: a TV app that cannot load Home should still be usable.
@MainActor
final class AppModel: ObservableObject {

    private let bridge = BitChordTvBridge()

    @Published private(set) var home: TvShelf?
    @Published private(set) var explore: TvShelf?
    @Published private(set) var library: TvShelf?
    @Published private(set) var searchResults: TvSearchResults?
    @Published private(set) var detail: TvShelf?
    @Published private(set) var detailItem: TvItem?
    @Published var query = ""
    @Published private(set) var status: String?
    @Published private(set) var isLoading = false

    // ── Loading ─────────────────────────────────────────────────────────────

    func loadInitial() async {
        if home != nil { return }
        await loadHome()
        await loadExplore()
        await loadLibrary()
    }

    func loadHome() async {
        guard home == nil else { return }
        await run("Home is unavailable right now.") {
            let shelf = try await self.bridge.home()
            self.home = shelf
            self.publishTopShelf(shelf)
        }
    }

    func loadExplore() async {
        guard explore == nil else { return }
        await run("Explore is unavailable right now.") {
            self.explore = try await self.bridge.explore()
        }
    }

    func loadLibrary() async {
        guard library == nil else { return }
        await run("Your library did not load.") {
            self.library = try await self.bridge.library()
        }
    }

    func runSearch() async {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else {
            searchResults = nil
            return
        }
        await run("Search failed. Try again.") {
            self.searchResults = try await self.bridge.search(query: text)
        }
    }

    func open(_ item: TvItem) async {
        detailItem = item
        detail = nil
        await run("That page did not load.") {
            self.detail = try await self.bridge.detail(browseId: item.id, title: item.title)
        }
    }

    func openLink(_ link: TvDeepLink) async {
        let title = link.type.name.capitalized
        await run("That page did not load.") {
            self.detailItem = nil
            self.detail = try await self.bridge.detail(browseId: link.id, title: title)
        }
    }

    func closeDetail() {
        detailItem = nil
        detail = nil
    }

    // ── Actions ─────────────────────────────────────────────────────────────

    /// A card's default action: play a song, open anything else.
    func activate(_ item: TvItem, player: TvAudioPlayerController) async {
        if isPlayable(item) {
            await player.play(Playable(item))
        } else {
            await open(item)
        }
    }

    func handle(url: URL, player: TvAudioPlayerController) async {
        guard let link = bridge.deepLink(url: url.absoluteString) else {
            status = "That link is not a BitChord link."
            return
        }
        let kind = link.type.name.lowercased()
        if link.play && (kind == "track" || kind == "video") {
            await player.play(Playable(id: link.id, title: "", subtitle: "", artworkUrl: nil, kind: kind))
        } else {
            await openLink(link)
        }
    }

    /// The Kotlin side's enum, compared by name so the Swift code does not
    /// depend on how Kotlin/Native spells its cases.
    func isPlayable(_ item: TvItem) -> Bool {
        let kind = item.type.name.lowercased()
        return kind == "track" || kind == "video"
    }

    // ── Top Shelf ───────────────────────────────────────────────────────────

    /// Hands the extension the first cards of Home, through the App Group.
    ///
    /// Called on every successful Home load: the shelf is a mirror of what the
    /// app is showing, and a stale mirror is the one thing a Top Shelf must not
    /// be, because its cards open playback.
    private func publishTopShelf(_ shelf: TvShelf) {
        let cards = Array(shelf.items.prefix(TopShelfCardLimit)).filter(isPlayable)
        let resolved = cards.isEmpty ? Array(shelf.items.prefix(TopShelfCardLimit)) : cards
        guard !resolved.isEmpty else { return }
        bridge.publishTopShelf(items: resolved)
    }

    // ── Plumbing ────────────────────────────────────────────────────────────

    private func run(_ failure: String, _ work: () async throws -> Void) async {
        isLoading = true
        defer { isLoading = false }
        do {
            try await work()
        } catch {
            status = failure
        }
    }

    private let TopShelfCardLimit = 12
}
