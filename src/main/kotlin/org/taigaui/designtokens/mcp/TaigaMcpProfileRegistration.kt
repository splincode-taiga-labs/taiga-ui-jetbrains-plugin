package org.taigaui.designtokens.mcp

import com.intellij.execution.configurations.GeneralCommandLine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.tomlj.Toml
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal fun registerTaigaMcpProfile(
    client: TaigaMcpClient,
    profile: Path,
    project: Path,
    name: String,
    launcher: GeneralCommandLine,
): Boolean {
    val file = profile.resolve(if (client == TaigaMcpClient.CODEX) "config.toml" else ".claude.json")
    val args = launcher.parametersList.list.map(::JsonPrimitive)
    val environment = JsonObject(launcher.environment.mapValues { (_, value) -> JsonPrimitive(value) })
    return updateProfileFile(file) { current ->
        when (client) {
            TaigaMcpClient.CODEX -> addCodexProfileEntry(current, name, launcher.exePath, args, environment)
            TaigaMcpClient.CLAUDE ->
                addClaudeProfileEntry(
                    current,
                    project.toRealPath().toString(),
                    name,
                    buildJsonObject {
                        put("type", "stdio")
                        put("command", launcher.exePath)
                        put("args", JsonArray(args))
                        put("env", environment)
                    },
                )
        }
    }
}

private fun addCodexProfileEntry(
    current: String,
    name: String,
    command: String,
    args: List<JsonPrimitive>,
    environment: JsonObject,
): String? {
    val config = Toml.parse(current)
    check(!config.hasErrors()) { "The Codex profile contains invalid TOML." }
    if (config.get(listOf("mcp_servers", name)) != null) return null
    val updated =
        buildString {
            append(current)
            appendLine()
            appendLine("[mcp_servers.${JsonPrimitive(name)}]")
            appendLine("command = ${JsonPrimitive(command)}")
            appendLine("args = $args")
            val env = environment.entries.joinToString { (key, value) -> "${JsonPrimitive(key)} = $value" }
            appendLine("env = { $env }")
        }
    check(!Toml.parse(updated).hasErrors()) { "The Codex profile layout does not support adding a connection." }
    return updated
}

private fun addClaudeProfileEntry(
    current: String,
    project: String,
    name: String,
    entry: JsonObject,
): String? {
    val config =
        try {
            Json.parseToJsonElement(current.ifEmpty { "{}" }) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
    checkNotNull(config) { "The Claude Code profile contains invalid JSON." }
    val projects = config.nestedObject("projects")
    val key = projects.keys.firstOrNull { it.replace('\\', '/') == project.replace('\\', '/') } ?: project
    val settings = projects.nestedObject(key)
    val servers = settings.nestedObject("mcpServers")
    if (name in servers) return null
    val updated = JsonObject(settings + ("mcpServers" to JsonObject(servers + (name to entry))))
    val profile = JsonObject(config + ("projects" to JsonObject(projects + (key to updated))))
    return PROFILE_JSON.encodeToString(JsonObject.serializer(), profile) + "\n"
}

private fun JsonObject.nestedObject(key: String): JsonObject {
    val value = this[key] ?: return JsonObject(emptyMap())
    return checkNotNull(value as? JsonObject) { "The Claude Code profile has an unexpected layout." }
}

private fun updateProfileFile(
    file: Path,
    update: (String) -> String?,
): Boolean {
    check(Files.isDirectory(file.parent)) { "The selected agent profile directory is unavailable." }
    val target = if (Files.isSymbolicLink(file)) file.toRealPath() else file
    val current = readProfile(target)
    val updated = update(current.orEmpty()) ?: return false
    val temporary = Files.createTempFile(target.parent, ".taiga-mcp-", ".tmp")
    try {
        Files.writeString(temporary, updated)
        check(readProfile(target) == current) { "The agent profile changed during setup. Try again." }
        Files.move(temporary, target, ATOMIC_MOVE, REPLACE_EXISTING)
        return true
    } finally {
        Files.deleteIfExists(temporary)
    }
}

private fun readProfile(path: Path): String? =
    try {
        check(Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.notExists(path, NOFOLLOW_LINKS)) {
            "The selected agent configuration is unavailable."
        }
        Files.readString(path)
    } catch (_: NoSuchFileException) {
        null
    }

private val PROFILE_JSON = Json { prettyPrint = true }
