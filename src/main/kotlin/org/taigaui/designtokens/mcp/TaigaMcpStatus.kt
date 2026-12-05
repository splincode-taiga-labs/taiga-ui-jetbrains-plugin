package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.impl.McpServerService
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.service
import com.intellij.openapi.util.SystemInfo
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import org.taigaui.designtokens.skills.taigaAgentHome
import org.taigaui.designtokens.skills.taigaAgentSkillPaths
import org.taigaui.designtokens.skills.taigaClaudeHome
import org.tomlj.Toml
import org.tomlj.TomlParseResult
import org.tomlj.TomlTable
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
    private val environment = System.getenv()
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
        val configs = listOf(root.resolve(".codex/config.toml"), codexHome.resolve("config.toml"))
        val stamps = configs.map(::configStamp)
        val previous = codexCache
        if (previous != null && previous.first == stamps) return previous.second
        val status = configs.firstNotNullOfOrNull { readCodexRegistration(it, name) } ?: McpRegistration.MISSING
        codexCache = stamps to status
        return status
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
    MISSING("no entry in IDE profile"),
    UNKNOWN("could not check"),
}

internal fun codexRegistration(
    config: TomlParseResult,
    name: String,
): McpRegistration? {
    val servers = config.get(listOf("mcp_servers")) as? TomlTable
    val server = servers?.get(listOf(name)) as? TomlTable
    return when {
        config.hasErrors() -> McpRegistration.UNKNOWN
        server == null -> null
        server.get(listOf("enabled")) == false -> McpRegistration.DISABLED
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
    config: Path,
    name: String,
): McpRegistration? =
    try {
        codexRegistration(Toml.parse(config), name)
    } catch (_: NoSuchFileException) {
        null
    } catch (_: IOException) {
        McpRegistration.UNKNOWN
    }
