package app.dbrowse.shell

import java.util.concurrent.TimeUnit

data class CommandResult(val exitCode: Int, val output: String) {
    val isSuccess: Boolean get() = exitCode == 0

    /** Wire format used over the AIDL boundary: "<exit code>\n<output>". */
    fun encode(): String = "$exitCode\n$output"

    companion object {
        fun decode(encoded: String?): CommandResult {
            if (encoded == null) return CommandResult(-1, "no response")
            val split = encoded.indexOf('\n')
            val code = (if (split < 0) encoded else encoded.substring(0, split)).trim().toIntOrNull()
                ?: return CommandResult(-1, "malformed response")
            return CommandResult(code, if (split < 0) "" else encoded.substring(split + 1))
        }
    }
}

fun interface CommandRunner {
    fun run(args: List<String>): CommandResult
}

/** Runs a fixed argument vector (never through a shell) with a hard timeout. */
class ProcessRunner(private val timeoutSeconds: Long = 30) : CommandRunner {
    override fun run(args: List<String>): CommandResult {
        return try {
            val process = ProcessBuilder(args).redirectErrorStream(true).start()
            val out = StringBuilder()
            val reader = Thread {
                process.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(1024)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        if (out.length < MAX_OUTPUT) out.append(buf, 0, n)
                    }
                }
            }.apply { isDaemon = true; start() }

            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return CommandResult(-1, "timed out")
            }
            reader.join(2_000)
            CommandResult(process.exitValue(), out.toString().take(MAX_OUTPUT).trim())
        } catch (e: Exception) {
            CommandResult(-1, e.javaClass.simpleName)
        }
    }

    private companion object {
        const val MAX_OUTPUT = 8 * 1024
    }
}

/**
 * The only operations the privileged helper can perform. Pure JVM so it can be unit-tested
 * with a fake [CommandRunner].
 */
class ShellOps(
    private val runner: CommandRunner,
    private val pm: String = "/system/bin/pm",
) {
    fun uninstallForUser(packageName: String, userId: Int, keepData: Boolean = false): CommandResult =
        guard(packageName, userId) ?: runner.run(
            buildList {
                add(pm)
                add("uninstall")
                if (keepData) add("-k")
                add("--user")
                add(userId.toString())
                add(packageName)
            },
        )

    fun installExisting(packageName: String, userId: Int): CommandResult =
        guard(packageName, userId)
            ?: runner.run(listOf(pm, "install-existing", "--user", userId.toString(), packageName))

    fun disableForUser(packageName: String, userId: Int): CommandResult =
        guard(packageName, userId)
            ?: runner.run(listOf(pm, "disable-user", "--user", userId.toString(), packageName))

    fun enableForUser(packageName: String, userId: Int): CommandResult =
        guard(packageName, userId)
            ?: runner.run(listOf(pm, "enable", "--user", userId.toString(), packageName))

    fun listDisabledPackages(userId: Int): CommandResult {
        if (userId < 0) return CommandResult(-1, "invalid user id")
        return runner.run(listOf(pm, "list", "packages", "-d", "--user", userId.toString()))
    }

    fun listPackages(userId: Int, includeUninstalled: Boolean): CommandResult {
        if (userId < 0) return CommandResult(-1, "invalid user id")
        val args = mutableListOf(pm, "list", "packages", "--user", userId.toString())
        if (includeUninstalled) args += "-u"
        return runner.run(args)
    }

    private fun guard(packageName: String, userId: Int): CommandResult? = when {
        userId < 0 -> CommandResult(-1, "invalid user id")
        !PackageNames.isValid(packageName) -> CommandResult(-1, "invalid package name")
        packageName in PackageNames.CRITICAL -> CommandResult(-1, "refusing to touch a protected package")
        else -> null
    }
}
