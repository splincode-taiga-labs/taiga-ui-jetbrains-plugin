package org.taigaui.designtokens.mcp

import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.util.SystemProperties
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.HexFormat

internal enum class TaigaMcpClient(
    val displayName: String,
    val executableName: String,
) {
    CODEX("Codex", "codex"),
    CLAUDE("Claude Code", "claude"),
    ;

    fun addArguments(
        name: String,
        command: List<String>,
        environment: Map<String, String>,
    ): List<String> {
        val scope = if (this == CLAUDE) listOf("--scope", "local") else emptyList()
        val variables = environment.flatMap { (key, value) -> listOf("--env", "$key=$value") }
        return listOf("mcp", "add") + scope + name + variables + "--" + command
    }
}

internal fun taigaMcpConnectionName(
    projectPath: Path,
    port: Int,
): String {
    val project = projectPath.toAbsolutePath().normalize().toString()
    val hash = MessageDigest.getInstance("SHA-256").digest(project.toByteArray())
    return "taiga-webstorm-$port-${HexFormat.of().formatHex(hash, 0, 6)}"
}

internal fun claudeAlreadyHasMcpConnection(
    name: String,
    stderr: String,
    stdout: String,
): Boolean {
    val existing = "MCP server $name already exists in local config"
    return existing in stderr || existing in stdout
}

// Codex and Claude Code store user configuration outside the IDE's own configuration directory.
internal fun <T> withTaigaMcpClientConfigLock(
    indicator: ProgressIndicator,
    action: () -> T,
): T {
    val lockPath = Path.of(SystemProperties.getUserHome(), ".taiga-webstorm-mcp.lock")
    return FileChannel.open(lockPath, CREATE, WRITE, NOFOLLOW_LINKS).use { channel ->
        waitForClientConfigLock(channel, indicator).use { action() }
    }
}

private fun waitForClientConfigLock(
    channel: FileChannel,
    indicator: ProgressIndicator,
): FileLock {
    while (true) {
        indicator.checkCanceled()
        val lock = tryClientConfigLock(channel)
        if (lock != null) return lock
        Thread.sleep(100)
    }
}

private fun tryClientConfigLock(channel: FileChannel): FileLock? =
    try {
        channel.tryLock()
    } catch (_: OverlappingFileLockException) {
        null
    }
