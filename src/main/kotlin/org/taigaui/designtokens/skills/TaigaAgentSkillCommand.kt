package org.taigaui.designtokens.skills

import java.nio.file.Path

internal fun taigaAgentSkillPaths(
    home: Path,
    claudeHome: Path,
): Map<String, Path> =
    mapOf(
        "shared" to home.resolve(".agents/skills"),
        "claude-code" to claudeHome.resolve("skills"),
    )

internal fun taigaAgentHome(
    environment: Map<String, String>,
    windows: Boolean,
): Path {
    val variable = if (windows) "USERPROFILE" else "HOME"
    return Path.of(environment[variable]?.takeIf(String::isNotBlank) ?: System.getProperty("user.home"))
}

internal fun taigaClaudeHome(
    environment: Map<String, String>,
    home: Path,
    workingDirectory: Path,
): Path =
    environment["CLAUDE_CONFIG_DIR"]
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?.let(workingDirectory::resolve) ?: home.resolve(".claude")
