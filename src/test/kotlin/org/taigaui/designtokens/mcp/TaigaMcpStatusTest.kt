package org.taigaui.designtokens.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.tomlj.Toml

class TaigaMcpStatusTest {
    @Test
    fun detectsDisabledAndMissingCodexConnections() {
        val config =
            Toml.parse(
                """
                [mcp_servers.taiga-webstorm-payments]
                command = "java"
                [mcp_servers."taiga-webstorm-demo"]
                enabled = false
                """.trimIndent(),
            )

        assertEquals(McpRegistration.CONFIGURED, codexRegistration(config, "taiga-webstorm-payments"))
        assertEquals(McpRegistration.DISABLED, codexRegistration(config, "taiga-webstorm-demo"))
        assertNull(codexRegistration(config, "taiga-webstorm-other"))
        assertEquals(McpRegistration.UNKNOWN, codexRegistration(Toml.parse("[broken"), "taiga-webstorm-demo"))
    }

    @Test
    fun reportsOnlyClaudeConnectionsForTheCurrentProject() {
        val config =
            Json
                .parseToJsonElement(
                    """
                    {
                      "mcpServers": {"taiga-global": {}},
                      "projects": {
                        "C:/work/payments": {"mcpServers": {"taiga-payments": {}}},
                        "C:/sandbox/payments": {"mcpServers": {"taiga-sandbox": {}}}
                      }
                    }
                    """.trimIndent(),
                ).jsonObject
        val paths = setOf("C:\\work\\payments")

        assertEquals(McpRegistration.CONFIGURED, claudeRegistration(config, paths, "taiga-payments"))
        assertEquals(McpRegistration.MISSING, claudeRegistration(config, paths, "taiga-sandbox"))
        assertEquals(McpRegistration.MISSING, claudeRegistration(config, paths, "taiga-global"))
        assertEquals(McpRegistration.UNKNOWN, claudeRegistration(null, paths, "taiga-payments"))
    }
}
