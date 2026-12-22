package org.taigaui.designtokens.cli

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.io.PrintStream
import java.nio.file.Path
import java.util.Properties
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    exitProcess(runCli(args.toList(), System.out, System.err))
}

internal fun runCli(
    args: List<String>,
    stdout: PrintStream,
    stderr: PrintStream,
    env: Map<String, String> = System.getenv(),
): Int {
    val json = "--json" in args.takeWhile { it != "--" }
    val result =
        try {
            runCommand(args, env)
        } catch (error: IllegalArgumentException) {
            cliError(2, "usage", error.message)
        } catch (error: IllegalStateException) {
            cliError(2, "usage", error.message)
        } catch (error: IOException) {
            cliError(3, "io_error", error.message)
        }

    when {
        json -> stdout.println(result.data)
        result.exitCode >= 2 && result.text != null -> stderr.println(result.text)
        else -> stdout.println(result.text ?: prettyJson.encodeToString(JsonObject.serializer(), result.data))
    }
    return result.exitCode
}

private fun runCommand(
    args: List<String>,
    env: Map<String, String>,
): CliResponse {
    val flags = args.takeWhile { it != "--" }
    return when {
        flags.isEmpty() || "--help" in flags -> CliResponse(buildJsonObject { put("help", help) }, text = help)
        args.filterNot { it == "--json" || it == "--offline" } == listOf("--version") -> {
            val version = Properties()
            TaigaCli::class.java.getResourceAsStream("/taiga-cli.properties")?.use(version::load)
            val value = version.getProperty("version", "dev")
            CliResponse(buildJsonObject { put("version", value) }, text = value)
        }
        else -> {
            val settings = CliArguments.parse(args)
            val cache =
                settings.cacheDirectory
                    ?: env["TAIGA_CACHE_DIR"]?.takeIf(String::isNotBlank)?.let(Path::of)
                    ?: defaultCacheDirectory(env)
            TaigaCli(settings, cache).execute()
        }
    }
}

private fun defaultCacheDirectory(env: Map<String, String>): Path {
    val userCache =
        sequenceOf(env["XDG_CACHE_HOME"], env["LOCALAPPDATA"])
            .filterNotNull()
            .filter(String::isNotBlank)
            .map(Path::of)
            .firstOrNull(Path::isAbsolute)
            ?: Path.of(System.getProperty("user.home"), ".cache")
    return userCache.resolve("taiga-ui-companion")
}

internal data class CliResponse(
    val data: JsonObject,
    val exitCode: Int = 0,
    val text: String? = null,
)

internal fun cliError(
    code: Int,
    category: String,
    reason: String?,
): CliResponse {
    val message = reason ?: "Taiga UI could not complete this operation."
    return CliResponse(
        buildJsonObject {
            put("error", category)
            put("message", message)
        },
        code,
        message,
    )
}

private val prettyJson = Json { prettyPrint = true }

private val help =
    buildString {
        appendLine("Taiga UI developer intelligence")
        appendLine()
        appendLine("Usage: taiga [OPTIONS] COMMAND")
        CliCommand.entries.forEach { appendLine("  ${it.usage}") }
        appendLine()
        appendLine("  --project PATH     Angular/Nx app directory or source file (default: current directory)")
        appendLine("  --version VERSION Documentation version (4, 5 or an exact release); alone prints CLI version")
        appendLine("  --json             Output one JSON object, including structured errors")
        appendLine("  --compact          Omit generic guides from context")
        appendLine("  --offline          Block network requests, including cache update")
        appendLine("  --cdn              Search the cached CDN catalog with icons search")
        appendLine("  --limit COUNT      Search result limit (1–50, default: 20)")
        appendLine("  --cache-dir PATH   Use a specific catalog cache")
        append("  --help             Show help")
    }
