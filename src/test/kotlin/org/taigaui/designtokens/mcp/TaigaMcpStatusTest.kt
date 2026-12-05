package org.taigaui.designtokens.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TaigaMcpStatusTest {
    @Test
    fun detectsDisabledAndMissingCodexConnections() {
        val servers =
            Json
                .parseToJsonElement(
                    """[{"name":"taiga-webstorm-payments","enabled":true},{"name":"taiga-webstorm-demo","enabled":false}]""",
                ).jsonArray

        assertEquals(McpRegistration.CONFIGURED, codexRegistration(servers, "taiga-webstorm-payments"))
        assertEquals(McpRegistration.DISABLED, codexRegistration(servers, "taiga-webstorm-demo"))
        assertEquals(McpRegistration.MISSING, codexRegistration(servers, "taiga-webstorm-other"))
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
