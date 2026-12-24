package com.familyvault.web.core

import java.io.File
import java.nio.file.Files

/**
 * Diagnostics line for "Where your data is kept". Made-up data in temporary folders only; the
 * real data folder is never touched. Counts only (rule 5):
 * - dataFolderMove: a move to a picked folder, then back to the standard folder. Each way:
 *   asked for, done, every file there and the same, the old copy in a stand-in Recycle Bin,
 *   the logs left in the standard folder (10 of 10).
 */
object DataLocationChecks {
    const val PARTS = 10L

    fun run(): Long {
        val base = Files.createTempDirectory("fv-diag-dataloc").toRealPath()
        try {
            val home = base.resolve("standard")
            val picked = Files.createDirectories(base.resolve("picked"))
            val bin = Files.createDirectories(base.resolve("bin")).toFile()
            val files = mapOf("settings/settings.json" to "{\"version\":1}", "keys/made-up.bin" to "made up words", "index.db" to "x".repeat(70_000))
            files.forEach { (name, text) -> home.resolve(name).also { Files.createDirectories(it.parent) }.let { Files.writeString(it, text) } }
            Files.createDirectories(home.resolve("logs"))
            Files.writeString(home.resolve("logs/app.log"), "log")

            var n = 0L
            fun ok(b: Boolean) { if (b) n++ }
            val toBin: (File) -> Boolean = { f -> f.renameTo(File(bin, "${System.nanoTime()}-${f.name}")) }
            val loc = DataLocation(home)

            // There.
            ok(loc.request(picked) { true }.isEmpty())
            ok(loc.applyPending(toBin, toBin) { true } == DataLocation.Outcome.MOVED)
            val there = picked.resolve(AppPaths.FOLDER_NAME)
            ok(loc.current() == there && files.all { (k, v) -> Files.readString(there.resolve(k)) == v })
            ok(files.keys.none { Files.exists(home.resolve(it)) } && (bin.list()?.size ?: 0) >= 3)
            ok(Files.exists(home.resolve("logs/app.log")) && !Files.exists(there.resolve("logs")))

            // And back.
            ok(loc.request(null) { true }.isEmpty())
            ok(loc.applyPending(toBin, toBin) { true } == DataLocation.Outcome.MOVED)
            ok(loc.current() == home && files.all { (k, v) -> Files.readString(home.resolve(k)) == v })
            ok(!Files.exists(there) && !Files.exists(loc.pointerFile))
            ok(Files.exists(home.resolve("logs/app.log")) && loc.pending() == null)
            return n
        } finally {
            base.toFile().deleteRecursively()
        }
    }

    fun move() = selfTest("dataFolderMove") {
        val n = run()
        SelfTestResult("dataFolderMove", n == PARTS, n, PARTS)
    }
}
