package com.familyvault.web.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * The app's own data folder: %LOCALAPPDATA%\FamilyVaultWeb on Windows, unless the owner picked
 * another folder in Settings ([DataLocation]).
 *
 * [root] holds the data. [home] (the standard folder) holds what must stay in one known place
 * wherever the data is: the single-copy lock, the start requests, the logs and the note that
 * says where the data is. When the standard folder is used, both are the same.
 *
 * Folders to scan and the destination are always chosen by the owner (docs/SPEC.md section 2).
 */
class AppPaths(val root: Path, val home: Path = root) {
    val settings: Path = root.resolve("settings")
    val database: Path = root.resolve("database")
    val logs: Path = home.resolve("logs")

    /** Index of files in the Holding area. The Holding area itself lives on each drive. */
    val holdingIndex: Path = root.resolve("holding-index")

    val settingsFile: Path = settings.resolve("settings.json")
    val lockFile: Path = home.resolve("app.lock")

    /** A second start of the app creates this file; the running app then opens the browser. */
    val openRequestFile: Path = home.resolve(OPEN_REQUEST_NAME)

    /** Windows' daily task started the app while it was open: the running app then does the scan (Prompt 8). */
    val scanRequestFile: Path = home.resolve(SCAN_REQUEST_NAME)

    val folders: List<Path> get() = listOf(root, settings, database, logs, holdingIndex).distinct()

    /** Creates any missing folder and an empty settings file. Never deletes anything. */
    fun ensureCreated(): AppPaths {
        folders.forEach { Files.createDirectories(it) }
        if (!Files.exists(settingsFile)) {
            Files.writeString(settingsFile, "{\"version\":1}\n")
        }
        return this
    }

    fun existingFolderCount(): Int = folders.count { Files.isDirectory(it) }

    companion object {
        const val FOLDER_NAME = "FamilyVaultWeb"
        const val OPEN_REQUEST_NAME = "open.request"
        const val SCAN_REQUEST_NAME = "scan.request"

        /** Override for tests and the packaged self-test: -Dfv.dataDir=<folder>. */
        const val OVERRIDE_PROPERTY = "fv.dataDir"

        /** The data folder in use. Throws [DataLocation.Missing] when the owner's chosen folder is gone. */
        fun default(): AppPaths {
            System.getProperty(OVERRIDE_PROPERTY)?.takeIf { it.isNotBlank() }?.let {
                return AppPaths(Paths.get(it))
            }
            return DataLocation(standardHome()).paths()
        }

        /** %LOCALAPPDATA%\FamilyVaultWeb: the standard data folder, and always the [home]. */
        fun standardHome(): Path {
            val local = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                ?: Paths.get(System.getProperty("user.home"), "AppData", "Local").toString()
            return Paths.get(local, FOLDER_NAME)
        }
    }
}
