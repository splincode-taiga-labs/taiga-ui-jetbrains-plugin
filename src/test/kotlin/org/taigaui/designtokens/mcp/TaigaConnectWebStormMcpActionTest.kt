package org.taigaui.designtokens.mcp

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class TaigaConnectWebStormMcpActionTest : BasePlatformTestCase() {
    fun testConnectionActionIsRegisteredWithTheMcpServerPlugin() {
        val action = ActionManager.getInstance().getAction("TaigaUI.ConnectWebStormMcp")

        assertInstanceOf(action, TaigaConnectWebStormMcpAction::class.java)
    }
}
