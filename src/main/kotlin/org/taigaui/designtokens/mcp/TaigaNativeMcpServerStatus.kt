package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.impl.McpServerService

internal class TaigaNativeMcpServerStatus : TaigaMcpServerStatus {
    override fun status(successfulCall: Boolean): String =
        try {
            when {
                !McpServerService.getInstance().isRunning -> "Server stopped"
                successfulCall -> "Server running · Taiga tool called this IDE session"
                else -> "Server running · No Taiga call observed"
            }
        } catch (_: LinkageError) {
            "Unavailable"
        }
}
