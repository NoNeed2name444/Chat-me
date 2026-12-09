import Foundation
import Combine

/// What a note is for. A page is somewhere to write at length - a topic, a
/// lecture's worth of thoughts; an idea is one line dumped in passing, to be
/// found again later and joined up with the rest.
enum NoteKind: String, Codable, CaseIterable, Identifiable {
    case page, idea
    var id: String { rawValue }
    var label: String {
        switch self {
        case .page: return "Page"
        case .idea: return "Idea"
        }
    }
    var symbol: String {
        switch self {
        case .page: return "doc.text"
        case .idea: return "lightbulb"
        }
    }
}

/// One note in the idea dump. The body is Markdown, and any `[[Title]]` in it
/// links to the note of that title, the way it does in Obsidian.
struct Note: Identifiable, Codable, Hashable {
    var id: UUID = UUID()
    var title: String
    var body: String = ""
    var folderId: UUID? = nil
    var kind: NoteKind = .idea
    /// Connections made by hand - on the board, or with "Link to…" - as
    /// opposed to the ones written into the body as `[[Title]]`.
    var links: [UUID] = []
    var tags: [String] = []
    /// Where the note sits on the idea board, in board points from its centre.
    var boardX: Double = 0
    var boardY: Double = 0
    var createdAt: Date = Date()
    var updatedAt: Date = Date()
    /// The question, card, case, station or lecture the note was saved from
    /// with Save to Ideas (SaveToIdeas.swift); nil for a note written here.
    var source: NoteSource? = nil
    /// When the idea was last opened (S06a, tides); nil: not since this
    /// field came. Its frost is counted from it, else from `createdAt`.
    var openedAt: Date? = nil
    /// Where the caret was when the idea was left mid-sentence, a UTF-16
    /// offset into `body` (S06a, "You were saying…"); nil: not marked.
    var stoppedAt: Int? = nil
    /// Where an idea shared into Sorta came from (S06b): the link's host or
    /// the sending app's name only; nil for one written here. Not `source`.
    var sharedFrom: String? = nil
}

/// A folder of notes. Folders nest: a folder with a parent sits inside it.
struct NoteFolder: Identifiable, Codable, Hashable {
    var id: UUID = UUID()
    var name: String
    var parentId: UUID? = nil
    var createdAt: Date = Date()
    /// The folder's own words (S06b): at most five, each one word; loose
    /// ideas sharing one lean towards it in Space (FolderWords).
    var words: [String] = []
}

/// Read tolerantly, like the library: a file written by an older or newer
/// version may lack a field this one has, and a missing field should take its
/// default rather than lose every note in the file.
extension Note {
    private enum Keys: String, CodingKey {
        case id, title, body, folderId, kind, links, tags, boardX, boardY, createdAt, updatedAt, source
        case openedAt, stoppedAt
        case sharedFrom
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        self.init(title: try c.decodeIfPresent(String.self, forKey: .title) ?? "")
        id = try c.decodeIfPresent(UUID.self, forKey: .id) ?? id
        body = try c.decodeIfPresent(String.self, forKey: .body) ?? ""
        folderId = try c.decodeIfPresent(UUID.self, forKey: .folderId)
        // an unknown kind from a newer version is read as an idea rather than
        // refused
        kind = (try c.decodeIfPresent(String.self, forKey: .kind)).flatMap(NoteKind.init(rawValue:)) ?? .idea
        links = try c.decodeIfPresent([UUID].self, forKey: .links) ?? []
        tags = try c.decodeIfPresent([String].self, forKey: .tags) ?? []
        boardX = try c.decodeIfPresent(Double.self, forKey: .boardX) ?? 0
        boardY = try c.decodeIfPresent(Double.self, forKey: .boardY) ?? 0
        createdAt = try c.decodeIfPresent(Date.self, forKey: .createdAt) ?? createdAt
        updatedAt = try c.decodeIfPresent(Date.self, forKey: .updatedAt) ?? createdAt
        // a source this version cannot read (a kind from a newer one) is
        // dropped, never the note
        source = try? c.decodeIfPresent(NoteSource.self, forKey: .source)
        openedAt = try? c.decodeIfPresent(Date.self, forKey: .openedAt)
        stoppedAt = try? c.decodeIfPresent(Int.self, forKey: .stoppedAt)
        sharedFrom = try? c.decodeIfPresent(String.self, forKey: .sharedFrom)
    }
}

extension NoteFolder {
    private enum Keys: String, CodingKey {
        case id, name, parentId, createdAt
        case words
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: Keys.self)
        // a folder with no name reads as one the person didn't name (the
        // ux-writing pass of S05: "Untitled folder", as "Untitled" for ideas)
        self.init(name: try c.decodeIfPresent(String.self, forKey: .name)
            ?? NSLocalizedString("folder.default", value: "Untitled folder",
                                 comment: "A folder read from a file with no name"))
        id = try c.decodeIfPresent(UUID.self, forKey: .id) ?? id
        parentId = try c.decodeIfPresent(UUID.self, forKey: .parentId)
        createdAt = try c.decodeIfPresent(Date.self, forKey: .createdAt) ?? createdAt
        words = (try? c.decodeIfPresent([String].self, forKey: .words)) ?? []
    }

    /// Written with `words` only when there are some, as Android's IdeaJson
    /// writes a folder: one without words stays the file it was, and S06d's
    /// capsule fixtures (written before the words came) still match.
    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: Keys.self)
        try c.encode(id, forKey: .id)
        try c.encode(name, forKey: .name)
        try c.encodeIfPresent(parentId, forKey: .parentId)
        try c.encode(createdAt, forKey: .createdAt)
        if !words.isEmpty { try c.encode(words, forKey: .words) }
    }
}

/// Every note and folder in the idea dump, kept on this device.
///
/// A file of its own in Application Support rather than part of the library
/// snapshot: the library carries whole decks and their images, and rewriting
/// all of that because an idea moved an inch on the board would be absurd.
/// The file is written off the main thread, so dragging a card never waits on
/// the disk.
@MainActor
final class NoteStore: ObservableObject {
    @Published private(set) var notes: [Note] = [] { didSet { edgeCache = nil } }
    @Published private(set) var folders: [NoteFolder] = []
    /// What reading the file at launch found wrong, if anything: the file
    /// was put aside (RecoveryFiles) and the Sort screen says so once.
    @Published private(set) var readProblem: ReadProblem?
    /// Set while a file that could not be read has no copy aside (the copy
    /// failed, as on a full disk): nothing is written over it, and each
    /// save tries the copy again. The Sort screen says new changes won't
    /// save for now instead of "new ideas still save".
    @Published private(set) var savesHeld = false
    /// How many saves have failed to land, counted on the main actor: the
    /// Sort screen says "That change didn't save" at each, as Android does.
    @Published private(set) var saveFailures = 0
    /// The name the held file's copy goes aside under, while savesHeld.
    private var heldAside: String?
    /// allEdges, kept until a note changes: the board draws them every frame.
    private var edgeCache: [(UUID, UUID)]?

    /// Each new note's and folder's id: a random one, or a count for the
    /// design preview's sample ideas (GraphPreview.makeStore), as Android's
    /// IdeaBook.makeId.
    var makeID: () -> UUID = { UUID() }

    /// How reading the file at launch went wrong.
    enum ReadProblem: Equatable {
        /// None of it could be read: it was copied aside, and the store
        /// starts empty, so new ideas still save.
        case unreadable
        /// Some ideas or folders couldn't be read: the rest were kept, and
        /// the whole file was copied aside.
        case partlyUnreadable
    }

    private let fileURL: URL
    /// One queue, so two quick saves land in the order they were made.
    private let writer = DispatchQueue(label: "vignette.notes.save", qos: .utility)

    private struct Snapshot: Codable {
        var notes: [Note]?
        var folders: [NoteFolder]?
    }

    /// The same file, read a note at a time.
    private struct LossySnapshot: Decodable {
        var notes: [RecoveryFiles.Kept<Note>]?
        var folders: [RecoveryFiles.Kept<NoteFolder>]?
    }

    init(fileURL: URL? = nil) {
        self.fileURL = fileURL ?? Self.defaultURL()
        load()
    }

    /// The file in Application Support.
    private static func defaultURL() -> URL {
        let manager = FileManager.default
        let dir = manager.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        // Application Support is not there until something makes it
        try? manager.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("vignette-notes.json")
    }

    /// The stores opened so far, by file.
    private static var opened: [String: NoteStore] = [:]

    /// The one store on a file for the whole app. Every window on iPad
    /// (UIApplicationSupportsMultipleScenes) shows the same ideas, so none
    /// writes its older list over another's change; each window making its
    /// own store lost the ideas added in the other.
    static func shared(fileURL: URL? = nil) -> NoteStore {
        let url = fileURL ?? defaultURL()
        let key = url.standardizedFileURL.resolvingSymlinksInPath().path
        if let store = opened[key] { return store }
        let store = NoteStore(fileURL: url)
        opened[key] = store
        return store
    }

    func load() {
        guard let data = try? Data(contentsOf: fileURL) else { return }
        guard let snapshot = try? JSONDecoder.sorta.decode(LossySnapshot.self, from: data) else {
            // the next save would otherwise write an empty list over notes this
            // version could not read; put the file aside first so they can be
            // recovered
            keepAside(as: "notes-unreadable")
            readProblem = .unreadable
            return
        }
        // a note this version cannot read costs only itself, and survives in
        // a copy (Settings > Your data)
        let read = RecoveryFiles.list(snapshot.notes)
        let shelves = RecoveryFiles.list(snapshot.folders)
        if read.skipped + shelves.skipped > 0 {
            keepAside(as: "notes-partly-unreadable")
            readProblem = .partlyUnreadable
        }
        notes = read.values
        folders = shelves.values
    }

    /// A copy of the file aside before anything writes over it; while none
    /// can be made, saves are held.
    private func keepAside(as name: String) {
        if RecoveryFiles.keepAside(fileURL, as: name) != nil {
            heldAside = nil
            savesHeld = false
        } else {
            heldAside = name
            savesHeld = true
        }
    }

    private func save() {
        if let name = heldAside {
            // try the copy again: a disk that was full may have room now
            keepAside(as: name)
            if savesHeld { return }
        }
        let snapshot = Snapshot(notes: notes, folders: folders)
        guard let data = try? JSONEncoder.sorta.encode(snapshot) else {
            saveFailures += 1
            return
        }
        let url = fileURL
        writer.async { [weak self] in
            do {
                try data.write(to: url, options: .atomic)
            } catch {
                Task { @MainActor in self?.saveFailures += 1 }
            }
        }
    }

    /// Waits until every save made so far has been written. For the tests.
    func waitForSaves() { writer.sync {} }

    // MARK: finding notes

    func note(_ id: UUID) -> Note? {
        notes.first { $0.id == id }
    }

    /// Notes whose title, body or tags contain every word of the query,
    /// newest first.
    func search(_ query: String) -> [Note] {
        let words = query.lowercased().split(whereSeparator: \.isWhitespace).map(String.init)
        guard !words.isEmpty else { return notes.sorted { $0.updatedAt > $1.updatedAt } }
        return notes.filter { note in
            let haystack = ([note.title, note.body] + note.tags).joined(separator: " ").lowercased()
            return words.allSatisfy { haystack.contains($0) }
        }
        .sorted { $0.updatedAt > $1.updatedAt }
    }

    /// The note already saved from this item (SaveToIdeas: one per
    /// question, card, case, station or lecture), the first if there are two.
    func note(savedFrom source: NoteSource) -> Note? {
        let key: String = source.dedupeKey
        let saved: [Note] = notes.filter { $0.source?.dedupeKey == key }
        return saved.min { $0.createdAt < $1.createdAt }
    }

    /// The notes directly in a folder (nil: the ones in no folder), newest first.
    func contents(of folderId: UUID?) -> [Note] {
        notes.filter { $0.folderId == folderId }.sorted { $0.updatedAt > $1.updatedAt }
    }

    // MARK: making and changing notes

    /// Makes a note and returns it. Without a board position it is placed on
    /// a slow spiral out from the centre, then at the nearest place where its
    /// card covers no other (IdeaBoardDrop, as a dropped card), so a run of
    /// quick ideas does not land in one pile or card over card.
    @discardableResult
    func create(title: String, body: String = "", kind: NoteKind = .idea,
                folderId: UUID? = nil, at point: (x: Double, y: Double)? = nil,
                source: NoteSource? = nil, sharedFrom: String? = nil) -> Note {
        var note = Note(id: makeID(), title: title.trimmingCharacters(in: .whitespacesAndNewlines),
                        body: body, folderId: folderId, kind: kind)
        note.source = source
        note.sharedFrom = sharedFrom
        let spot = point ?? nextBoardSpot()
        note.boardX = spot.x
        note.boardY = spot.y
        notes.append(note)
        save()
        return note
    }

    /// Replaces the stored note with this one. The time is stamped only when
    /// something really differs, so opening and closing a note does not make
    /// it jump to the top of the list.
    func update(_ note: Note) {
        guard let index = notes.firstIndex(where: { $0.id == note.id }) else { return }
        var changed = note
        changed.updatedAt = notes[index].updatedAt
        // written by markOpened and setStopped only, so an editor's older
        // copy of the note leaves them as they are
        changed.openedAt = notes[index].openedAt
        changed.stoppedAt = notes[index].stoppedAt
        guard changed != notes[index] else { return }
        changed.updatedAt = Date()
        notes[index] = changed
        save()
    }

    /// Notes and folders from a backup that this phone does not have, added
    /// in one change; a note already here stays as it is. Returns how many
    /// notes came in.
    @discardableResult
    func restore(notes incoming: [Note], folders incomingFolders: [NoteFolder]) -> Int {
        // an id listed twice in the backup is added once, the first time
        var haveFolders = Set(folders.map(\.id))
        let newFolders = incomingFolders.filter { haveFolders.insert($0.id).inserted }
        var haveNotes = Set(notes.map(\.id))
        let newNotes = incoming.filter { haveNotes.insert($0.id).inserted }
        guard !newFolders.isEmpty || !newNotes.isEmpty else { return 0 }
        folders += newFolders
        notes += newNotes
        save()
        return newNotes.count
    }

    /// Deletes a note and every hand-made link to it. `[[Title]]` links in
    /// other notes are left as written: they simply point nowhere until a note
    /// of that name exists again.
    func delete(_ id: UUID) {
        notes.removeAll { $0.id == id }
        for index in notes.indices where notes[index].links.contains(id) {
            notes[index].links.removeAll { $0 == id }
        }
        save()
    }

    /// What deleting a note took away, for Undo: the note, where it stood in
    /// the list, and the notes whose hand-made links pointed to it.
    struct Removal {
        let note: Note
        let index: Int
        let heldBy: [UUID]
    }

    /// Deletes a note as `delete` does, and returns what `undo` needs to put
    /// it back as it was; nil when there is no such note.
    @discardableResult
    func remove(_ id: UUID) -> Removal? {
        guard let index = notes.firstIndex(where: { $0.id == id }) else { return nil }
        let heldBy: [UUID] = notes.filter { $0.links.contains(id) }.map(\.id)
        let removal = Removal(note: notes[index], index: index, heldBy: heldBy)
        delete(id)
        return removal
    }

    /// Puts a removed note back where it stood, with the hand-made links to
    /// it from the notes still here. Nothing when it is back already.
    func undo(_ removal: Removal) {
        let id = removal.note.id
        guard note(id) == nil else { return }
        notes.insert(removal.note, at: min(removal.index, notes.count))
        for holder in removal.heldBy {
            guard let index = notes.firstIndex(where: { $0.id == holder }),
                  !notes[index].links.contains(id) else { continue }
            notes[index].links.append(id)
        }
        save()
    }

    func move(_ id: UUID, to folderId: UUID?) {
        guard let index = notes.firstIndex(where: { $0.id == id }),
              notes[index].folderId != folderId else { return }
        notes[index].folderId = folderId
        notes[index].updatedAt = Date()
        save()
    }

    /// Where a card was dropped on the board. Not an edit to the note, so its
    /// time is left alone.
    func setPosition(_ id: UUID, x: Double, y: Double) {
        guard let index = notes.firstIndex(where: { $0.id == id }) else { return }
        notes[index].boardX = x
        notes[index].boardY = y
        save()
    }

    /// The idea was opened (S06a): its frost goes. Not an edit, so its
    /// time is left alone.
    func markOpened(_ id: UUID, at time: Date = Date()) {
        guard let index = notes.firstIndex(where: { $0.id == id }) else { return }
        notes[index].openedAt = time
        save()
    }

    /// Where the caret was when the idea was left mid-sentence, or nil
    /// (IdeaStops). Not an edit, so its time is left alone.
    func setStopped(_ id: UUID, at caret: Int?) {
        guard let index = notes.firstIndex(where: { $0.id == id }),
              notes[index].stoppedAt != caret else { return }
        notes[index].stoppedAt = caret
        save()
    }

    // MARK: links

    /// Joins two notes by hand. A link is kept on the first of the two only;
    /// connections are read both ways, so one copy is enough.
    func link(_ a: UUID, _ b: UUID) {
        guard a != b, let index = notes.firstIndex(where: { $0.id == a }),
              !isLinked(a, b) else { return }
        notes[index].links.append(b)
        save()
    }

    /// Removes a hand-made link between two notes, whichever of them holds it.
    func unlink(_ a: UUID, _ b: UUID) {
        var changed = false
        for index in notes.indices {
            let id = notes[index].id
            if id == a, notes[index].links.contains(b) {
                notes[index].links.removeAll { $0 == b }; changed = true
            } else if id == b, notes[index].links.contains(a) {
                notes[index].links.removeAll { $0 == a }; changed = true
            }
        }
        if changed { save() }
    }

    /// Whether two notes are joined by hand, in either direction.
    func isLinked(_ a: UUID, _ b: UUID) -> Bool {
        (note(a)?.links.contains(b) ?? false) || (note(b)?.links.contains(a) ?? false)
    }

    /// Whether a line joins the two, by hand or by a `[[Title]]` in either
    /// one's text: what allEdges draws.
    func isConnected(_ a: UUID, _ b: UUID) -> Bool {
        guard a != b else { return false }
        if isLinked(a, b) { return true }
        let index = titleIndex()
        let ab: Bool = note(a).map { resolve(wikiLinksIn: $0.body, index: index).contains(b) } ?? false
        let ba: Bool = note(b).map { resolve(wikiLinksIn: $0.body, index: index).contains(a) } ?? false
        return ab || ba
    }

    /// Parts the two however they were joined: the hand-made link goes, and
    /// each `[[Title]]` in either one's text that names the other is written
    /// plainly, its words kept.
    func disconnect(_ a: UUID, _ b: UUID) {
        let index = titleIndex()
        var changed = false
        for i in notes.indices {
            let id = notes[i].id
            guard id == a || id == b else { continue }
            let other: UUID = id == a ? b : a
            if notes[i].links.contains(other) {
                notes[i].links.removeAll { $0 == other }; changed = true
            }
            let body: String = NoteStore.unwrapWiki(in: notes[i].body) { index[$0.lowercased()] == other }
            if body != notes[i].body {
                notes[i].body = body
                notes[i].updatedAt = Date()
                changed = true
            }
        }
        if changed { save() }
    }

    /// Every note's id by its title, lowercased: what `[[Title]]` is looked up
    /// in. Where two notes share a title the older one wins, so a link does
    /// not jump to a note made later.
    func titleIndex() -> [String: UUID] {
        var index: [String: UUID] = [:]
        for note in notes.sorted(by: { $0.createdAt < $1.createdAt }) {
            let key = note.title.trimmingCharacters(in: .whitespaces).lowercased()
            if !key.isEmpty, index[key] == nil { index[key] = note.id }
        }
        return index
    }

    /// The notes that `[[Title]]`s in this text name, in the order written,
    /// each once.
    func resolve(wikiLinksIn text: String, index: [String: UUID]? = nil) -> [UUID] {
        let index = index ?? titleIndex()
        var seen = Set<UUID>()
        return NoteStore.wikiTitles(in: text).compactMap { title in
            guard let id = index[title.lowercased()], seen.insert(id).inserted else { return nil }
            return id
        }
    }

    /// The notes one note points to: its hand-made links, then its `[[Title]]`s.
    func outgoing(of id: UUID, index: [String: UUID]? = nil) -> [UUID] {
        guard let note = self.note(id) else { return [] }
        let known = Set(notes.map(\.id))
        var seen = Set<UUID>([id])
        let wiki = resolve(wikiLinksIn: note.body, index: index)
        return (note.links + wiki).filter { known.contains($0) && seen.insert($0).inserted }
    }

    /// The notes that point to this one, by hand or by `[[Title]]`.
    func backlinks(of id: UUID) -> [UUID] {
        let index = titleIndex()
        return notes.filter { other in
            other.id != id && (other.links.contains(id)
                || resolve(wikiLinksIn: other.body, index: index).contains(id))
        }
        .map(\.id)
    }

    /// Everything a note is connected to: its own links, its `[[Title]]`s, and
    /// the notes that link to it.
    func connections(of id: UUID) -> Set<UUID> {
        Set(outgoing(of: id)).union(backlinks(of: id)).subtracting([id])
    }

    /// Every connection in the dump, each once, whichever way it was made -
    /// what the board and the 3D space draw.
    func allEdges() -> [(UUID, UUID)] {
        if let edgeCache { return edgeCache }
        let index = titleIndex()
        let made = IdeaEdges.pairs(notes.map { (id: $0.id, to: $0.links + resolve(wikiLinksIn: $0.body, index: index)) })
        edgeCache = made
        return made
    }

    /// The titles written as `[[Title]]` in a body, trimmed. `[[Title|shown
    /// text]]` counts as a link to Title, as in Obsidian.
    nonisolated static func wikiTitles(in text: String) -> [String] {
        var titles: [String] = []
        let pieces = text.components(separatedBy: "[[")
        for piece in pieces.dropFirst() {
            guard let close = piece.range(of: "]]") else { continue }
            let inner = piece[piece.startIndex..<close.lowerBound]
            guard !inner.contains("\n") else { continue }
            let target = inner.split(separator: "|", maxSplits: 1, omittingEmptySubsequences: false)
                .first.map(String.init) ?? ""
            let title = target.trimmingCharacters(in: .whitespaces)
            if !title.isEmpty { titles.append(title) }
        }
        return titles
    }

    /// The text with each `[[Title]]` whose title `drop` picks written
    /// plainly: `[[B]]` as B and `[[B|shown]]` as shown. Read as wikiTitles
    /// reads, so it drops exactly the links that names.
    nonisolated static func unwrapWiki(in text: String, drop: (String) -> Bool) -> String {
        let pieces = text.components(separatedBy: "[[")
        var out: String = pieces.first ?? ""
        for piece in pieces.dropFirst() {
            guard let close = piece.range(of: "]]") else { out += "[[" + piece; continue }
            let inner = piece[piece.startIndex..<close.lowerBound]
            let parts = inner.split(separator: "|", maxSplits: 1, omittingEmptySubsequences: false)
            let title: String = (parts.first.map(String.init) ?? "").trimmingCharacters(in: .whitespaces)
            guard !inner.contains("\n"), !title.isEmpty, drop(title) else { out += "[[" + piece; continue }
            let said: String = parts.count > 1 ? String(parts[1]).trimmingCharacters(in: .whitespaces) : ""
            out += (said.isEmpty ? title : said) + piece[close.upperBound...]
        }
        return out
    }

    // MARK: folders

    @discardableResult
    func createFolder(name: String, parentId: UUID? = nil) -> NoteFolder {
        let folder = NoteFolder(id: makeID(), name: name.trimmingCharacters(in: .whitespacesAndNewlines),
                                parentId: parentId)
        folders.append(folder)
        save()
        return folder
    }

    func renameFolder(_ id: UUID, to name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let index = folders.firstIndex(where: { $0.id == id }) else { return }
        folders[index].name = trimmed
        save()
    }

    /// Gives a folder its own words (S06b), as FolderWords.parse keeps them
    /// from what was typed: at most five; none clears them.
    func setWords(_ id: UUID, to kept: [String]) {
        guard let index = folders.firstIndex(where: { $0.id == id }) else { return }
        let words: [String] = Array(kept.prefix(5))
        guard words != folders[index].words else { return }
        folders[index].words = words
        save()
    }

    /// Deletes a folder but nothing in it: its notes and folders move up into
    /// its parent, so deleting a folder never deletes an idea.
    func deleteFolder(_ id: UUID) {
        guard let folder = folders.first(where: { $0.id == id }) else { return }
        for index in notes.indices where notes[index].folderId == id {
            notes[index].folderId = folder.parentId
        }
        for index in folders.indices where folders[index].parentId == id {
            folders[index].parentId = folder.parentId
        }
        folders.removeAll { $0.id == id }
        save()
    }

    func folder(_ id: UUID?) -> NoteFolder? {
        guard let id else { return nil }
        return folders.first { $0.id == id }
    }

    /// The folders directly inside one (nil: the top level), by name.
    func subfolders(of parentId: UUID?) -> [NoteFolder] {
        folders.filter { $0.parentId == parentId }
            .sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
    }

    /// A folder and the folders it sits in, outermost first.
    func path(to id: UUID?) -> [NoteFolder] {
        var path: [NoteFolder] = []
        var seen = Set<UUID>()
        var current = folder(id)
        // a guard against a loop in the parents, which a hand-edited or
        // half-synced file could contain
        while let folder = current, seen.insert(folder.id).inserted {
            path.insert(folder, at: 0)
            current = self.folder(folder.parentId)
        }
        return path
    }

    /// The top-level folder a note's folder sits in - what its colour comes from.
    func rootFolder(of id: UUID?) -> UUID? {
        path(to: id).first?.id
    }

    /// Every folder with its depth, in outline order - for "Move to" menus.
    func folderOutline() -> [(folder: NoteFolder, depth: Int)] {
        var result: [(folder: NoteFolder, depth: Int)] = []
        var seen = Set<UUID>()
        func walk(_ parent: UUID?, _ depth: Int) {
            for folder in subfolders(of: parent) where seen.insert(folder.id).inserted {
                result.append((folder: folder, depth: depth))
                walk(folder.id, depth + 1)
            }
        }
        walk(nil, 0)
        return result
    }

    /// The number of notes in a folder and everything inside it.
    func count(in folderId: UUID) -> Int {
        var ids = Set<UUID>([folderId])
        var grew = true
        while grew {
            let more = folders.filter { f in f.parentId.map { ids.contains($0) } ?? false }.map(\.id)
            let before = ids.count
            ids.formUnion(more)
            grew = ids.count > before
        }
        return notes.filter { n in n.folderId.map { ids.contains($0) } ?? false }.count
    }

    // MARK: the board

    /// The next free-looking spot on the board: a golden-angle spiral out
    /// from the centre, one turn step per note.
    private func nextBoardSpot() -> (x: Double, y: Double) {
        let n = Double(notes.count)
        let angle = n * 2.399963
        let radius = 90 * n.squareRoot()
        let spot = IdeaBoardDrop.settle(CGPoint(x: radius * cos(angle), y: radius * sin(angle)),
                                        card: IdeaBoardDrop.tallest,
                                        others: notes.map { CGPoint(x: $0.boardX, y: $0.boardY) })
        return (Double(spot.x), Double(spot.y))
    }
}

// MARK: - Reshaping (S06c): split, join and collide live in NoteStoreReshape.swift

extension NoteStore {
    /// Changes the ideas in one step and saves them, for a split, a join, a
    /// collision and their Undo (NoteStoreReshape.swift).
    func reshapeNotes(_ change: (inout [Note]) -> Void) {
        change(&notes)
        save()
    }
}
