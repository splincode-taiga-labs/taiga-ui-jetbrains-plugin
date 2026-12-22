package org.taigaui.designtokens.cli

import java.nio.file.Path

internal enum class CliCommand(
    val words: String,
    val valueLabel: String? = null,
    val supportsVersion: Boolean = false,
    val supportsLimit: Boolean = false,
) {
    SEARCH("search", "[QUERY]", supportsVersion = true, supportsLimit = true),
    API("api", "NAME", supportsVersion = true),
    EXAMPLES("examples", "NAME", supportsVersion = true),
    INSPECT("inspect-project"),
    CONTEXT("context", supportsVersion = true),
    DOCTOR("doctor"),
    VALIDATE("validate", "[packages]"),
    TEMPLATES("templates", supportsLimit = true),
    TOKENS("tokens search", "[QUERY]", supportsLimit = true),
    ICONS("icons search", "[QUERY]", supportsLimit = true),
    MIGRATION("migration inspect"),
    CACHE_STATUS("cache status", "[documentation|icons|all]", supportsVersion = true),
    CACHE_UPDATE("cache update", "[documentation|icons|all]", supportsVersion = true),
    ;

    val usage: String
        get() = listOfNotNull(words, valueLabel).joinToString(" ")
}

internal data class CliArguments(
    val command: CliCommand,
    val value: String,
    val project: Path,
    val version: String?,
    val limit: Int,
    val offline: Boolean,
    val cdn: Boolean,
    val cacheDirectory: Path?,
    val compact: Boolean,
) {
    companion object {
        fun parse(args: List<String>): CliArguments {
            val words = mutableListOf<String>()
            val flags = mutableMapOf<String, String>()
            var index = 0
            while (index < args.size) {
                val argument = args[index++]
                when {
                    argument == "--" -> {
                        words.addAll(args.drop(index))
                        break
                    }
                    argument in VALUE_FLAGS -> {
                        val value = args.getOrNull(index++)?.takeUnless { it.startsWith("--") }
                        require(!value.isNullOrBlank()) { "Missing value for $argument." }
                        require(flags.put(argument, value) == null) { "Repeated option $argument." }
                    }
                    argument in SWITCH_FLAGS -> flags[argument] = "true"
                    argument.startsWith("--") -> error("Unknown option $argument.")
                    else -> words.add(argument)
                }
            }
            return from(words, flags)
        }

        private fun from(
            words: List<String>,
            flags: Map<String, String>,
        ): CliArguments {
            val command =
                CliCommand.entries.firstOrNull {
                    val prefix = it.words.split(' ')
                    words.take(prefix.size) == prefix
                }
            checkNotNull(command) { "Unknown command. Run taiga --help." }
            val values = words.drop(command.words.split(' ').size)
            validate(command, flags, values)
            return CliArguments(
                command,
                values.singleOrNull().orEmpty(),
                Path.of(flags["--project"] ?: "."),
                flags["--version"],
                flags["--limit"]?.toInt() ?: 20,
                "--offline" in flags,
                "--cdn" in flags,
                flags["--cache-dir"]?.let(Path::of),
                "--compact" in flags,
            )
        }

        private fun validate(
            command: CliCommand,
            flags: Map<String, String>,
            values: List<String>,
        ) {
            val count =
                when (command.valueLabel) {
                    null -> 0..0
                    "NAME" -> 1..1
                    else -> 0..1
                }
            require(values.size in count && values.all { it.isNotBlank() && it.length <= 150 }) {
                "Usage: taiga ${command.usage}. Use at most 150 characters for a name or query."
            }
            flags["--version"]?.let {
                require(command.supportsVersion && VERSION.matches(it)) {
                    "Use --version with a documentation or cache command and a Taiga UI 4.x or 5.x version."
                }
            }
            flags["--limit"]?.let {
                require(command.supportsLimit && it.toIntOrNull() in 1..50) {
                    "Use --limit with a search command and a value from 1 to 50."
                }
            }
            require(command != CliCommand.VALIDATE || values.isEmpty() || values == listOf("packages")) {
                "Usage: taiga validate [packages]"
            }
            require("--compact" !in flags || command == CliCommand.CONTEXT) { "Use --compact with context." }
            require("--cdn" !in flags || command == CliCommand.ICONS) { "Use --cdn with icons search." }
        }

        private val VALUE_FLAGS = setOf("--project", "--version", "--limit", "--cache-dir")
        private val SWITCH_FLAGS = setOf("--json", "--offline", "--cdn", "--compact")
        private val VERSION = Regex("[45](?:\\.\\d{1,8}\\.\\d{1,8}(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?)?")
    }
}
