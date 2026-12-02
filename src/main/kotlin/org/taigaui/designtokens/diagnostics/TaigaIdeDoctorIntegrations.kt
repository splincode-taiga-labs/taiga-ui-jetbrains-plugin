package org.taigaui.designtokens.diagnostics

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.components.service
import com.intellij.openapi.extensions.PluginId
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import java.nio.file.Path

internal data class TaigaIdeDoctorIntegrations(
    val workspace: TaigaWorkspaceReport,
    val mcp: String,
    val cli: Boolean,
    val skills: List<String>,
) {
    fun summary(): String {
        val cliStatus = if (cli) "on PATH" else "not on IDE PATH"
        return listOf("MCP: $mcp", "CLI: $cliStatus", "Agent skills: ${skills.size}").joinToString(" · ")
    }
}

internal fun readTaigaIdeDoctorIntegrations(
    source: Path,
    root: Path?,
): TaigaIdeDoctorIntegrations {
    val workspace = inspectTaigaWorkspace(source, root)
    val settings = service<TaigaDesignTokensSettings>()
    val server = PluginId.getId("com.intellij.mcpServer")
    val mcp =
        when {
            PluginManagerCore.getPlugin(server) == null || PluginManagerCore.isDisabled(server) -> "server unavailable"
            !settings.exposeMcpTools -> "disabled"
            settings.allowMcpChanges -> "enabled"
            else -> "read-only"
        }
    return TaigaIdeDoctorIntegrations(
        workspace,
        mcp,
        availableTaigaCli(System.getenv("PATH")),
        installedTaigaSkills(workspace.root),
    )
}
