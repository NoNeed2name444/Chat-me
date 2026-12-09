package com.cramdown.sorta.data

import java.io.File

/**
 * The copies the store puts aside before it writes over a file it couldn't read, as iOS's
 * RecoveryFiles.putAside (ios/Sorta/Shared/RecoveryFiles.swift): beside the file, named
 * "<name>-<seconds>.json". Not again when a copy with the same bytes is already there, so a file
 * that stays unreadable isn't copied at every launch; a different file of the same size is.
 */
object RecoveryCopies {
    /**
     * The copy of [file] beside it: the one already there with the same bytes, else a new one made
     * now. Null only when no copy could be made (the file couldn't be read, or the disk is full).
     */
    fun putAside(file: File, name: String, nowMillis: Long = System.currentTimeMillis()): File? {
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        val folder = file.parentFile ?: return null
        copies(folder, name).firstOrNull { copy -> runCatching { copy.readBytes().contentEquals(bytes) }.getOrDefault(false) }
            ?.let { return it }
        val aside = File(folder, "$name-${nowMillis / 1000}.json")
        if (aside.exists()) return null
        return runCatching {
            aside.writeBytes(bytes)
            aside.takeIf { it.readBytes().contentEquals(bytes) }
        }.getOrNull() ?: run { aside.takeIf { it.isFile }?.delete(); null }
    }

    /** Every copy named [name] in [folder], newest first. */
    fun copies(folder: File, name: String): List<File> =
        (folder.listFiles() ?: emptyArray()).filter { f ->
            f.isFile && f.name.startsWith("$name-") && f.name.endsWith(".json")
                && f.name.removePrefix("$name-").removeSuffix(".json").toLongOrNull() != null
        }.sortedByDescending { it.name.removePrefix("$name-").removeSuffix(".json").toLong() }
}
