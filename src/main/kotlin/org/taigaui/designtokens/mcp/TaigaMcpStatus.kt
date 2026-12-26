package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.impl.McpServerService
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import org.taigaui.designtokens.skills.bundledTaigaSkillNames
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
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

@Service(Service.Level.PROJECT)
internal class TaigaMcpSessionStatus(
    private val scope: CoroutineScope,
) {
    val id: String = UUID.randomUUID().toString()
    val successfulCall = AtomicBoolean()

    suspend fun <T> whileOpen(action: suspend () -> T): T {
        // Keep the MCP call's context, but let the project service own its lifetime.
        val call = scope.async(currentCoroutineContext().minusKey(Job)) { action() }

        return try {
            call.await()
        } finally {
            // Cancellation of the requesting client must also stop the project-owned call.
            if (!call.isCompleted) {
                withContext(NonCancellable) {
                    call.cancelAndJoin()
                }
            }
        }
    }
}

internal class TaigaMcpStatusReader(
    private val ideProject: Project?,
    private val serverAvailable: Boolean,
) {
    private val project = ideProject?.basePath?.let(Path::of)
    private val profiles = service<TaigaMcpProfiles>()
    private val environment = System.getenv()
    private val home = taigaAgentHome(environment, SystemInfo.isWindows)
    private val systemDirectory = PathManager.getSystemDir()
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
    private var codexCache: Pair<List<Pair<Path, Pair<FileTime, Long>?>>, McpRegistration>? = null
    private var claudeCache: Pair<Pair<Path, Pair<FileTime, Long>?>, McpRegistration>? = null

    fun lines(paths: Map<String, Path>): List<String> {
        val name = projectName
        val root = project
        val codex = if (name == null || root == null) null else codexStatus(root, name)
        val claude = if (name == null || root == null) null else claudeStatus(root, name)
        return listOf(
            "WebStorm MCP · ${serverStatus()}",
            agentLine(TaigaMcpClient.CODEX, codex, paths.getValue("shared")),
            agentLine(TaigaMcpClient.CLAUDE, claude, paths.getValue("claude-code")),
        )
    }

    fun skillPaths(): Map<String, Path> {
        val claudeHome =
            profiles.directory(TaigaMcpClient.CLAUDE) ?: taigaClaudeHome(environment, home, systemDirectory)
        return taigaAgentSkillPaths(home, claudeHome)
    }

    private fun agentLine(
        client: TaigaMcpClient,
        registration: McpRegistration?,
        skillPath: Path,
    ): String {
        val names = bundledTaigaSkillNames
        val installed = names.count { Files.isRegularFile(skillPath.resolve(it).resolve("SKILL.md")) }
        val mcp = registration?.label ?: "open a project"
        return "${client.displayName} · Global skills $installed/${names.size} · MCP $mcp"
    }

    private fun serverStatus(): String =
        when {
            !serverAvailable -> "Unavailable"
            !service<TaigaDesignTokensSettings>().exposeMcpTools -> "Taiga tools disabled"
            else -> runningMcpServerStatus(ideProject?.service<TaigaMcpSessionStatus>()?.successfulCall?.get() == true)
        }

    private fun codexStatus(
        root: Path,
        name: String,
    ): McpRegistration {
        val profile = profiles.directory(TaigaMcpClient.CODEX) ?: codexHome
        val configs = listOf(root.resolve(".codex/config.toml"), profile.resolve("config.toml"))
        val stamps = configs.map { it to configStamp(it) }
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
        val file = profiles.directory(TaigaMcpClient.CLAUDE)?.resolve(".claude.json") ?: claudeConfig
        val stamp = file to configStamp(file)
        val previous = claudeCache
        if (previous != null && previous.first == stamp) return previous.second
        return readClaudeStatus(root, name, file).also { claudeCache = stamp to it }
    }

    private fun readClaudeStatus(
        root: Path,
        name: String,
        file: Path,
    ): McpRegistration =
        try {
            val realPath = runCatching { root.toRealPath() }.getOrDefault(root)
            val config = Json.parseToJsonElement(Files.readString(file)) as? JsonObject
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
    MISSING("no entry in profile"),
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
    val projects = config["projects"] as? JsonObject
    val normalized = paths.map { it.replace('\\', '/') }.toSet()
    val matching =
        projects
            ?.entries
            ?.firstOrNull { (path, value) ->
                path.replace('\\', '/') in normalized &&
                    ((value as? JsonObject)?.get("mcpServers") as? JsonObject)?.get(name) is JsonObject
            }?.value as? JsonObject

    // Claude Code records per-project MCP toggles separately from the server definitions.
    val disabled = matching?.get("disabledMcpServers")
    return when {
        matching == null -> McpRegistration.MISSING
        disabled != null && disabled !is JsonArray -> McpRegistration.UNKNOWN
        disabled is JsonArray && disabled.any { it !is JsonPrimitive || !it.isString } ->
            McpRegistration.UNKNOWN
        (disabled as? JsonArray)?.any { (it as JsonPrimitive).content == name } == true ->
            McpRegistration.DISABLED
        else -> McpRegistration.CONFIGURED
    }
}

private fun runningMcpServerStatus(successfulCall: Boolean): String =
    try {
        when {
            !McpServerService.getInstance().isRunning -> "Server stopped"
            successfulCall -> "Server running · Taiga tool called this IDE session"
            else -> "Server running · No Taiga call observed"
        }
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
