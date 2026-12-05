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
            "skills@1.10.1",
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
): Map<String, Path> =
    mapOf(
        "codex" to home.resolve(".agents/skills/$SKILL_NAME"),
        "claude-code" to claudeHome.resolve("skills/$SKILL_NAME"),
    ).filterValues { Files.notExists(it, NOFOLLOW_LINKS) }

internal const val SKILL_NAME = "taiga-ui-webstorm-mcp"
