package app.dbrowse

import app.dbrowse.shell.ProcessRunner
import app.dbrowse.shell.ShellOps
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercises the real process-spawning code against a fake `pm` script (Linux/macOS only). */
class ProcessRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun script(body: String): String {
        assumeTrue(File("/bin/sh").exists())
        val f = tmp.newFile("pm")
        f.writeText("#!/bin/sh\n$body\n")
        f.setExecutable(true)
        return f.absolutePath
    }

    @Test fun capturesOutputAndExitCode() {
        val pm = script("echo \"args: \$@\"; echo Success")
        val result = ShellOps(ProcessRunner(5), pm).uninstallForUser("app.vanadium.browser", 0)
        assertTrue(result.isSuccess)
        assertEquals("args: uninstall --user 0 app.vanadium.browser\nSuccess", result.output)
    }

    @Test fun reportsNonZeroExit() {
        val pm = script("echo 'Failure [DELETE_FAILED_DEVICE_POLICY_MANAGER]'; exit 1")
        val result = ShellOps(ProcessRunner(5), pm).uninstallForUser("app.vanadium.browser", 0)
        assertFalse(result.isSuccess)
        assertTrue(result.output.contains("Failure"))
    }

    @Test fun killsHungProcessAfterTimeout() {
        val pm = script("sleep 30")
        val started = System.nanoTime()
        val result = ShellOps(ProcessRunner(1), pm).listPackages(0, false)
        val seconds = (System.nanoTime() - started) / 1_000_000_000
        assertEquals(-1, result.exitCode)
        assertEquals("timed out", result.output)
        assertTrue("took $seconds s", seconds < 10)
    }

    @Test fun missingBinaryDoesNotThrow() {
        val result = ShellOps(ProcessRunner(5), "/nonexistent/pm").listPackages(0, false)
        assertFalse(result.isSuccess)
    }
}
