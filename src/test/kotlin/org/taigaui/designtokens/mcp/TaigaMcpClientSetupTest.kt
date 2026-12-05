package org.taigaui.designtokens.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

class TaigaMcpClientSetupTest {
    @Test
    fun separatesWebStormInstancesAndProjectsWithTheSameFolderName() {
        val first = Path.of("frontend", "payments")
        val second = Path.of("sandbox", "payments")
        val name = taigaMcpConnectionName(first, 64342)

        assertEquals(name, taigaMcpConnectionName(first.resolve("."), 64342))
        assertNotEquals(name, taigaMcpConnectionName(first, 64343))
        assertNotEquals(name, taigaMcpConnectionName(second, 64342))
    }

    @Test
    fun passesTheIdePortAndProjectToCodexAsStdioEnvironment() {
        assertEquals(
            listOf(
                "mcp",
                "add",
                "taiga-webstorm",
                "--env",
                "IJ_MCP_SERVER_PORT=64343",
                "--env",
                "IJ_MCP_SERVER_PROJECT_PATH=/workspace/my app",
                "--",
                "/Applications/WebStorm EAP/java",
                "-classpath",
                "/Applications/WebStorm EAP/mcp.jar",
                "Runner",
            ),
            TaigaMcpClient.CODEX.addArguments("taiga-webstorm", launcher, environment),
        )
    }

    @Test
    fun limitsClaudeCodeRegistrationToTheCurrentProject() {
        val args = TaigaMcpClient.CLAUDE.addArguments("taiga-webstorm", launcher, environment)
        assertEquals(listOf("mcp", "add", "--scope", "local", "taiga-webstorm"), args.take(5))
        assertEquals(launcher, args.drop(args.indexOf("--") + 1))
    }

    @Test
    fun preservesAnExistingClaudeCodeConnection() {
        val existing = "MCP server taiga-webstorm already exists in local config"

        assertTrue(claudeAlreadyHasMcpConnection("taiga-webstorm", existing, ""))
        assertFalse(claudeAlreadyHasMcpConnection("other-server", existing, ""))
    }

    private val launcher =
        listOf("/Applications/WebStorm EAP/java", "-classpath", "/Applications/WebStorm EAP/mcp.jar", "Runner")
    private val environment =
        mapOf(
            "IJ_MCP_SERVER_PORT" to "64343",
            "IJ_MCP_SERVER_PROJECT_PATH" to "/workspace/my app",
        )
}
