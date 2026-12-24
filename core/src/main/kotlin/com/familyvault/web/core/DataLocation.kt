package com.familyvault.web.core

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Where the owner's data (settings, members, search index, keys) is kept.
 *
 * The standard place is [home], `%LOCALAPPDATA%\FamilyVaultWeb`. The owner may pick another
 * folder in Settings; the data then lives in `<picked folder>\FamilyVaultWeb`. [home] always
 * keeps the small files that say where the data is, the single-copy lock and the logs.
 *
 * A move never happens while the app is using the data. Picking a folder only writes a request;
 * the next start does the move ([applyPending]) before anything is opened:
 * 1. every file is copied to the new folder, and each copy is checked with SHA-256;
 * 2. only then does the app switch to the new folder;
 * 3. the old copy goes to the Windows Recycle Bin (never a permanent delete). If the Recycle Bin
 *    might not take it, it stays where it was and the screen says so.
 * If anything goes wrong, the app keeps using the old folder and nothing of it is touched.
 */
class DataLocation(val home: Path) {
    val pointerFile: Path = home.resolve(POINTER_NAME)
    val requestFile: Path = home.resolve(REQUEST_NAME)
    val resultFile: Path = home.resolve(RESULT_NAME)

    /** The data folder named in [pointerFile], or null when the standard folder is used. */
    fun chosen(): Path? = runCatching { Files.readString(pointerFile).trim() }.getOrNull()
        ?.takeIf { it.isNotEmpty() }?.let { Paths.get(it) }

    /**
     * The folder the data is in now. [Missing] when the owner's chosen folder cannot be found
     * (a drive that is not plugged in): the app must not quietly start empty in another folder.
     */
    fun current(): Path {
        val c = chosen() ?: return home
        if (!Files.isDirectory(c)) throw Missing(c)
        return c
    }

    fun paths(): AppPaths = AppPaths(current(), home)

    /** The folder a move is waiting for, [home] for "back to the standard folder", or null. */
    fun pending(): Path? = runCatching { Files.readString(requestFile).trim() }.getOrNull()
        ?.takeIf { it.isNotEmpty() }?.let { if (it == DEFAULT_MARK) home else Paths.get(it) }

    /** What the last move did, shown once on the Settings screen; null when nothing to show. */
    fun lastResult(): Result? = runCatching {
        val lines = Files.readAllLines(resultFile)
        Result(Outcome.valueOf(lines[0].trim()), lines.getOrNull(1)?.takeIf { it.isNotBlank() })
    }.getOrNull()

    fun clearResult() {
        Files.deleteIfExists(resultFile)
    }

    /**
     * Asks for the data to go into `<[picked]>\FamilyVaultWeb` at the next start, or back to the
     * standard folder when [picked] is null. Returns "" when the request is written, otherwise
     * the reason it was refused (a strings-file key; never a path).
     */
    fun request(picked: Path?, isLocalDrive: (Path) -> Boolean): String {
        val now = current().toAbsolutePath().normalize()
        val target = if (picked == null) home else picked.toAbsolutePath().normalize().resolve(AppPaths.FOLDER_NAME)
        val reason = problem(now, target, picked, isLocalDrive)
        if (reason.isNotEmpty()) return reason
        Files.createDirectories(home)
        val tmp = Files.createTempFile(home, "move", ".tmp")
        Files.writeString(tmp, if (picked == null) DEFAULT_MARK else target.toString())
        Files.move(tmp, requestFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        clearResult()
        return ""
    }

    fun cancel() {
        Files.deleteIfExists(requestFile)
    }

    private fun problem(now: Path, target: Path, picked: Path?, isLocalDrive: (Path) -> Boolean): String {
        if (target == now) return SAME_FOLDER
        if (picked != null) {
            if (!Files.isDirectory(picked)) return NOT_A_FOLDER
            if (!Files.isWritable(picked)) return NOT_WRITABLE
            if (!isLocalDrive(picked)) return NOT_LOCAL
        }
        if (target.startsWith(now) || (now.startsWith(target) && target != home)) return INSIDE_DATA
        if (!isEmptyTarget(target)) return NOT_EMPTY
        return ""
    }

    /** The target must not hold anything yet. [home] may hold its own small files and the logs. */
    private fun isEmptyTarget(target: Path): Boolean {
        if (!Files.exists(target)) return true
        if (!Files.isDirectory(target)) return false
        Files.list(target).use { s ->
            return s.allMatch { target == home && it.fileName.toString() in HOME_ONLY }
        }
    }

    /**
     * Called once at start, before anything opens a data file, while this copy holds the
     * single-copy lock. Moves the data if a move was asked for. Never throws.
     */
    fun applyPending(recycleFolder: (File) -> Boolean, recycleFile: (File) -> Boolean, isLocalDrive: (Path) -> Boolean): Outcome {
        val target = pending() ?: return Outcome.NONE
        cancel()
        val from = runCatching { current().toAbsolutePath().normalize() }.getOrNull()
            ?: return record(Outcome.FAILED, null)
        val picked = if (target == home) null else target.parent
        if (problem(from, target, picked, isLocalDrive).isNotEmpty()) return record(Outcome.FAILED, null)

        val made = ArrayList<Path>()
        val createdTarget = !Files.exists(target)
        try {
            Files.createDirectories(target)
            copyAll(from, target, made)
        } catch (e: Exception) {
            // Only the copies this step made are taken away; the data in use is not touched.
            made.asReversed().forEach { runCatching { Files.deleteIfExists(it) } }
            if (createdTarget) runCatching { Files.deleteIfExists(target) }
            return record(Outcome.FAILED, null)
        }

        // Switch over: from here on the new folder is the data folder.
        if (target == home) {
            Files.deleteIfExists(pointerFile)
        } else {
            val tmp = Files.createTempFile(home, "where", ".tmp")
            Files.writeString(tmp, target.toString())
            Files.move(tmp, pointerFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }

        // The old copy to the Recycle Bin. In [home], only the data, not its own small files.
        val removed = runCatching {
            if (from == home) {
                Files.list(from).use { s -> s.toList() }
                    .filter { it.fileName.toString() !in HOME_ONLY }
                    .all { val f = it.toFile(); if (f.isDirectory) recycleFolder(f) else recycleFile(f) }
            } else {
                recycleFolder(from.toFile())
            }
        }.getOrDefault(false)
        return if (removed) record(Outcome.MOVED, null) else record(Outcome.MOVED_OLD_KEPT, from.toString())
    }

    /** Copies every data file from [from] to [to] and checks each copy; [made] lists what was made. */
    private fun copyAll(from: Path, to: Path, made: MutableList<Path>) {
        val skipTop = if (from == home) HOME_ONLY else emptySet()
        Files.walk(from).use { walk ->
            for (src in walk.toList()) {
                if (src == from) continue
                val rel = from.relativize(src)
                if (rel.getName(0).toString() in skipTop) continue
                val dst = to.resolve(rel.toString())
                if (Files.isDirectory(src)) {
                    if (!Files.exists(dst)) {
                        Files.createDirectories(dst)
                        made.add(dst)
                    }
                } else {
                    Files.createDirectories(dst.parent)
                    Files.copy(src, dst, StandardCopyOption.COPY_ATTRIBUTES)
                    made.add(dst)
                    if (!sha256(src).contentEquals(sha256(dst))) throw java.io.IOException("copy differs")
                }
            }
        }
    }

    private fun record(outcome: Outcome, oldFolder: String?): Outcome {
        runCatching {
            Files.createDirectories(home)
            Files.writeString(resultFile, outcome.name + "\n" + (oldFolder ?: "") + "\n")
        }
        return outcome
    }

    enum class Outcome {
        /** No move was asked for. */
        NONE,
        /** Moved; the old copy is in the Recycle Bin. */
        MOVED,
        /** Moved; the old copy is still where it was (the Recycle Bin might not take it). */
        MOVED_OLD_KEPT,
        /** Not moved; the data is still in the old folder, untouched. */
        FAILED,
    }

    /** [oldFolder] is shown on screen only (rule 5), never logged. */
    data class Result(val outcome: Outcome, val oldFolder: String?)

    /** The chosen data folder cannot be found. Its path is for the screen only. */
    class Missing(val folder: Path) : IllegalStateException("data folder missing")

    companion object {
        const val POINTER_NAME = "data-location.txt"
        const val REQUEST_NAME = "data-move.request"
        const val RESULT_NAME = "data-move.result"
        private const val DEFAULT_MARK = "<standard>"

        // Reasons a folder is refused (keys in the web strings file).
        const val SAME_FOLDER = "DATA_SAME_FOLDER"
        const val NOT_A_FOLDER = "NOT_A_FOLDER"
        const val NOT_WRITABLE = "DATA_NOT_WRITABLE"
        const val NOT_LOCAL = "DATA_NOT_LOCAL"
        const val INSIDE_DATA = "DATA_INSIDE"
        const val NOT_EMPTY = "DATA_NOT_EMPTY"

        /** What stays in [home] wherever the data is: these files, the lock and the logs. */
        val HOME_ONLY = setOf(
            POINTER_NAME, REQUEST_NAME, RESULT_NAME, "app.lock",
            AppPaths.OPEN_REQUEST_NAME, AppPaths.SCAN_REQUEST_NAME, "logs",
        )

        private fun sha256(p: Path): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(p).use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest()
        }
    }
}
