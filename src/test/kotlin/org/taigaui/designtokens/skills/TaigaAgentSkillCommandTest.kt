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
    fun installsTheStagedSkillGloballyForAllAgents() {
        val home = temporaryFolder.root.toPath()
        val source = home.resolve(SKILL_NAME)

        assertEquals(
            listOf(
                "npx",
                "--yes",
                "skills@latest",
                "add",
                source.toString(),
                "--global",
                "--all",
                "--copy",
            ),
            taigaAgentSkillCommand(source, windows = false),
        )
    }

    @Test
    fun usesTheSameAllAgentsCommandOnWindows() {
        val source = temporaryFolder.root.toPath().resolve(SKILL_NAME)

        val command = taigaAgentSkillCommand(source, windows = true)

        assertEquals(listOf("cmd.exe", "/d", "/c", "npx.cmd"), command.take(4))
        assertEquals(taigaAgentSkillCommand(source, windows = false).drop(1), command.drop(4))
    }

    @Test
    fun excludesExistingSkillsFromDirectCopyFallback() {
        val home = temporaryFolder.root.toPath()
        val claudeHome = home.resolve("custom-claude-config")
        Files.createDirectories(claudeHome.resolve("skills/taiga-ui-webstorm-mcp"))

        assertEquals(
            mapOf("codex" to home.resolve(".agents/skills/$SKILL_NAME")),
            missingTaigaAgentSkills(home, claudeHome),
        )
    }

    @Test
    fun skipsDirectCopyWhenBothFallbackDirectoriesExist() {
        val home = temporaryFolder.root.toPath()
        val claudeHome = home.resolve(".claude")
        Files.createDirectories(home.resolve(".agents/skills/taiga-ui-webstorm-mcp"))
        Files.createDirectories(claudeHome.resolve("skills/taiga-ui-webstorm-mcp"))

        assertTrue(missingTaigaAgentSkills(home, claudeHome).isEmpty())
    }
}
