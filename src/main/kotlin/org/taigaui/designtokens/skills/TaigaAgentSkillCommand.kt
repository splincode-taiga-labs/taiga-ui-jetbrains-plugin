package org.taigaui.designtokens.skills

import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal fun taigaAgentSkillCommand(
    home: Path,
    claudeHome: Path,
    windows: Boolean,
): List<String> {
    val agents =
        mapOf(
            "codex" to home.resolve(".agents/skills"),
            "claude-code" to claudeHome.resolve("skills"),
        ).filterValues { Files.notExists(it.resolve(SKILL_NAME), NOFOLLOW_LINKS) }.keys

    if (agents.isEmpty()) return emptyList()

    val npx = if (windows) listOf("cmd.exe", "/d", "/c", "npx.cmd") else listOf("npx")
    return npx +
        listOf(
            "--yes",
            "skills@1.10.1",
            "add",
            "splincode-taiga-labs/taiga-ui-jetbrains-plugin",
            "--skill",
            SKILL_NAME,
            "--global",
            "--yes",
            "--copy",
            "--agent",
        ) + agents
}

private const val SKILL_NAME = "taiga-ui-webstorm-mcp"
