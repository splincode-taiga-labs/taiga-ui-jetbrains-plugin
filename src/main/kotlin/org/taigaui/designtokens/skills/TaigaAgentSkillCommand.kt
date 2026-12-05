package org.taigaui.designtokens.skills

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal fun taigaAgentSkillCommand(
    source: Path,
    agents: Set<String>,
    windows: Boolean,
): List<String> {
    val npx = if (windows) listOf("cmd.exe", "/d", "/c", "npx.cmd") else listOf("npx")
    return npx +
        listOf(
            "--yes",
            "skills@latest",
            "add",
            source.toString(),
            "--skill",
            SKILL_NAME,
            "--global",
            "--yes",
            "--copy",
            "--agent",
        ) + agents
}

internal fun missingTaigaAgentSkills(
    home: Path,
    claudeHome: Path,
): Map<String, Path> = taigaAgentSkillPaths(home, claudeHome).filterValues { Files.notExists(it, NOFOLLOW_LINKS) }

internal fun taigaAgentSkillPaths(
    home: Path,
    claudeHome: Path,
): Map<String, Path> =
    mapOf(
        "codex" to home.resolve(".agents/skills/$SKILL_NAME"),
        "claude-code" to claudeHome.resolve("skills/$SKILL_NAME"),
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

internal const val SKILL_NAME = "taiga-ui-webstorm-mcp"
