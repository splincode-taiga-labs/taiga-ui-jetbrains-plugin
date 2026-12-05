package org.taigaui.designtokens.mcp

import com.intellij.execution.configurations.GeneralCommandLine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.tomlj.Toml
import java.nio.file.Files

class TaigaMcpProfileRegistrationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun addsCodexConnectionOnceAndPreservesExistingToml() {
        val profile = folder.newFolder().toPath()
        val config = profile.resolve("config.toml")
        val original = "# Keep this setting\nmodel = \"test\"\n"
        Files.writeString(config, original)
        val launcher = GeneralCommandLine("java", "path with spaces", "quoted\"arg").withEnvironment("TEST", "a\\b")

        assertTrue(registerTaigaMcpProfile(TaigaMcpClient.CODEX, profile, profile, NAME, launcher))
        assertFalse(registerTaigaMcpProfile(TaigaMcpClient.CODEX, profile, profile, NAME, launcher))
        assertTrue(Files.readString(config).startsWith(original))
        val parsed = Toml.parse(config)
        assertEquals(McpRegistration.CONFIGURED, codexRegistration(parsed, NAME))
        assertEquals("quoted\"arg", parsed.getArray("mcp_servers.$NAME.args")?.getString(1))
        assertEquals("a\\b", parsed.getString("mcp_servers.$NAME.env.TEST"))
    }

    @Test
    fun addsClaudeConnectionOnlyToTheSelectedProject() {
        val profile = folder.newFolder().toPath()
        val project = folder.newFolder().toPath().toRealPath()
        val config = profile.resolve(".claude.json")
        val existing =
            Json
                .parseToJsonElement(
                    """{"projects":{"/other":{"mcpServers":{"other":{}}}},"setting":true}""",
                ).jsonObject
        Files.writeString(config, existing.toString())

        val launcher = GeneralCommandLine("java", "-version")
        assertTrue(registerTaigaMcpProfile(TaigaMcpClient.CLAUDE, profile, project, NAME, launcher))
        assertFalse(registerTaigaMcpProfile(TaigaMcpClient.CLAUDE, profile, project, NAME, launcher))
        val updated = Json.parseToJsonElement(Files.readString(config)).jsonObject
        assertEquals(McpRegistration.CONFIGURED, claudeRegistration(updated, setOf(project.toString()), NAME))
        assertEquals(existing["setting"], updated["setting"])
        assertEquals(existing["projects"]?.jsonObject?.get("/other"), updated["projects"]?.jsonObject?.get("/other"))
    }

    @Test
    fun preservesInvalidProfiles() {
        val profile = folder.newFolder().toPath()
        val file = profile.resolve("config.toml")
        Files.writeString(file, "[broken")

        assertThrows(IllegalStateException::class.java) {
            registerTaigaMcpProfile(TaigaMcpClient.CODEX, profile, profile, NAME, GeneralCommandLine("java"))
        }
        assertEquals("[broken", Files.readString(file))
    }

    private companion object {
        const val NAME = "taiga-webstorm-test"
    }
}
