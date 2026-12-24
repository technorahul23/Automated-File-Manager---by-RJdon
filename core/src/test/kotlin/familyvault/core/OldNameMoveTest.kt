package familyvault.core

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** After the rename, the owner's Windows entries move to the new name and keep working. */
class OldNameMoveTest {

    @Test
    fun `start with Windows moves from the old name to the new one`() {
        val old = StartWithWindows.FakeRegistry().apply { value = "\"C:\\old\\RJ File Manager.exe\" --background" }
        val new = StartWithWindows.FakeRegistry()
        val exe = File("C:\\new\\Automated File Manager - by RJdon.exe")
        assertTrue(StartWithWindows.moveOldName(exe, old, new))
        assertNull(old.value)
        assertEquals(StartWithWindows.commandFor(exe), new.value)
    }

    @Test
    fun `nothing changes outside the installed app or without an old entry`() {
        val old = StartWithWindows.FakeRegistry().apply { value = "x" }
        val new = StartWithWindows.FakeRegistry()
        assertFalse(StartWithWindows.moveOldName(null, old, new))
        assertEquals("x", old.value)
        assertNull(new.value)
        assertTrue(StartWithWindows.moveOldName(File("a.exe"), StartWithWindows.FakeRegistry(), new))
        assertNull(new.value)
    }

    @Test
    fun `the daily task moves to the new name at the same hour`() {
        val dir = Files.createTempDirectory("fv-oldtask").toFile()
        try {
            val exe = File(dir, "Automated File Manager - by RJdon.exe").apply { writeText("stand-in") }
            val tasks = ScheduleChecks.FakeTasks()
            tasks.made[ScheduledScan.OLD_TASK_NAME] = ScheduledScan.taskXml(File(dir, "RJ File Manager.exe"), 9, java.time.LocalDate.now())
            val scan = ScheduledScan(dir, { exe }, tasks)
            assertTrue(scan.moveOldTask())
            assertNull(tasks.made[ScheduledScan.OLD_TASK_NAME])
            val state = scan.state()
            assertTrue(state.exists && state.pointsHere)
            assertEquals(9, state.hour)
        } finally {
            dir.deleteRecursively()
        }
    }
}
