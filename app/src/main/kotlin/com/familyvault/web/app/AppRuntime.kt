package com.familyvault.web.app

import com.familyvault.web.core.AppPaths
import com.familyvault.web.core.SessionToken
import com.familyvault.web.server.FamilyVaultServer
import java.io.Closeable

/**
 * The running app without any windows: app data folders, single-instance lock, session token
 * and the web server on 127.0.0.1. The tray icon and browser are added by [main]; tests and
 * the packaged self-test use this class directly.
 */
class AppRuntime private constructor(
    val paths: AppPaths,
    private val instance: SingleInstance,
    val server: FamilyVaultServer,
    private val token: SessionToken,
) : Closeable {

    val port: Int get() = server.port

    /**
     * The address the browser opens. It holds a one-time launch code, never the session token:
     * the code works once, for two minutes, so an address left in the browser's history opens
     * nothing (Prompt 9). Never log it.
     */
    fun browserAddress(path: String = "/"): String = "http://127.0.0.1:$port$path?t=${server.context.launch.issue()}"

    fun watchOpenRequests(onScan: () -> Unit = {}, onRequest: () -> Unit) = instance.watchOpenRequests(onScan, onRequest)

    override fun close() {
        server.stop()
        instance.close()
    }

    sealed interface StartResult {
        data class Started(val runtime: AppRuntime) : StartResult
        /** Another copy is running; it has been asked to open the browser. */
        data object AlreadyRunning : StartResult
    }

    companion object {
        /** Applies a waiting data-folder move; returns the paths to use from now on. */
        fun moveDataIfAsked(paths: AppPaths): AppPaths {
            val location = com.familyvault.web.core.DataLocation(paths.home)
            if (location.pending() == null) return paths
            val outcome = location.applyPending(
                recycleFolder = familyvault.core.RecycleBin::moveFolderTo,
                recycleFile = familyvault.core.RecycleBin::moveTo,
                isLocalDrive = ::isLocalDrive,
            )
            return when (outcome) {
                com.familyvault.web.core.DataLocation.Outcome.MOVED,
                com.familyvault.web.core.DataLocation.Outcome.MOVED_OLD_KEPT -> location.paths().ensureCreated()
                else -> paths
            }
        }

        /** True for a drive of this PC (not a network drive). */
        fun isLocalDrive(p: java.nio.file.Path): Boolean {
            val root = p.toAbsolutePath().root?.toString() ?: return false
            return familyvault.core.HoldingArea.isLocalDrive(root)
        }

        /** [pickFolder]: the "Select folder" dialog, or null when no window can be shown. */
        /** [scheduled]: started by Windows' daily task; a copy already open is asked to scan instead of to open the browser. */
        fun start(paths: AppPaths = AppPaths.default(), pickFolder: (() -> java.io.File?)? = null, scheduled: Boolean = false): StartResult {
            paths.ensureCreated()
            // Prompt 9: an error no code caught goes to the log cleaned, never printed whole.
            CrashText.install()
            val instance = SingleInstance(paths)
            if (!instance.tryAcquire()) {
                if (scheduled) instance.requestScan() else instance.requestOpen()
                return StartResult.AlreadyRunning
            }
            try {
                // A move of the data folder the owner asked for in Settings: done now, while nothing
                // has opened a data file yet. On any problem the data stays where it was.
                val live = moveDataIfAsked(paths)
                // This is the only running copy: scratch files a cut-off read may have left behind
                // (parts of an opened PDF) are removed before any PDF is opened.
                runCatching {
                    familyvault.core.PdfScratch.clear()
                    familyvault.core.PdfReader.clearScratch()
                }
                val token = SessionToken.create()
                val server = FamilyVaultServer(live, token, pickFolder, extraChecks = listOf(CrashText.check()))
                server.start()
                return StartResult.Started(AppRuntime(live, instance, server, token))
            } catch (e: Exception) {
                instance.close()
                throw e
            }
        }
    }
}
