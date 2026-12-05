package org.taigaui.designtokens.mcp

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.mcpserver.impl.McpServerService
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.service
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import org.taigaui.designtokens.skills.taigaAgentHome
import org.taigaui.designtokens.skills.taigaAgentSkillPaths
import org.taigaui.designtokens.skills.taigaClaudeHome
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime

internal class TaigaMcpStatusReader(
    private val project: Path?,
    private val serverAvailable: Boolean,
) {
    private val environment = EnvironmentUtil.getEnvironmentMap()
    private val home = taigaAgentHome(environment, SystemInfo.isWindows)
    private val systemDirectory = PathManager.getSystemDir()
    private val skillPaths = taigaAgentSkillPaths(home, taigaClaudeHome(environment, home, systemDirectory))
    private val projectName = project?.let { taigaMcpConnectionName(it, PathManager.getConfigDir()) }
    private val cliDirectory = project ?: systemDirectory
    private val codexHome =
        environment["CODEX_HOME"]?.takeIf(String::isNotBlank)?.let(cliDirectory::resolve)
            ?: home.resolve(".codex")
    private val claudeConfig =
        environment["CLAUDE_CONFIG_DIR"]
            ?.takeIf(String::isNotBlank)
            ?.let { taigaClaudeHome(environment, home, cliDirectory).resolve(".claude.json") }
            ?: home.resolve(".claude.json")
    private var codexCache: Pair<List<Pair<FileTime, Long>?>, McpRegistration>? = null
    private var claudeCache: Pair<Pair<FileTime, Long>?, McpRegistration>? = null

    fun lines(): List<String> {
        val name = projectName
        val root = project
        val codex = if (name == null || root == null) null else codexStatus(root, name)
        val claude = if (name == null || root == null) null else claudeStatus(root, name)
        return listOf(
            "WebStorm MCP · ${serverStatus()}",
            agentLine(TaigaMcpClient.CODEX, codex),
            agentLine(TaigaMcpClient.CLAUDE, claude),
        )
    }

    private fun agentLine(
        client: TaigaMcpClient,
        registration: McpRegistration?,
    ): String {
        val agent = if (client == TaigaMcpClient.CODEX) "codex" else "claude-code"
        val skill = if (Files.isRegularFile(skillPaths.getValue(agent).resolve("SKILL.md"))) "installed" else "missing"
        val mcp = registration?.label ?: "open a project"
        return "${client.displayName} · Global skill $skill · MCP $mcp"
    }

    private fun serverStatus(): String =
        when {
            !serverAvailable -> "Unavailable"
            !service<TaigaDesignTokensSettings>().exposeMcpTools -> "Taiga tools disabled"
            else -> runningMcpServerStatus()
        }

    private fun codexStatus(
        root: Path,
        name: String,
    ): McpRegistration {
        val stamps =
            listOf(configStamp(codexHome.resolve("config.toml")), configStamp(root.resolve(".codex/config.toml")))
        val previous = codexCache
        if (previous != null && previous.first == stamps) return previous.second
        return readCodexRegistration(root, name).also { codexCache = stamps to it }
    }

    private fun claudeStatus(
        root: Path,
        name: String,
    ): McpRegistration {
        val stamp = configStamp(claudeConfig)
        val previous = claudeCache
        if (previous != null && previous.first == stamp) return previous.second
        return readClaudeStatus(root, name).also { claudeCache = stamp to it }
    }

    private fun readClaudeStatus(
        root: Path,
        name: String,
    ): McpRegistration =
        try {
            val realPath = runCatching { root.toRealPath() }.getOrDefault(root)
            val config = Json.parseToJsonElement(Files.readString(claudeConfig)) as? JsonObject
            claudeRegistration(config, setOf(root.toString(), realPath.toString()), name)
        } catch (_: NoSuchFileException) {
            McpRegistration.MISSING
        } catch (_: IOException) {
            McpRegistration.UNKNOWN
        } catch (_: SerializationException) {
            McpRegistration.UNKNOWN
        }
}

internal enum class McpRegistration(
    val label: String,
) {
    CONFIGURED("configured"),
    DISABLED("disabled in agent"),
    MISSING("no Taiga connection"),
    UNKNOWN("could not check"),
}

internal fun codexRegistration(
    servers: JsonArray,
    name: String,
): McpRegistration {
    val server = servers.filterIsInstance<JsonObject>().firstOrNull { it["name"] == JsonPrimitive(name) }
    return when {
        server == null -> McpRegistration.MISSING
        server["enabled"] == JsonPrimitive(false) -> McpRegistration.DISABLED
        else -> McpRegistration.CONFIGURED
    }
}

internal fun claudeRegistration(
    config: JsonObject?,
    paths: Set<String>,
    name: String,
): McpRegistration {
    if (config == null) return McpRegistration.UNKNOWN
    val projects = config["projects"] as? JsonObject ?: return McpRegistration.MISSING
    val normalized = paths.map { it.replace('\\', '/') }.toSet()
    val configured =
        projects.any { (path, value) ->
            val servers = (value as? JsonObject)?.get("mcpServers") as? JsonObject
            path.replace('\\', '/') in normalized && servers?.get(name) is JsonObject
        }
    return if (configured) McpRegistration.CONFIGURED else McpRegistration.MISSING
}

private fun runningMcpServerStatus(): String =
    try {
        if (McpServerService.getInstance().isRunning) "Server running" else "Server stopped"
    } catch (_: LinkageError) {
        "Unavailable"
    }

private fun configStamp(path: Path): Pair<FileTime, Long>? =
    try {
        val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
        attributes.lastModifiedTime() to attributes.size()
    } catch (_: IOException) {
        null
    }

private fun readCodexRegistration(
    root: Path,
    name: String,
): McpRegistration {
    val executable = PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS("codex") ?: return McpRegistration.UNKNOWN
    return try {
        val command =
            GeneralCommandLine(
                executable.absolutePath,
                "mcp",
                "list",
                "--json",
            ).withWorkDirectory(root.toFile())
        val handler = CapturingProcessHandler(command).apply { setShouldDestroyProcessRecursively(true) }
        val result = handler.runProcess(2_000)
        val servers = if (result.isTimeout || result.exitCode != 0) null else Json.parseToJsonElement(result.stdout)
        if (servers is JsonArray) codexRegistration(servers, name) else McpRegistration.UNKNOWN
    } catch (_: ExecutionException) {
        McpRegistration.UNKNOWN
    } catch (_: SerializationException) {
        McpRegistration.UNKNOWN
    }
}
