package familyvault.core

import com.familyvault.web.core.SelfTest
import com.familyvault.web.core.SelfTestResult
import com.familyvault.web.core.selfTest
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File
import java.nio.file.Files

/**
 * "Start with Windows" (Prompt 10). Off until the owner switches it on in Settings. On means one
 * value, "Automated File Manager - by RJdon", under this Windows user's
 * `HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Run`. It starts the installed
 * app with [FLAG]: the tray icon only, no browser window. No raised rights, no other user.
 * The uninstaller removes the value ([removeAny]).
 */
class StartWithWindows(
    /** The installed app's program; null when this is not the installed app (tests, a developer build). */
    private val exe: () -> File? = { ScheduledScan.installedExe() },
    private val registry: Registry = WindowsRun,
) {
    /** The one registry value this feature reads and writes. */
    interface Registry {
        fun read(): String?
        fun write(command: String): Boolean
        fun remove(): Boolean
    }

    /** [on]: the value is there. [pointsHere]: it starts this copy of the app. [canSet]: this is the installed app. */
    class State(val on: Boolean, val pointsHere: Boolean, val canSet: Boolean)

    fun state(): State {
        val command = runCatching { registry.read() }.getOrNull()
        val program = exe()
        return State(command != null, program != null && command == commandFor(program), program != null)
    }

    /** Empty when done; else why not. Switching off always works, also outside the installed app. */
    fun set(on: Boolean): String {
        if (!on) return if (removeAny(registry)) "" else NOT_CHANGED
        val program = exe() ?: return ScheduledScan.NOT_INSTALLED
        val command = commandFor(program)
        val ok = runCatching { registry.write(command) && registry.read() == command }.getOrDefault(false)
        return if (ok) "" else NOT_CHANGED
    }

    /** A registry value under this user's Run key. */
    open class RunValue(private val name: String) : Registry {
        override fun read(): String? =
            if (Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, RUN_KEY, name)) {
                Advapi32Util.registryGetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, name)
            } else {
                null
            }

        override fun write(command: String): Boolean {
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, name, command)
            return true
        }

        override fun remove(): Boolean {
            Advapi32Util.registryDeleteValue(WinReg.HKEY_CURRENT_USER, RUN_KEY, name)
            return true
        }
    }

    /** The one registry value this feature reads and writes. */
    object WindowsRun : RunValue(VALUE_NAME)

    /** The value the app wrote under its old name; only moved to the new name, or removed. */
    object OldWindowsRun : RunValue(OLD_VALUE_NAME)

    /** Keeps the value in memory, for the tests and Diagnostics. */
    class FakeRegistry : Registry {
        var value: String? = null
        override fun read() = value
        override fun write(command: String): Boolean { value = command; return true }
        override fun remove(): Boolean { value = null; return true }
    }

    companion object {
        const val FLAG = "--background"
        const val VALUE_NAME = "Automated File Manager - by RJdon"
        /** The name before the app was renamed. */
        const val OLD_VALUE_NAME = "RJ File Manager"
        const val RUN_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Run"
        const val NOT_CHANGED = "NOT_CHANGED"

        fun commandFor(exe: File): String = "\"${exe.path}\" $FLAG"

        /** Removes the value, whatever program it names. True when it is gone (or was never there). */
        fun removeAny(registry: Registry = WindowsRun): Boolean =
            runCatching { registry.read() == null || (registry.remove() && registry.read() == null) }.getOrDefault(false)

        /**
         * After the rename: a value the app wrote under its old name is moved to the new name, so
         * the owner's choice is kept. It then starts [exe] (this copy). Nothing happens when there
         * is no old value, or outside the installed app ([exe] null). True when nothing is left
         * under the old name.
         */
        fun moveOldName(exe: File?, old: Registry = OldWindowsRun, new: Registry = WindowsRun): Boolean = runCatching {
            if (old.read() == null) return@runCatching true
            if (exe == null) return@runCatching false
            val command = commandFor(exe)
            new.write(command) && new.read() == command && old.remove() && old.read() == null
        }.getOrDefault(false)

        /**
         * Diagnostics line "startWithWindows" (counts only), on a stand-in registry and a stand-in
         * program, never the real ones: off at first; on writes one value that starts the app in
         * the tray; off removes it; outside the installed app it is refused and nothing is
         * written. Should be 4 of 4.
         */
        fun check(): SelfTest = selfTest("startWithWindows") {
            val dir = Files.createTempDirectory("fv-diag-startup").toFile()
            try {
                val exe = File(dir, "Automated File Manager - by RJdon.exe").apply { writeText("stand-in") }
                val reg = FakeRegistry()
                val startup = StartWithWindows({ exe }, reg)
                var passed = 0
                if (!startup.state().on && reg.value == null) passed++
                if (startup.set(true).isEmpty() && startup.state().let { it.on && it.pointsHere } && reg.value == "\"${exe.path}\" $FLAG") passed++
                if (startup.set(false).isEmpty() && !startup.state().on && reg.value == null) passed++
                val notInstalled = StartWithWindows({ null }, reg)
                if (notInstalled.set(true) == ScheduledScan.NOT_INSTALLED && reg.value == null && !notInstalled.state().canSet) passed++
                SelfTestResult("startWithWindows", passed == 4, passed.toLong(), 4)
            } finally {
                dir.deleteRecursively()
            }
        }
    }
}
