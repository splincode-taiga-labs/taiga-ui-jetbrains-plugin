package org.taigaui.designtokens.settings

import com.intellij.util.xmlb.XmlSerializer
import org.jdom.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaigaDesignTokensSettingsTest {
    @Test
    fun `enables editor and MCP features by default`() {
        val settings = TaigaDesignTokensSettings()

        assertTrue(settings.showCompletionPreview)
        assertTrue(settings.showHoverPopup)
        assertTrue(settings.showApiCardsOnHover)
        assertTrue(settings.exposeMcpTools)
        assertTrue(settings.allowMcpChanges)
    }

    @Test
    fun `uses online when no network mode has been saved`() {
        val settings = TaigaDesignTokensSettings()

        assertEquals(TaigaNetworkMode.ONLINE, settings.networkMode)
        assertEquals(TaigaNetworkMode.ONLINE, settings.networkAccess.modes.value)
        assertTrue(settings.networkAccess.allowsRequest())

        val emptyState =
            XmlSerializer.deserialize(Element("state"), TaigaDesignTokensSettings.SettingsState::class.java)
        settings.loadState(emptyState)

        assertEquals(TaigaNetworkMode.ONLINE, settings.networkMode)
        assertTrue(settings.networkAccess.allowsRequest())
    }

    @Test
    fun `preserves saved network choices across settings reload`() {
        for (mode in TaigaNetworkMode.entries) {
            val settings = TaigaDesignTokensSettings()
            settings.networkMode = mode
            val xml = XmlSerializer.serialize(settings.state)
            val restored = TaigaDesignTokensSettings()

            restored.loadState(XmlSerializer.deserialize(xml, TaigaDesignTokensSettings.SettingsState::class.java))

            assertEquals(mode, restored.networkMode)
            assertEquals(mode, restored.networkAccess.modes.value)
            assertEquals(mode == TaigaNetworkMode.ONLINE, restored.networkAccess.allowsRequest())
            assertEquals(mode != TaigaNetworkMode.OFFLINE_ONLY, restored.networkAccess.allowsRequest(explicit = true))
        }
    }

    @Test
    fun `loads persisted editor and MCP settings`() {
        val settings = TaigaDesignTokensSettings()
        val state =
            TaigaDesignTokensSettings.SettingsState().apply {
                showCompletionPreview = false
                showHoverPopup = false
                showApiCardsOnHover = false
                exposeMcpTools = false
                allowMcpChanges = false
            }

        settings.loadState(state)

        assertFalse(settings.showCompletionPreview)
        assertFalse(settings.showHoverPopup)
        assertFalse(settings.showApiCardsOnHover)
        assertFalse(settings.exposeMcpTools)
        assertFalse(settings.allowMcpChanges)
    }
}
