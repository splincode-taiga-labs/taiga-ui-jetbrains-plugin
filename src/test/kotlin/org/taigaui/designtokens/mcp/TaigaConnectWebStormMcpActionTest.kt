package org.taigaui.designtokens.mcp

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import org.taigaui.designtokens.settings.TaigaDesignTokensConfigurable

class TaigaConnectWebStormMcpActionTest : BasePlatformTestCase() {
    fun testConnectionActionIsRegisteredWithTheMcpServerPlugin() {
        val action = ActionManager.getInstance().getAction("TaigaUI.ConnectWebStormMcp")

        assertInstanceOf(action, TaigaConnectWebStormMcpAction::class.java)
    }

    fun testTaigaSettingsIncludeAgentStatus() {
        val configurable = TaigaDesignTokensConfigurable()
        try {
            val component = requireNotNull(configurable.createComponent())
            assertNotNull(UIUtil.findComponentOfType(component, TaigaMcpStatusPanel::class.java))
        } finally {
            configurable.disposeUIResources()
        }
    }
}
