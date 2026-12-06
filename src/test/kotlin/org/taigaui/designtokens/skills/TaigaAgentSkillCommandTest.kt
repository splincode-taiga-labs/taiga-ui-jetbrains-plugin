package org.taigaui.designtokens.skills

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaigaAgentSkillCommandTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun resolvesSharedAndCustomClaudeSkillRoots() {
        val home = temporaryFolder.root.toPath()
        val claude = home.resolve("custom-claude")
        assertEquals(
            mapOf("shared" to home.resolve(".agents/skills"), "claude-code" to claude.resolve("skills")),
            taigaAgentSkillPaths(home, claude),
        )
        assertEquals(claude, taigaClaudeHome(mapOf("CLAUDE_CONFIG_DIR" to claude.toString()), home, home))
    }
}
