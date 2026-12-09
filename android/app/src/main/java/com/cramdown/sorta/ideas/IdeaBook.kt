package com.cramdown.sorta.ideas

import com.cramdown.sorta.data.Note
import com.cramdown.sorta.data.newId
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

// A port of the idea dump's logic (fed0105): NoteStore (Persistence/NoteStore.swift),
// IdeaEdges (Shared/Ideas/IdeaEdges.swift), and from Features/Notes/NotesShared.swift
// NoteKind, NoteTone and IdeasMode (Sorta leaves out NoteCards, which made flashcards). Android keeps the notes and their folders
// in the library file (StudyStore's "notes" and "noteFolders"); IdeaBook works on a copy
// and hands every change to [onChange] to be saved.

/** What a note is for: a page to write at length, or an idea dumped in passing. */
enum class NoteKind(val rawValue: String, val label: String) {
    PAGE("page", "Page"),
    IDEA("idea", "Idea");

    companion object {
        /** An unknown kind from a newer version is read as an idea. */
        fun of(raw: String): NoteKind = entries.firstOrNull { it.rawValue == raw } ?: IDEA
    }
}

val Note.noteKind: NoteKind get() = NoteKind.of(kind)

/** A folder of notes. Folders nest: a folder with a parent sits inside it. */
data class NoteFolder(
    val id: String = newId(),
    val name: String,
    val parentId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val rawJson: String = "{}",
    /** The folder's own words (S06b): at most five, each one word; loose ideas sharing one lean towards it in Space. */
    val words: List<String> = emptyList(),
)

/** A deleted note, and the notes that held a hand-made link to it (IdeaBook.removal, IdeaBook.restore). */
data class RemovedNote(val note: Note, val linkedFrom: List<String>)

/** Every connection in the dump, each once (IdeaEdges). */
object IdeaEdges {
    /**
     * [outgoing]: each note and what it links to. A link to itself or to a note that is gone is
     * left out; each pair is ordered by id, so a line always bows the same way.
     */
    fun pairs(outgoing: List<Pair<String, List<String>>>): List<Pair<String, String>> {
        val known = outgoing.map { it.first }.toSet()
        val seen = HashSet<String>()
        val edges = ArrayList<Pair<String, String>>()
        for ((id, targets) in outgoing) {
            for (other in targets) {
                if (other == id || other !in known) continue
                // iOS compares uppercase UUID strings; hex digits sort before letters either way
                val pair = if (id.uppercase() < other.uppercase()) id to other else other to id
                if (seen.add(pair.first + pair.second)) edges.add(pair)
            }
        }
        return edges
    }
}

/**
 * Every note and folder in the idea dump (iOS NoteStore), on a copy of the library's. Each
 * change calls [onChange] with the new notes and folders. [makeId] gives each new note and
 * folder its id: a random one, or a count for the sample ideas (SampleIdeas), as iOS's
 * NoteStore.makeID.
 */
class IdeaBook(
    notes: List<Note>,
    folders: List<NoteFolder>,
    private val now: () -> Long = System::currentTimeMillis,
    private val onChange: (List<Note>, List<NoteFolder>) -> Unit = { _, _ -> },
    private val makeId: () -> String = ::newId,
) {
    var notes: List<Note> = notes
        private set(value) { field = value; edgeCache = null }
    var folders: List<NoteFolder> = folders
        private set
    private var edgeCache: List<Pair<String, String>>? = null

    private fun changed() = onChange(notes, folders)

    // ---- finding notes ----

    fun note(id: String?): Note? = id?.let { i -> notes.firstOrNull { it.id == i } }

    /** Notes whose title, body or tags contain every word of the query, newest first. */
    fun search(query: String): List<Note> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val newest = notes.sortedByDescending { it.updatedAt }
        if (words.isEmpty()) return newest
        return newest.filter { note ->
            val haystack = (listOf(note.title, note.body) + note.tags).joinToString(" ").lowercase()
            words.all { haystack.contains(it) }
        }
    }

    /** [search] without the note [except]: what the link picker and the Join and Collide picker list. */
    fun searchOthers(query: String, except: String): List<Note> = search(query).filter { it.id != except }

    /** The notes directly in a folder (null: the ones in no folder), newest first. */
    fun contents(folderId: String?): List<Note> = notes.filter { it.folderId == folderId }.sortedByDescending { it.updatedAt }

    // ---- making and changing notes ----

    /**
     * Makes a note; without a board position it goes on a golden-angle spiral out from the centre,
     * then to the nearest place where its card covers no other ([IdeaBoardDrop], as a dropped card).
     */
    fun create(title: String, body: String = "", kind: NoteKind = NoteKind.IDEA, folderId: String? = null,
               at: BoardPoint? = null, sharedFrom: String? = null): Note {
        val spot = at ?: nextBoardSpot()
        val time = now()
        val note = Note(id = makeId(), title = title.trim(), body = body, folderId = folderId, kind = kind.rawValue,
            boardX = spot.x, boardY = spot.y, createdAt = time, updatedAt = time, sharedFrom = sharedFrom)
        notes = notes + note
        changed()
        return note
    }

    /** Replaces the stored note; the time is stamped only when something really differs. */
    fun update(note: Note) {
        val index = notes.indexOfFirst { it.id == note.id }
        if (index < 0) return
        // openedAt and stoppedAt are written by markOpened and setStopped only (S06a), so an editor's older copy leaves them
        val kept = note.copy(updatedAt = notes[index].updatedAt, openedAt = notes[index].openedAt, stoppedAt = notes[index].stoppedAt)
        if (kept == notes[index]) return
        notes = notes.toMutableList().also { it[index] = kept.copy(updatedAt = now()) }
        changed()
    }

    /** Deletes a note and every hand-made link to it; `[[Title]]`s are left as written. */
    fun delete(id: String) {
        notes = notes.filterNot { it.id == id }.map { if (id in it.links) it.copy(links = it.links.filterNot { l -> l == id }) else it }
        changed()
    }

    /** A note as it is before [delete], with the notes whose hand-made links to it go with it: what Undo puts back. */
    fun removal(id: String): RemovedNote? {
        val note = note(id) ?: return null
        return RemovedNote(note, notes.filter { id in it.links }.map { it.id })
    }

    /**
     * Undo of a delete: the note back as it was, and the hand-made links to it from the notes
     * still here. Its folder, if that has gone since, gives way to To sort. Nothing happens if it
     * is here already.
     */
    fun restore(removed: RemovedNote) {
        val id = removed.note.id
        if (note(id) != null) return
        val from = removed.linkedFrom.toSet()
        val back = removed.note.copy(folderId = removed.note.folderId?.takeIf { folder(it) != null })
        notes = notes.map { if (it.id in from && id !in it.links) it.copy(links = it.links + id) else it } + back
        changed()
    }

    fun move(id: String, folderId: String?) {
        val index = notes.indexOfFirst { it.id == id }
        if (index < 0 || notes[index].folderId == folderId) return
        notes = notes.toMutableList().also { it[index] = it[index].copy(folderId = folderId, updatedAt = now()) }
        changed()
    }

    /** Where a card was dropped on the board; not an edit, so its time is left alone. */
    fun setPosition(id: String, x: Double, y: Double) {
        val index = notes.indexOfFirst { it.id == id }
        if (index < 0) return
        notes = notes.toMutableList().also { it[index] = it[index].copy(boardX = x, boardY = y) }
        changed()
    }

    /** The idea was opened (S06a): its frost goes. Not an edit, so its time is left alone. */
    fun markOpened(id: String, time: Long = now()) {
        val index = notes.indexOfFirst { it.id == id }
        if (index < 0) return
        notes = notes.toMutableList().also { it[index] = it[index].copy(openedAt = time) }
        changed()
    }

    /** Where the caret was when the idea was left mid-sentence, or null (IdeaStops). Not an edit, so its time is left alone. */
    fun setStopped(id: String, caret: Int?) {
        val index = notes.indexOfFirst { it.id == id }
        if (index < 0 || notes[index].stoppedAt == caret) return
        notes = notes.toMutableList().also { it[index] = it[index].copy(stoppedAt = caret) }
        changed()
    }

    // ---- links ----

    /** Joins two notes by hand; the link is kept on the first only (read both ways). */
    fun link(a: String, b: String) {
        val index = notes.indexOfFirst { it.id == a }
        if (a == b || index < 0 || isLinked(a, b)) return
        notes = notes.toMutableList().also { it[index] = it[index].copy(links = it[index].links + b) }
        changed()
    }

    /** Removes a hand-made link between two notes, whichever of them holds it. */
    fun unlink(a: String, b: String) {
        var didChange = false
        notes = notes.map { n ->
            when {
                n.id == a && b in n.links -> { didChange = true; n.copy(links = n.links.filterNot { it == b }) }
                n.id == b && a in n.links -> { didChange = true; n.copy(links = n.links.filterNot { it == a }) }
                else -> n
            }
        }
        if (didChange) changed()
    }

    fun isLinked(a: String, b: String): Boolean = (note(a)?.links?.contains(b) ?: false) || (note(b)?.links?.contains(a) ?: false)

    /** Whether a line joins the two, by hand or by a `[[Title]]` in either one's text (what allEdges draws). */
    fun isConnected(a: String, b: String): Boolean {
        if (a == b) return false
        if (isLinked(a, b)) return true
        val index = titleIndex()
        return (note(a)?.let { b in resolve(it.body, index) } ?: false) || (note(b)?.let { a in resolve(it.body, index) } ?: false)
    }

    /**
     * Parts the two however they were joined: the hand-made link goes, and each `[[Title]]` in
     * either one's text that names the other is written plainly, its words kept.
     */
    fun disconnect(a: String, b: String) {
        val index = titleIndex()
        var didChange = false
        notes = notes.map { n ->
            val other = when (n.id) { a -> b; b -> a; else -> return@map n }
            val links = n.links.filterNot { it == other }
            val body = unwrapWiki(n.body) { index[it.lowercase()] == other }
            if (links == n.links && body == n.body) n
            else { didChange = true; n.copy(links = links, body = body, updatedAt = if (body != n.body) now() else n.updatedAt) }
        }
        if (didChange) changed()
    }

    /** Every note's id by its lowercased title; where two share a title the older one wins. */
    fun titleIndex(): Map<String, String> {
        val index = LinkedHashMap<String, String>()
        for (note in notes.sortedBy { it.createdAt }) {
            val key = note.title.trim().lowercase()
            if (key.isNotEmpty() && key !in index) index[key] = note.id
        }
        return index
    }

    /** The notes that `[[Title]]`s in this text name, in the order written, each once. */
    fun resolve(text: String, index: Map<String, String>? = null): List<String> {
        val idx = index ?: titleIndex()
        val seen = HashSet<String>()
        return wikiTitles(text).mapNotNull { title -> idx[title.lowercase()]?.takeIf { seen.add(it) } }
    }

    /** The notes one note points to: its hand-made links, then its `[[Title]]`s. */
    fun outgoing(id: String, index: Map<String, String>? = null): List<String> {
        val note = note(id) ?: return emptyList()
        val known = notes.map { it.id }.toSet()
        val seen = hashSetOf(id)
        return (note.links + resolve(note.body, index)).filter { it in known && seen.add(it) }
    }

    /** The notes that point to this one, by hand or by `[[Title]]`. */
    fun backlinks(id: String): List<String> {
        val index = titleIndex()
        return notes.filter { other -> other.id != id && (id in other.links || id in resolve(other.body, index)) }.map { it.id }
    }

    /** Everything a note is connected to. */
    fun connections(id: String): Set<String> = (outgoing(id).toSet() + backlinks(id)) - id

    /** Every connection in the dump, each once, whichever way it was made. */
    fun allEdges(): List<Pair<String, String>> {
        edgeCache?.let { return it }
        val index = titleIndex()
        return IdeaEdges.pairs(notes.map { it.id to (it.links + resolve(it.body, index)) }).also { edgeCache = it }
    }

    // ---- folders ----

    fun createFolder(name: String, parentId: String? = null): NoteFolder {
        val folder = NoteFolder(id = makeId(), name = name.trim(), parentId = parentId, createdAt = now())
        folders = folders + folder
        changed()
        return folder
    }

    fun renameFolder(id: String, name: String) {
        val trimmed = name.trim()
        val index = folders.indexOfFirst { it.id == id }
        if (trimmed.isEmpty() || index < 0) return
        folders = folders.toMutableList().also { it[index] = it[index].copy(name = trimmed) }
        changed()
    }

    /** Gives a folder its own words (S06b), as FolderWords.parse keeps them from what was typed: at most five; none clears them. */
    fun setWords(id: String, kept: List<String>) {
        val index = folders.indexOfFirst { it.id == id }
        if (index < 0) return
        val words = kept.take(5)
        if (words == folders[index].words) return
        folders = folders.toMutableList().also { it[index] = it[index].copy(words = words) }
        changed()
    }

    /** Deletes a folder but nothing in it: its notes and folders move up into its parent. */
    fun deleteFolder(id: String) {
        val folder = folders.firstOrNull { it.id == id } ?: return
        notes = notes.map { if (it.folderId == id) it.copy(folderId = folder.parentId) else it }
        folders = folders.filterNot { it.id == id }.map { if (it.parentId == id) it.copy(parentId = folder.parentId) else it }
        changed()
    }

    fun folder(id: String?): NoteFolder? = id?.let { i -> folders.firstOrNull { it.id == i } }

    /** The folders directly inside one (null: the top level), by name. */
    fun subfolders(parentId: String?): List<NoteFolder> = folders.filter { it.parentId == parentId }.sortedWith(compareBy(NaturalOrder) { it.name })

    /** A folder and the folders it sits in, outermost first; a loop in the parents stops it. */
    fun path(id: String?): List<NoteFolder> {
        val path = ArrayList<NoteFolder>()
        val seen = HashSet<String>()
        var current = folder(id)
        while (current != null && seen.add(current.id)) {
            path.add(0, current)
            current = folder(current.parentId)
        }
        return path
    }

    /** The top-level folder a note's folder sits in: what its colour comes from. */
    fun rootFolder(id: String?): String? = path(id).firstOrNull()?.id

    /** Every folder with its depth, in outline order, for "Move to". */
    fun folderOutline(): List<Pair<NoteFolder, Int>> {
        val result = ArrayList<Pair<NoteFolder, Int>>()
        val seen = HashSet<String>()
        fun walk(parent: String?, depth: Int) {
            for (folder in subfolders(parent)) if (seen.add(folder.id)) {
                result.add(folder to depth)
                walk(folder.id, depth + 1)
            }
        }
        walk(null, 0)
        return result
    }

    /** The number of notes in a folder and everything inside it. */
    fun count(folderId: String): Int {
        val ids = hashSetOf(folderId)
        var grew = true
        while (grew) {
            val before = ids.size
            ids += folders.filter { f -> f.parentId != null && f.parentId in ids }.map { it.id }
            grew = ids.size > before
        }
        return notes.count { n -> n.folderId != null && n.folderId in ids }
    }

    /** The next spot on the board: a golden-angle spiral out from the centre, one step per note. */
    private fun nextBoardSpot(): BoardPoint {
        val n = notes.size.toDouble()
        val angle = n * 2.399963
        val radius = 90 * sqrt(n)
        return IdeaBoardDrop.settle(BoardPoint(radius * cos(angle), radius * sin(angle)),
            IdeaBoardDrop.CARD_WIDTH, IdeaBoardDrop.CARD_TALLEST, notes.map { BoardPoint(it.boardX, it.boardY) })
    }

    // ---- reshaping (S06c): split, join and collide, and their Undo (iOS NoteStore's Reshaping) ----

    /**
     * Splits an idea after its sentence [after] (IdeaReshape.cut): the first half keeps its id, place and links;
     * the second is new, beside it, in the same folder, with the hand links too and the `[[Title]]`s its words
     * hold (IdeaReshape.splitLinks). Null when there is no such cut.
     */
    fun split(id: String, after: Int): Reshaped? {
        val index = notes.indexOfFirst { it.id == id }
        if (index < 0) return null
        val note = notes[index]
        val halves = IdeaReshape.cut(note.title, note.body, after) ?: return null
        val titles = titleIndex()
        val heldBy = notes.filter { it.id != id && id in it.links }.map { it.id }
        val namedBy = if (halves.titleChanged) notes.filter { it.id != id && id in resolve(it.body, titles) }.map { it.id } else emptyList()
        val named = if (halves.titleFromBody) resolve(halves.secondTitle, titles) else emptyList()
        val secondId = makeId()
        val (firstLinks, secondLinks) = IdeaReshape.splitLinks(note.links, heldBy, namedBy, halves.titleChanged, named, id, secondId)
        val time = now()
        val spot = IdeaBoardDrop.settle(BoardPoint(note.boardX + 40, note.boardY + 40), IdeaBoardDrop.CARD_WIDTH, IdeaBoardDrop.CARD_TALLEST,
            notes.map { BoardPoint(it.boardX, it.boardY) })
        // where each half stops is its own: the whole idea's mark pointed into text the first half may no longer hold
        val first = note.copy(title = halves.firstTitle, body = halves.firstBody, links = firstLinks, updatedAt = time,
            stoppedAt = IdeaStops.stoppedAt(halves.firstBody, null))
        val second = Note(id = secondId, title = halves.secondTitle, body = halves.secondBody, folderId = note.folderId, kind = note.kind,
            links = secondLinks, tags = note.tags, boardX = spot.x, boardY = spot.y, createdAt = time, updatedAt = time,
            stoppedAt = IdeaStops.stoppedAt(halves.secondBody, null))
        notes = notes.toMutableList().also { it[index] = first; it.add(index + 1, second) }
        changed()
        return Reshaped(listOf(KeptNote(index, note)), listOf(secondId), id)
    }

    /**
     * Joins [b] into [a]: its title, its body after [a]'s, its links and the ideas that pointed at it go to [a]
     * (IdeaReshape.joined, joinLinks), and [b] goes, with every hand link to it. Null for one idea or a missing one.
     */
    fun join(a: String, b: String): Reshaped? {
        val ia = notes.indexOfFirst { it.id == a }
        val ib = notes.indexOfFirst { it.id == b }
        if (a == b || ia < 0 || ib < 0) return null
        val first = notes[ia]; val second = notes[ib]
        val titles = titleIndex()
        val (title, body) = IdeaReshape.joined(first.title, first.body, second.title, second.body)
        val pointedAtSecond = ArrayList<String>()
        val connected = resolve(body, titles).toHashSet()
        val holders = ArrayList<KeptNote>()
        notes.forEachIndexed { i, n ->
            if (n.id == a || n.id == b) return@forEachIndexed
            val wiki = resolve(n.body, titles)
            if (b in n.links || b in wiki) pointedAtSecond.add(n.id)
            if (a in n.links || a in wiki) connected.add(n.id)
            if (b in n.links) holders.add(KeptNote(i, n))
        }
        // the first idea's mark pointed into its own body, not the joined one
        val joined = first.copy(title = title, body = body, updatedAt = now(),
            links = IdeaReshape.joinLinks(a, b, first.links, second.links, pointedAtSecond, connected),
            stoppedAt = IdeaStops.stoppedAt(body, null))
        val held = holders.map { it.note.id }.toHashSet()
        notes = notes.mapNotNull { n ->
            when {
                n.id == a -> joined
                n.id == b -> null
                n.id in held -> n.copy(links = n.links.filterNot { it == b })
                else -> n
            }
        }
        changed()
        return Reshaped(listOf(KeptNote(ia, first), KeptNote(ib, second)) + holders, emptyList(), a)
    }

    /** The idea written between two collided ones: in To sort, linked to both; its first line is its title, the rest its body. Null when nothing was written. */
    fun collide(a: String, b: String, text: String): Reshaped? {
        val words = text.trim()
        if (words.isEmpty() || note(a) == null || note(b) == null) return null
        val lines = words.split("\n", limit = 2)
        val made = create(lines[0], if (lines.size > 1) lines[1].trim() else "")
        notes = notes.map { if (it.id == made.id) it.copy(links = listOf(a, b).filter { l -> l != made.id }) else it }
        changed()
        return Reshaped(emptyList(), listOf(made.id), made.id)
    }

    /** Undo of a reshape: the ideas it added go (with any hand link to them), and each idea it changed or removed is back as it was, where it stood. */
    fun undo(reshaped: Reshaped) {
        val added = reshaped.added.toHashSet()
        val list = notes.filterNot { it.id in added }
            .map { n -> if (n.links.any { it in added }) n.copy(links = n.links.filterNot { it in added }) else n }.toMutableList()
        for (kept in reshaped.before.sortedBy { it.index }) {
            val i = list.indexOfFirst { it.id == kept.note.id }
            if (i >= 0) list[i] = kept.note else list.add(minOf(kept.index, list.size), kept.note)
        }
        notes = list
        changed()
    }

    companion object {
        /** The titles written as `[[Title]]` in a body, trimmed; `[[Title|shown]]` links to Title. */
        fun wikiTitles(text: String): List<String> {
            val titles = ArrayList<String>()
            for (piece in text.split("[[").drop(1)) {
                val close = piece.indexOf("]]")
                if (close < 0) continue
                val inner = piece.substring(0, close)
                if ('\n' in inner) continue
                val title = inner.split("|", limit = 2).first().trim { it == ' ' || it == '\t' }
                if (title.isNotEmpty()) titles.add(title)
            }
            return titles
        }

        /**
         * The text with each `[[Title]]` whose title [drop] picks written plainly: `[[B]]` as B and
         * `[[B|shown]]` as shown. Read as wikiTitles reads, so it drops exactly the links that names.
         */
        fun unwrapWiki(text: String, drop: (String) -> Boolean): String {
            val pieces = text.split("[[")
            val out = StringBuilder(pieces.first())
            for (piece in pieces.drop(1)) {
                val close = piece.indexOf("]]")
                // no "]]" is no link: read as a line break, which wikiTitles skips too
                val inner = if (close < 0) "\n" else piece.substring(0, close)
                val parts = inner.split("|", limit = 2)
                val title = parts.first().trim { it == ' ' || it == '\t' }
                if ('\n' in inner || title.isEmpty() || !drop(title)) { out.append("[[").append(piece); continue }
                val shown = parts.getOrNull(1)?.trim { it == ' ' || it == '\t' }?.takeIf { it.isNotEmpty() } ?: title
                out.append(shown).append(piece.substring(close + 2))
            }
            return out.toString()
        }

        /** A name indented by depth with em spaces, for "Move to" and the folder chip. */
        fun indented(name: String, depth: Int): String = " ".repeat(depth) + name
    }
}

/**
 * Finder's order (localizedStandardCompare, near enough): case-insensitive, runs of digits by
 * their value, so "Week 2" comes before "Week 10".
 */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]; val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i; while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j; while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0'); val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei; j = ej
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++; j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

/**
 * The colour each top-level folder is known by (NoteTone): seven of the owner's 2026-10-21
 * hexes, exactly, by the folder's place among the top-level folders; loose notes plain grey.
 * Colours as 0...1 sRGB.
 */
object NoteTone {
    val palette: List<FloatArray> = listOf(
        floatArrayOf(20 / 255f, 184 / 255f, 166 / 255f),  // Pulse Teal #14B8A6 (was sea green)
        floatArrayOf(99 / 255f, 102 / 255f, 241 / 255f),  // Electric Indigo #6366F1 (was slate blue)
        floatArrayOf(255 / 255f, 159 / 255f, 122 / 255f), // Peach Glow #FF9F7A (was sand)
        floatArrayOf(167 / 255f, 139 / 255f, 250 / 255f), // Soft Lilac #A78BFA (was heather)
        floatArrayOf(163 / 255f, 230 / 255f, 53 / 255f),  // Lime Zest #A3E635 (was sage)
        floatArrayOf(244 / 255f, 114 / 255f, 182 / 255f), // Bubblegum Pink #F472B6 (was clay)
        floatArrayOf(59 / 255f, 130 / 255f, 246 / 255f),  // Care Blue #3B82F6 (was sky)
    )

    /** UIKit's systemGray (light), what Color.gray reads as on iOS: 142, 142, 147. */
    val grey = floatArrayOf(142f / 255, 142f / 255, 147f / 255)

    /** The palette index for a note in [folderId], or null for a loose note (grey). */
    fun index(folderId: String?, book: IdeaBook): Int? {
        val root = book.rootFolder(folderId) ?: return null
        val index = book.subfolders(null).indexOfFirst { it.id == root }
        if (index < 0) return null
        return index % palette.size
    }

    fun rgb(folderId: String?, book: IdeaBook): FloatArray = index(folderId, book)?.let { palette[it] } ?: grey

    /** The palette's colour at [index], wrapping. */
    fun at(index: Int): FloatArray = palette[((index % palette.size) + palette.size) % palette.size]
}

/** Which way the notes are being looked at. */
enum class IdeasMode(val rawValue: String, val title: String, val identifier: String) {
    LIST("list", "List", "ideasMode-list"),
    BOARD("board", "2D", "ideasMode-board"),
    SPACE("space", "Space", "ideasMode-space");

    companion object {
        const val KEY = "vignette.ideas.mode"
        fun of(raw: String?): IdeasMode = entries.firstOrNull { it.rawValue == raw } ?: LIST
    }
}
