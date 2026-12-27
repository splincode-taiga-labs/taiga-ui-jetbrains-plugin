package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.McpTool
import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolsProvider
import com.intellij.mcpserver.impl.util.asTools
import com.intellij.mcpserver.project
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings

class TaigaMcpToolsProvider : McpToolsProvider {
    // Isolate reflection failures to the affected toolset.
    @Suppress("TooGenericExceptionCaught")
    private val reflectedTools by lazy {
        listOf(
            TaigaMigrationToolset(),
            TaigaProjectToolset(),
            TaigaApiToolset(),
            TaigaExampleToolset(),
            TaigaGuideToolset(),
            TaigaTokenToolset(),
            TaigaFolderColorToolset(),
            TaigaDeprecatedTokenToolset(),
            TaigaImportToolset(),
        ).flatMap { toolset ->
            try {
                toolset.asTools()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logger<TaigaMcpToolsProvider>().warn(
                    "Cannot load MCP tools for ${toolset.javaClass.simpleName}",
                    failure,
                )
                emptyList()
            }
        }.map { tool ->
            val effect = taigaMcpEffects[tool.descriptor.name] ?: TaigaMcpEffect.MIGRATION
            TaigaRestrictedMcpTool(tool, effect)
        }
    }

    override fun getTools(): List<McpTool> {
        val settings = service<TaigaDesignTokensSettings>()
        if (!settings.exposeMcpTools) return emptyList()

        return if (settings.allowMcpChanges) {
            reflectedTools
        } else {
            reflectedTools.filterNot(
                TaigaRestrictedMcpTool::changesProject,
            )
        }
    }
}

private class TaigaRestrictedMcpTool(
    private val tool: McpTool,
    effect: TaigaMcpEffect,
) : McpTool by tool {
    val changesProject = effect.changesProject

    override suspend fun call(args: JsonObject): McpToolCallResult {
        val denial = taigaMcpDenial(changesProject)
        if (denial != null) return McpToolCallResult.error(denial)

        return if (descriptor.name == "taiga_ui_convert_rem") {
            tool.call(args)
        } else {
            val project = currentCoroutineContext().project
            project.service<TaigaMcpSessionStatus>().whileOpen { tool.call(args) }
        }
    }
}
