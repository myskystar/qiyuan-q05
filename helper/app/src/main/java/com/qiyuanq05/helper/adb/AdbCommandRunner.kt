package com.qiyuanq05.helper.adb

import java.io.IOException

data class NormalizedAdbAction(
    val rawLine: String,
    val displayCommand: String,
    val mode: Mode,
    val payload: String
) {
    enum class Mode {
        SHELL,
        DIRECT_SERVICE
    }
}

data class CommandExecutionItem(
    val command: String,
    val output: String,
    val isError: Boolean,
    val durationMs: Long
)

/**
 * Parses raw user-pasted ADB commands (single-line or multi-line), automatically stripping
 * desktop prefixes such as `adb shell `, `adb -s <serial> shell `, `./adb.exe shell `, etc.
 */
object AdbCommandRunner {

    private val ADB_SHELL_PREFIX = Regex(
        """^(?:\./|\.\\)?(?:adb(?:\.exe)?)\s+(?:(?:-s\s+\S+|-d|-e)\s+)*shell\s+""",
        RegexOption.IGNORE_CASE
    )
    private val ADB_DIRECT_PREFIX = Regex(
        """^(?:\./|\.\\)?(?:adb(?:\.exe)?)\s+(?:(?:-s\s+\S+|-d|-e)\s+)*""",
        RegexOption.IGNORE_CASE
    )

    fun parseCommands(rawInput: String): List<NormalizedAdbAction> {
        return rawInput.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { normalizeLine(it) }
            .toList()
    }

    internal fun normalizeLine(line: String): NormalizedAdbAction {
        val shellMatch = ADB_SHELL_PREFIX.find(line)
        if (shellMatch != null) {
            val shellCmd = line.substring(shellMatch.range.last + 1).trim()
                .removeSurrounding("\"")
            return NormalizedAdbAction(
                rawLine = line,
                displayCommand = shellCmd,
                mode = NormalizedAdbAction.Mode.SHELL,
                payload = shellCmd
            )
        }

        val directMatch = ADB_DIRECT_PREFIX.find(line)
        if (directMatch != null) {
            val rest = line.substring(directMatch.range.last + 1).trim()
            val lower = rest.lowercase()
            return when {
                lower == "root" -> NormalizedAdbAction(line, "adb root", NormalizedAdbAction.Mode.DIRECT_SERVICE, "root:")
                lower == "unroot" -> NormalizedAdbAction(line, "adb unroot", NormalizedAdbAction.Mode.DIRECT_SERVICE, "unroot:")
                lower == "remount" -> NormalizedAdbAction(line, "adb remount", NormalizedAdbAction.Mode.DIRECT_SERVICE, "remount:")
                lower == "reboot" -> NormalizedAdbAction(line, "adb reboot", NormalizedAdbAction.Mode.DIRECT_SERVICE, "reboot:")
                lower.startsWith("reboot ") -> {
                    val target = rest.substringAfter(' ').trim()
                    NormalizedAdbAction(line, "adb reboot $target", NormalizedAdbAction.Mode.DIRECT_SERVICE, "reboot:$target")
                }
                else -> NormalizedAdbAction(line, rest, NormalizedAdbAction.Mode.SHELL, rest)
            }
        }

        return NormalizedAdbAction(
            rawLine = line,
            displayCommand = line,
            mode = NormalizedAdbAction.Mode.SHELL,
            payload = line
        )
    }

    @Throws(IOException::class)
    fun execute(client: AdbClient, action: NormalizedAdbAction): CommandExecutionItem {
        val start = System.currentTimeMillis()
        return try {
            val output = when (action.mode) {
                NormalizedAdbAction.Mode.SHELL -> client.execShell(action.payload, timeoutMs = 60_000).trim()
                NormalizedAdbAction.Mode.DIRECT_SERVICE -> execDirectService(client, action.payload).trim()
            }
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            val looksError = output.contains("Exception", ignoreCase = true) ||
                output.contains("Failure", ignoreCase = true) ||
                output.contains("Permission denial", ignoreCase = true) ||
                output.contains("inaccessible or not found", ignoreCase = true)
            CommandExecutionItem(
                command = action.displayCommand,
                output = output.ifEmpty { "执行完成（无返回输出）" },
                isError = looksError,
                durationMs = elapsed
            )
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - start).coerceAtLeast(1L)
            CommandExecutionItem(
                command = action.displayCommand,
                output = e.message ?: "命令执行失败",
                isError = true,
                durationMs = elapsed
            )
        }
    }

    private fun execDirectService(client: AdbClient, service: String): String {
        val stream = client.openStream(service, timeoutMs = 15_000)
        val out = java.io.ByteArrayOutputStream()
        try {
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline) {
                val chunk = stream.readChunk(2_000)
                if (chunk == null) {
                    if (stream.isClosed) break
                    continue
                }
                if (chunk.isEmpty()) break
                out.write(chunk)
            }
        } finally {
            stream.close()
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
