package com.familyvault.web.core

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@OptIn(ExperimentalPathApi::class)
class DataLocationTest {
    private val local: (Path) -> Boolean = { true }
    private val noBin: (File) -> Boolean = { false }

    private fun world(block: (home: Path, base: Path) -> Unit) {
        val base = Files.createTempDirectory("fv-dataloc").toRealPath()
        try {
            val home = base.resolve("standard")
            Files.createDirectories(home.resolve("keys"))
            Files.writeString(home.resolve("keys/k.bin"), "made up")
            block(home, base)
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun `the diagnostics move passes`() {
        assertEquals(DataLocationChecks.PARTS, DataLocationChecks.run())
    }

    @Test
    fun `a folder that already holds files, the same folder, or one inside the data is refused`() = world { home, base ->
        val loc = DataLocation(home)
        val full = Files.createDirectories(base.resolve("full/${AppPaths.FOLDER_NAME}"))
        Files.writeString(full.resolve("other.txt"), "x")
        assertEquals(DataLocation.NOT_EMPTY, loc.request(full.parent, local))
        assertEquals(DataLocation.INSIDE_DATA, loc.request(home, local))
        assertEquals(DataLocation.SAME_FOLDER, loc.request(null, local))
        assertEquals(DataLocation.NOT_LOCAL, loc.request(base, { false }))
        assertEquals(DataLocation.NOT_A_FOLDER, loc.request(base.resolve("nope"), local))
        assertEquals(null, loc.pending())
    }

    @Test
    fun `when the bin cannot take the old copy it stays and the screen is told where`() = world { home, base ->
        val loc = DataLocation(home)
        val picked = Files.createDirectories(base.resolve("picked"))
        assertEquals("", loc.request(picked, local))
        assertEquals(DataLocation.Outcome.MOVED_OLD_KEPT, loc.applyPending(noBin, noBin, local))
        assertEquals("made up", Files.readString(home.resolve("keys/k.bin")), "old copy kept, never deleted")
        assertEquals("made up", Files.readString(loc.current().resolve("keys/k.bin")))
        assertEquals(DataLocation.Outcome.MOVED_OLD_KEPT, loc.lastResult()?.outcome)
        assertEquals(home.toString(), loc.lastResult()?.oldFolder)
    }

    @Test
    fun `a move that cannot finish leaves the data where it was`() = world { home, base ->
        val loc = DataLocation(home)
        val picked = Files.createDirectories(base.resolve("picked"))
        assertEquals("", loc.request(picked, local))
        // Something fills the target before the next start: the move is not done.
        Files.createDirectories(picked.resolve(AppPaths.FOLDER_NAME))
        Files.writeString(picked.resolve("${AppPaths.FOLDER_NAME}/x.txt"), "x")
        assertEquals(DataLocation.Outcome.FAILED, loc.applyPending(noBin, noBin, local))
        assertEquals(home, loc.current())
        assertEquals("made up", Files.readString(home.resolve("keys/k.bin")))
        assertEquals(null, loc.pending())
    }

    @Test
    fun `a chosen folder that is gone stops the start instead of starting empty`() = world { home, base ->
        val loc = DataLocation(home)
        Files.writeString(loc.pointerFile, base.resolve("unplugged").toString())
        assertFailsWith<DataLocation.Missing> { loc.current() }
    }

    @Test
    fun `the lock, requests and logs stay in the standard folder`() = world { home, base ->
        val paths = AppPaths(base.resolve("elsewhere"), home)
        assertTrue(paths.lockFile.startsWith(home) && paths.logs.startsWith(home) && paths.openRequestFile.startsWith(home))
        assertTrue(paths.settingsFile.startsWith(base.resolve("elsewhere")))
    }
}
