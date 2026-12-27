package org.taigaui.designtokens.mcp

import com.intellij.openapi.application.ApplicationManager

internal interface TaigaMcpServerStatus {
    fun status(successfulCall: Boolean): String
}

internal fun runningMcpServerStatus(successfulCall: Boolean): String =
    ApplicationManager
        .getApplication()
        .getService(TaigaMcpServerStatus::class.java)
        ?.status(successfulCall) ?: "Unavailable"
