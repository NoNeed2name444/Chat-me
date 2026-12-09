package com.cramdown.sorta.data

import com.cramdown.sorta.ideas.NoteFolder
import androidx.annotation.VisibleForTesting
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// The store's notes parts, copied from Stethoscore (reference/stethoscore-aec2af1c/android/app/src/main/
// java/com/stethoscore/app/data/StudyStore.kt): load (:79-88, with :96,108 for notes and noteFolders
// only), save through a temporary file and an atomic move with memory put back if it fails (:150-169),
// saving refused while a file it couldn't read is there (loadError, :85-86,153; Sorta copies it aside first and saves on,
// as iOS does, and refuses only while no copy could be made), replaceIdeas
// (:431-436), and the import (importJson and mergeBackup, :266-296) for the ideas alone. Every failure
// is a case with no words: step 4's screens word them.

/** Why the store didn't save. Nothing on disk changed, and memory is as it is on disk. */
enum class SaveFailure {
    /**
     * The file is there, couldn't be read when the store opened, and no copy of it could be put aside:
     * it is kept, and never written over until a copy is made.
     */
    FILE_UNREAD,
    /** The write didn't land. */
    NOT_WRITTEN,
}

class SaveFailed(val failure: SaveFailure, cause: Throwable? = null) : Exception(null, cause)

/** Why an import was refused. Nothing changed. */
enum class ImportRefusal {
    /** Over 32 MB. */
    TOO_LARGE,
    /** Not a JSON object, or its notes or noteFolders there but not a list. */
    UNREADABLE,
    /** No format, or another app's. */
    NOT_AN_EXPORT,
    /** A Stethoscore Android export of a version other than the one there is. */
    OTHER_VERSION,
    /** No capsule's data in the file, or another format's (S06d). */
    NOT_A_CAPSULE,
    /** A capsule of a later version than this Sorta reads (S06d). */
    NEWER_CAPSULE,
}

class ImportRefused(val refusal: ImportRefusal) : Exception(null, null)

/**
 * What an import added. The same on iOS (IdeaImport.Counts): the ideas and the folders added; the
 * hand-made links the added ideas hold (the entries in their links lists, a link to an idea already
 * here included; each link is kept once, on the idea it was drawn from, IdeaBook.link; `[[Title]]`s in
 * a body are not counted); and the added ideas with a board position other than (0, 0).
 */
data class ImportCounts(val ideas: Int = 0, val folders: Int = 0, val links: Int = 0, val placed: Int = 0)

/**
 * Every idea and folder, kept on this device in ideas.json in [directory] (the app's files directory).
 * An IdeaBook works on a copy and hands each change to [replaceIdeas] (its onChange); the app wires
 * one to it in step 4. Nothing opens the store at launch yet.
 */
class IdeaStore(private val directory: File, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val file = File(directory, FILE_NAME)
    /** The file as last read: fields a later version writes beside the ideas are written back. */
    private var original = JSONObject()
    /**
     * Set when the file was there but couldn't be read at launch. It is copied aside first
     * ([RecoveryCopies], as iOS's NoteStore.load and RecoveryFiles.putAside), and the store starts empty
     * and saves as usual; the Sort screen says so once.
     */
    var unread: Boolean = false
        private set
    /**
     * Set while a file that couldn't be read has no copy beside it (the copy failed, as on a full
     * disk): saving is refused, so it is never written over; each save tries the copy again.
     */
    var loadFailed: Boolean = false
        private set
    /** A hash of the file's bytes as this store last read or wrote them; null when there was no file. */
    private var diskHash: Int? = null
    var notes: List<Note> = emptyList()
        private set
    var folders: List<NoteFolder> = emptyList()
        private set

    /** Everything that is written to disk, as last saved. A failed save puts memory back to this. */
    private data class Saved(val original: JSONObject, val notes: List<Note>, val folders: List<NoteFolder>)
    private var committed = current()

    init { load() }

    @Synchronized fun load() {
        if (!file.exists()) return
        val bytes = try { file.readBytes() } catch (e: Exception) { null }
        try {
            restore(parse(JSONObject(String(bytes ?: throw JSONException("unread"), Charsets.UTF_8))))
            committed = current()
            diskHash = bytes.contentHashCode()
            unread = false
            loadFailed = false
        } catch (e: Exception) {
            // the next save would write over ideas this version couldn't read: a copy goes aside
            // first, and only once it is there may the store write
            unread = true
            loadFailed = RecoveryCopies.putAside(file, UNREADABLE_COPY, clock()) == null
            diskHash = bytes?.contentHashCode()
        }
    }

    /** Whether the file on disk is still what this store last read or wrote. */
    @Synchronized internal fun matchesDisk(): Boolean {
        val now = if (file.exists()) runCatching { file.readBytes().contentHashCode() }.getOrNull() ?: return false else null
        return now == diskHash
    }

    private fun current() = Saved(original, notes, folders)
    private fun restore(s: Saved) { original = s.original; notes = s.notes; folders = s.folders }

    private fun snapshot(): JSONObject = raw(original.toString())
        .put("notes", jsonArray(notes.map(IdeaJson::encodeNote)))
        .put("noteFolders", jsonArray(folders.map(IdeaJson::encodeFolder)))

    /**
     * fsync then atomic rename: an interruption never replaces the file with a partial write. If the
     * write fails, memory goes back to the last saved state, so memory and disk agree, and [SaveFailed]
     * is thrown.
     */
    @Synchronized fun save() {
        val temporary = File(directory, "$FILE_NAME.tmp")
        try {
            if (loadFailed) {
                // try the copy again: a disk that was full may have room now
                if (RecoveryCopies.putAside(file, UNREADABLE_COPY, clock()) == null) throw SaveFailed(SaveFailure.FILE_UNREAD)
                loadFailed = false
            }
            if (!(directory.exists() || directory.mkdirs())) throw SaveFailed(SaveFailure.NOT_WRITTEN)
            val bytes = snapshot().toString().toByteArray(Charsets.UTF_8)
            FileOutputStream(temporary).use { stream -> stream.write(bytes); stream.fd.sync() }
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                // Both files are in one directory; Android rename replaces atomically on its local filesystem.
                if (!temporary.renameTo(file)) throw SaveFailed(SaveFailure.NOT_WRITTEN)
            }
            committed = current()
            diskHash = bytes.contentHashCode()
        } catch (e: Exception) {
            restore(committed)
            temporary.delete()
            throw if (e is SaveFailed) e else SaveFailed(SaveFailure.NOT_WRITTEN, e)
        }
    }

    /** The idea dump after a change (IdeaBook's onChange): every note and folder, saved together. */
    @Synchronized fun replaceIdeas(notes: List<Note>, folders: List<NoteFolder>) {
        if (notes == this.notes && folders == this.folders) return
        this.notes = notes; this.folders = folders
        save()
    }

    /**
     * Stethoscore's ideas brought in once, by id: [text] is its Android library export (format
     * stethoscore-android-v1), and only its notes and noteFolders are read. The ideas and folders this
     * device doesn't have are added and saved once; one already here stays as it is, so a second import
     * adds nothing. Throws [ImportRefused] with nothing changed, or [SaveFailed] (memory put back) when
     * the save doesn't land.
     */
    @Synchronized fun importJson(text: String): ImportCounts {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_IMPORT_BYTES) throw ImportRefused(ImportRefusal.TOO_LARGE)
        val root = try { JSONObject(text) } catch (_: JSONException) { throw ImportRefused(ImportRefusal.UNREADABLE) }
        val format = root.opt("format") as? String
        if (format != EXPORT_FORMAT) {
            throw ImportRefused(if (format?.startsWith(EXPORT_FAMILY) == true) ImportRefusal.OTHER_VERSION else ImportRefusal.NOT_AN_EXPORT)
        }
        val incoming = try { parse(root) } catch (_: JSONException) { throw ImportRefused(ImportRefusal.UNREADABLE) }
        // mergeBackup: adds what this device does not have yet; anything already here wins
        // an id listed twice in the file is added once, the first time, as already here wins
        val noteIds = notes.map { it.id }.toHashSet()
        val added = incoming.notes.filter { noteIds.add(it.id) }
        val folderIds = folders.map { it.id }.toHashSet()
        val addedFolders = incoming.folders.filter { folderIds.add(it.id) }
        if (added.isEmpty() && addedFolders.isEmpty()) return ImportCounts()
        notes = notes + added
        folders = folders + addedFolders
        save()
        return ImportCounts(
            ideas = added.size,
            folders = addedFolders.size,
            links = added.sumOf { it.links.size },
            placed = added.count { it.boardX != 0.0 || it.boardY != 0.0 },
        )
    }

    /**
     * A capsule opened (S06d A5), with the import's rules: over 32 MB is refused, then the capsule's
     * own checks (Capsule.read); the ideas and folders this device has no id for are added and saved
     * once, and one already here stays as it is. Ids are compared ignoring case, since iOS writes its
     * UUIDs in upper case, and each id an added idea or folder carries (its own, its folderId and links,
     * a folder's parentId) is written as this store spells it, or in lower case when the store has none:
     * IdeaBook compares ids exactly, so an upper-case folderId put an idea in no folder and its links
     * went nowhere. Throws [ImportRefused] with nothing changed, or [SaveFailed] (memory put back) when
     * the save doesn't land.
     */
    @Synchronized fun importCapsule(text: String): ImportCounts {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_IMPORT_BYTES) throw ImportRefused(ImportRefusal.TOO_LARGE)
        val incoming = Capsule.read(text)
        val spelled = HashMap<String, String>()
        (notes.map { it.id } + folders.map { it.id }).forEach { spelled.putIfAbsent(it.uppercase(), it) }
        fun mine(id: String): String = spelled.getOrPut(id.uppercase()) { id.lowercase() }
        val noteIds = notes.map { it.id.uppercase() }.toHashSet()
        val added = incoming.notes.filter { noteIds.add(it.id.uppercase()) }
            .map { n -> n.copy(id = mine(n.id), folderId = n.folderId?.let(::mine), links = n.links.map(::mine).distinct()) }
        val folderIds = folders.map { it.id.uppercase() }.toHashSet()
        val addedFolders = incoming.folders.filter { folderIds.add(it.id.uppercase()) }
            .map { f -> f.copy(id = mine(f.id), parentId = f.parentId?.let(::mine)) }
        if (added.isEmpty() && addedFolders.isEmpty()) return ImportCounts()
        notes = notes + added
        folders = folders + addedFolders
        save()
        return ImportCounts(
            ideas = added.size,
            folders = addedFolders.size,
            links = added.sumOf { it.links.size },
            placed = added.count { it.boardX != 0.0 || it.boardY != 0.0 },
        )
    }

    /**
     * The ideas in a file of this store's or an export: notes and noteFolders, each missing read as none
     * and an entry that isn't an object skipped. Either there but not a list throws: read as none, it
     * would be written over with nothing.
     */
    private fun parse(root: JSONObject): Saved {
        for (key in listOf("notes", "noteFolders")) {
            if (root.has(key) && root.opt(key) !is JSONArray) throw JSONException(key)
        }
        return Saved(original = root, notes = root.objects("notes", IdeaJson::note), folders = root.objects("noteFolders", IdeaJson::folder))
    }

    companion object {
        const val FILE_NAME = "ideas.json"
        /** The name a copy of an unreadable ideas.json is put aside under, before "-<seconds>.json" (iOS: notes-unreadable). */
        const val UNREADABLE_COPY = "ideas-unreadable"

        private var sharedStore: Pair<File, IdeaStore>? = null

        /**
         * The one store on [directory] for the whole process, so every window (a second MainActivity,
         * one a share from another app opens, one beside it in split screen) works on the same ideas
         * and none writes an older list over another's change. A store whose file has changed on disk
         * since it last read or wrote it (written by something else) is opened again from the file.
         */
        @Synchronized fun shared(directory: File): IdeaStore {
            val key = runCatching { directory.canonicalFile }.getOrDefault(directory.absoluteFile)
            sharedStore?.let { (dir, store) -> if (dir == key && store.matchesDisk()) return store }
            return IdeaStore(directory).also { sharedStore = key to it }
        }

        /** Forgets the shared store, so the next [shared] reads the file again, as a new process would. For the tests' relaunch. */
        @VisibleForTesting internal fun forgetShared() { synchronized(this) { sharedStore = null } }
        /** Stethoscore's Android export, the one version there is (StudyStore.kt:129). */
        const val EXPORT_FORMAT = "stethoscore-android-v1"
        /**
         * What the import's file picker offers: Stethoscore's export is JSON, which a provider may report as
         * text or as plain bytes (a copy through Drive or mail), so those are offered too, as Stethoscore's own
         * import took JSON and text; what is picked is still read and checked by its format.
         */
        val IMPORT_TYPES: Array<String> get() = arrayOf("application/json", "text/plain", "application/octet-stream")
        private const val EXPORT_FAMILY = "stethoscore-android-"
        /** StudyStore.importJson's limit (:267). */
        const val MAX_IMPORT_BYTES = 32 * 1024 * 1024
    }
}
