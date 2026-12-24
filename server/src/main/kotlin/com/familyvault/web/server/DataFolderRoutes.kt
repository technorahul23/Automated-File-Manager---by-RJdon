package com.familyvault.web.server

import com.familyvault.web.core.DataLocation
import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

// Settings, "Where your data is kept": the owner may keep the app's data (settings, members,
// search index, keys) in a folder of their choice. The move itself happens at the next start
// (DataLocation.applyPending). Folders appear on screen only, never in a log or report (rule 5).

@Serializable
data class DataFolderDto(
    /** The folder the data is in now. */
    val folder: String,
    val isStandard: Boolean,
    /** The folder a move is waiting for ("" when none); [pendingStandard] for the standard folder. */
    val pending: String,
    val pendingStandard: Boolean,
    /** What the last move did ("" when nothing to show) and, when kept, where the old copy is. */
    val last: String,
    val oldFolder: String,
    val canPick: Boolean,
)

/** Routes under /api/data-folder. They pass the same request checks as every other route (rule 7). */
class DataFolderApi(private val ctx: ServerContext) {
    private val location = DataLocation(ctx.paths.home)
    private val picking = AtomicBoolean(false)

    private fun state(): DataFolderDto {
        val pending = location.pending()
        val last = location.lastResult()?.takeIf { it.outcome != DataLocation.Outcome.NONE }
        return DataFolderDto(
            folder = ctx.paths.root.toString(),
            isStandard = ctx.paths.root.toAbsolutePath().normalize() == ctx.paths.home.toAbsolutePath().normalize(),
            pending = pending?.toString().orEmpty(),
            pendingStandard = pending != null && pending == location.home,
            last = last?.outcome?.name.orEmpty(),
            oldFolder = last?.oldFolder.orEmpty(),
            canPick = ctx.pickFolder != null,
        )
    }

    private fun isLocalDrive(p: Path): Boolean {
        val root = p.toAbsolutePath().root?.toString() ?: return false
        return familyvault.core.HoldingArea.isLocalDrive(root)
    }

    fun install(route: Route) = with(route) {
        get("/api/data-folder") { call.send(io { state() }) }
        // The folder is always picked on the PC with the folder window; the page never sends one.
        post("/api/data-folder/pick") {
            val dialog = ctx.pickFolder ?: return@post call.send(OkDto(false, "NO_PICKER"))
            if (!picking.compareAndSet(false, true)) return@post call.send(OkDto(false, "BUSY"))
            try {
                val folder = io { dialog() } ?: return@post call.send(OkDto(false, "CANCELLED"))
                val refused = io { location.request(folder.toPath(), ::isLocalDrive) }
                call.send(OkDto(refused.isEmpty(), refused))
            } finally {
                picking.set(false)
            }
        }
        post("/api/data-folder/standard") {
            val refused = io { location.request(null, ::isLocalDrive) }
            call.send(OkDto(refused.isEmpty(), refused))
        }
        post("/api/data-folder/cancel") { call.send(OkDto(io { location.cancel(); true })) }
        post("/api/data-folder/seen") { call.send(OkDto(io { location.clearResult(); true })) }
    }

    private suspend fun <T> io(work: suspend () -> T): T = withContext(Dispatchers.IO) { work() }

    private suspend inline fun <reified T : Any> ApplicationCall.send(body: T) {
        response.header(HttpHeaders.CacheControl, "no-store")
        respond(body)
    }
}
