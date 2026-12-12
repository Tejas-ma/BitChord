import Foundation
import Shared
import TVServices

/// The Top Shelf row above the TV's app icons.
///
/// This runs as its own process, with a short launch window and no network, so
/// it does exactly one thing: read the cards the app last wrote into the App
/// Group through `BitChordTvBridge`, and hand them to the system. Each card's
/// action is a `bitchord://play/...` link, which is what makes the row useful —
/// a press starts the track instead of opening the app at Home.
///
/// When the app has never published (a fresh install, or the entitlement
/// missing on an unsigned build) the provider returns a small fallback shelf
/// rather than nothing, because an empty content provider makes tvOS drop the
/// row entirely.
final class TopShelfContentProvider: TVTopShelfContentProvider {

    private static let cardLimit = 12
    private static let fallbackLink = "bitchord://open/playlist/home"

    override func loadTopShelfContent(
        completionHandler: @escaping (TVTopShelfContent?) -> Void
    ) {
        let bridge = BitChordTvBridge()
        let items = bridge.topShelfItems()
        guard !items.isEmpty else {
            completionHandler(Self.fallbackContent())
            return
        }
        let cards = items.prefix(Self.cardLimit).compactMap { Self.card(for: $0) }
        guard !cards.isEmpty else {
            completionHandler(Self.fallbackContent())
            return
        }
        let section = TVTopShelfItemCollection(items: Array(cards))
        completionHandler(TVTopShelfSectionedContent(sections: [section]))
    }

    /// One card: its sleeve and what pressing it does.
    ///
    /// A Top Shelf card is image-only on tvOS — there is no title or subtitle
    /// to set — so a card whose artwork cannot be parsed is dropped instead of
    /// being drawn as a nameless blank.
    private static func card(for item: TvItem) -> TVTopShelfSectionedItem? {
        guard let artwork = item.artworkUrl, let imageURL = URL(string: artwork),
              let action = URL(string: item.playUrl()) else {
            return nil
        }
        // The identifier is how the system tells two cards apart, so it is the
        // play link: unique per track and stable across reloads. It is set by
        // the designated initializer — the property itself is read-only.
        let card = TVTopShelfSectionedItem(identifier: item.playUrl())
        // A sectioned item's shape is a property; its images are keyed by
        // screen scale, not by that shape. `TVTopShelfSectionedItem.ImageShape`
        // has only .square, .poster and .hdtv, and `setImageURL(_:for:)` takes
        // `TVTopShelfItem.ImageTraits`.
        card.imageShape = .square
        card.setImageURL(imageURL, for: .screenScale1x)
        card.setImageURL(imageURL, for: .screenScale2x)
        card.displayAction = TVTopShelfAction(url: action)
        return card
    }

    private static func fallbackContent() -> TVTopShelfContent? {
        guard let action = URL(string: fallbackLink) else { return nil }
        let card = TVTopShelfSectionedItem(identifier: fallbackLink)
        card.imageShape = .square
        card.displayAction = TVTopShelfAction(url: action)
        let section = TVTopShelfItemCollection(items: [card])
        return TVTopShelfSectionedContent(sections: [section])
    }
}
