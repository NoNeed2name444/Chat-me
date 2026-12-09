import XCTest
@testable import Sorta

/// The board's Connect on two cards joined by a `[[Title]]`: they read as
/// joined, and parting them drops the line, not only a hand-made link
/// (Android's IdeaBookTest asks the same of IdeaBook). Made-up ideas.
@MainActor
final class BoardDisconnectTests: XCTestCase {
    private func freshStore() throws -> NoteStore {
        let folder = try MadeUpBackup.folder()
        addTeardownBlock { try? FileManager.default.removeItem(at: folder) }
        return NoteStore(fileURL: folder.appendingPathComponent("vignette-notes.json"))
    }

    func testDisconnectPartsATitleLinkAsWellAsAHandMadeOne() throws {
        let store = try freshStore()
        let b = store.create(title: "B")
        let c = store.create(title: "C")
        let a = store.create(title: "A", body: "See [[B]] and [[b|the other]], not [[C]] or [[B")
        XCTAssertFalse(store.isLinked(a.id, b.id), "no hand-made link")
        XCTAssertTrue(store.isConnected(b.id, a.id), "but a line, either way round")
        XCTAssertFalse(store.isConnected(a.id, a.id), "never with itself")

        store.disconnect(b.id, a.id)
        XCTAssertEqual(store.note(a.id)?.body, "See B and the other, not [[C]] or [[B",
                       "each [[B]] written plainly, the shown words kept; the rest as written")
        XCTAssertFalse(store.isConnected(a.id, b.id), "parted")
        XCTAssertTrue(store.isConnected(a.id, c.id), "the line to C stays")
        XCTAssertFalse(store.allEdges().contains { Set([$0.0, $0.1]) == Set([a.id, b.id]) }, "no line on the board")

        store.link(b.id, a.id)
        store.disconnect(a.id, b.id)
        XCTAssertFalse(store.isConnected(a.id, b.id), "a hand-made link goes too")
    }

    func testUnwrapWikiReadsAsWikiTitlesDoes() {
        let text = "[[ A ]] [[A|]] [[A\nB]] [[]] [[A|  shown  ]]"
        XCTAssertEqual(NoteStore.unwrapWiki(in: text) { $0 == "A" }, "A A [[A\nB]] [[]] shown")
        XCTAssertEqual(NoteStore.unwrapWiki(in: text) { _ in false }, text, "nothing picked, nothing changed")
    }
}
