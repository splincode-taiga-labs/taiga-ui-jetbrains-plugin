package org.taigaui.designtokens.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class TaigaAgentSkillCommandTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun installsOnlyTheMcpSkillGloballyForBothAgents() {
        val home = temporaryFolder.root.toPath()
        val source = home.resolve(SKILL_NAME)
        val destinations = missingTaigaAgentSkills(home, home.resolve(".claude"))

        assertEquals(
            listOf(
                "npx",
                "--yes",
                "skills@1.10.1",
                "add",
                source.toString(),
                "--skill",
                "taiga-ui-webstorm-mcp",
                "--global",
                "--yes",
                "--copy",
                "--agent",
                "codex",
                "claude-code",
            ),
            taigaAgentSkillCommand(source, destinations.keys, windows = false),
        )
    }

    @Test
    fun keepsExistingAgentSkillAndInstallsForTheMissingAgent() {
        val home = temporaryFolder.root.toPath()
        val claudeHome = home.resolve("custom-claude-config")
        Files.createDirectories(claudeHome.resolve("skills/taiga-ui-webstorm-mcp"))

        val command =
            taigaAgentSkillCommand(home.resolve(SKILL_NAME), missingTaigaAgentSkills(home, claudeHome).keys, true)

        assertEquals(listOf("cmd.exe", "/d", "/c", "npx.cmd"), command.take(4))
        assertEquals(listOf("--agent", "codex"), command.takeLast(2))
    }

    @Test
    fun skipsTheCommandWhenBothSkillDirectoriesExist() {
        val home = temporaryFolder.root.toPath()
        val claudeHome = home.resolve(".claude")
        Files.createDirectories(home.resolve(".agents/skills/taiga-ui-webstorm-mcp"))
        Files.createDirectories(claudeHome.resolve("skills/taiga-ui-webstorm-mcp"))

        assertTrue(missingTaigaAgentSkills(home, claudeHome).isEmpty())
    }
}
