package org.taigaui.designtokens.mcp

import com.intellij.execution.configurations.GeneralCommandLine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    fun registersSameNamedCheckoutsIndependentlyInSharedProfiles() {
        val profile = folder.newFolder().toPath()
        val first = folder.newFolder("first", "app").toPath().toRealPath()
        val second = folder.newFolder("second", "app").toPath().toRealPath()
        val firstName = taigaMcpConnectionName(first, profile)
        val secondName = taigaMcpConnectionName(second, profile)
        assertFalse(firstName == secondName)

        for (client in TaigaMcpClient.entries) {
            val firstLauncher = GeneralCommandLine("java", "--project-path", first.toString())
            val secondLauncher = GeneralCommandLine("java", "--project-path", second.toString())
            assertTrue(registerTaigaMcpProfile(client, profile, first, firstName, firstLauncher))
            assertTrue(registerTaigaMcpProfile(client, profile, second, secondName, secondLauncher))
            assertFalse(registerTaigaMcpProfile(client, profile, first, firstName, firstLauncher))
            assertFalse(registerTaigaMcpProfile(client, profile, second, secondName, secondLauncher))
        }

        val codex = Toml.parse(profile.resolve("config.toml"))
        assertEquals(McpRegistration.CONFIGURED, codexRegistration(codex, firstName))
        assertEquals(McpRegistration.CONFIGURED, codexRegistration(codex, secondName))
        assertEquals(first.toString(), codex.getArray("mcp_servers.$firstName.args")?.getString(1))
        assertEquals(second.toString(), codex.getArray("mcp_servers.$secondName.args")?.getString(1))

        val claude = Json.parseToJsonElement(Files.readString(profile.resolve(".claude.json"))).jsonObject
        assertEquals(McpRegistration.CONFIGURED, claudeRegistration(claude, setOf(first.toString()), firstName))
        assertEquals(McpRegistration.CONFIGURED, claudeRegistration(claude, setOf(second.toString()), secondName))
        assertEquals(McpRegistration.MISSING, claudeRegistration(claude, setOf(first.toString()), secondName))
        assertEquals(McpRegistration.MISSING, claudeRegistration(claude, setOf(second.toString()), firstName))
        val projects = claude.getValue("projects").jsonObject
        for ((project, name) in listOf(first to firstName, second to secondName)) {
            val projectConfig = projects.getValue(project.toString()).jsonObject
            val servers = projectConfig.getValue("mcpServers").jsonObject
            assertEquals(setOf(name), servers.keys)
            val server = servers.getValue(name).jsonObject
            val args = server.getValue("args").jsonArray
            assertEquals(project.toString(), args[1].jsonPrimitive.content)
        }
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
