package org.taigaui.designtokens.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.taigaui.designtokens.mcp.TaigaMcpServerStatus
import org.taigaui.designtokens.mcp.runningMcpServerStatus
import java.awt.Component
import java.awt.Container
import javax.swing.JCheckBox
import javax.swing.JEditorPane
import javax.swing.JLabel
import javax.swing.JRadioButton

class TaigaDesignTokensConfigurableTest : BasePlatformTestCase() {
    private val settings: TaigaDesignTokensSettings
        get() = service<TaigaDesignTokensSettings>()

    private lateinit var originalNetworkMode: TaigaNetworkMode

    override fun setUp() {
        super.setUp()
        originalNetworkMode = settings.networkMode
    }

    override fun tearDown() {
        try {
            settings.apply {
                networkMode = originalNetworkMode
                showCompletionPreview = true
                showHoverPopup = true
                showApiCardsOnHover = true
                exposeMcpTools = true
                allowMcpChanges = true
            }
        } finally {
            super.tearDown()
        }
    }

    fun testMcpStatusServiceIsOptional() {
        val withoutMcp = java.lang.Boolean.getBoolean("taiga.test.withoutMcp")
        val provider = ApplicationManager.getApplication().getService(TaigaMcpServerStatus::class.java)

        if (withoutMcp) {
            assertNull(provider)
            assertEquals("Unavailable", runningMcpServerStatus(false))
        } else {
            assertNotNull(provider)
        }

        assertNotNull(TaigaDesignTokensConfigurable().createPanel())
    }

    fun testPanelAppliesCheckboxChangesToSettings() {
        settings.showCompletionPreview = true
        settings.showHoverPopup = true

        val panel = TaigaDesignTokensConfigurable().createPanel()
        val checkBoxes = panel.descendants().filterIsInstance<JCheckBox>().associateBy(JCheckBox::getText)
        val completion =
            requireNotNull(checkBoxes["Show completion preview"])
        val hover =
            requireNotNull(checkBoxes["Show hover popup"])

        assertTrue(completion.isSelected)
        assertTrue(hover.isSelected)

        completion.isSelected = false
        hover.isSelected = false
        panel.apply()

        assertFalse(settings.showCompletionPreview)
        assertFalse(settings.showHoverPopup)

        settings.showCompletionPreview = true
        settings.showHoverPopup = false
        panel.reset()

        assertTrue(completion.isSelected)
        assertFalse(hover.isSelected)
    }

    fun testApiHoverAndMcpControlsApplyWithoutOverwritingTheWritePreference() {
        val panel = TaigaDesignTokensConfigurable().createPanel()
        val checks = panel.descendants().filterIsInstance<JCheckBox>().associateBy(JCheckBox::getText)
        val hover = requireNotNull(checks["Show API cards on hover"])
        val expose = requireNotNull(checks["Expose Taiga UI tools via MCP"])
        val changes = requireNotNull(checks["Allow write operations via MCP"])

        hover.isSelected = false
        expose.isSelected = false
        assertFalse(changes.isEnabled)
        panel.apply()

        assertFalse(settings.showApiCardsOnHover)
        assertFalse(settings.exposeMcpTools)
        assertTrue(settings.allowMcpChanges)

        expose.isSelected = true
        assertTrue(changes.isEnabled)
        changes.isSelected = false
        panel.apply()

        assertTrue(settings.exposeMcpTools)
        assertFalse(settings.allowMcpChanges)
    }

    fun testNetworkChoicesApplyAndReset() {
        settings.networkMode = TaigaDesignTokensSettings.SettingsState().networkMode
        val panel = TaigaDesignTokensConfigurable().createPanel()
        val choices = panel.descendants().filterIsInstance<JRadioButton>().associateBy(JRadioButton::getText)
        val online = requireNotNull(choices["Online (default)"])
        val cacheFirst = requireNotNull(choices["Cache first"])
        val offline = requireNotNull(choices["Offline only"])

        assertTrue(online.isSelected)
        val selections =
            listOf(
                TaigaNetworkMode.CACHE_FIRST to cacheFirst,
                TaigaNetworkMode.OFFLINE_ONLY to offline,
                TaigaNetworkMode.ONLINE to online,
            )
        for ((mode, choice) in selections) {
            val previous = settings.networkMode
            choice.doClick()
            assertEquals(previous, settings.networkMode)
            panel.apply()

            assertEquals(mode, settings.networkMode)
            assertTrue(choice.isSelected)
            assertEquals(1, choices.values.count { it.isSelected })

            val reopened = TaigaDesignTokensConfigurable().createPanel()
            val selected = reopened.descendants().filterIsInstance<JRadioButton>().single { it.isSelected }
            assertEquals(choice.text, selected.text)
        }

        settings.networkMode = TaigaNetworkMode.OFFLINE_ONLY
        panel.reset()

        assertTrue(offline.isSelected)
        assertFalse(online.isSelected)
        assertFalse(cacheFirst.isSelected)
    }

    fun testNetworkChoicesShowBenefitsAndLimitations() {
        val panel = TaigaDesignTokensConfigurable().createPanel()
        val components = panel.descendants()
        assertEquals(
            listOf("Online (default)", "Cache first", "Offline only"),
            components.filterIsInstance<JRadioButton>().map(JRadioButton::getText),
        )

        val helpText =
            components.mapNotNull { component ->
                when (component) {
                    is JLabel -> component.text
                    is JEditorPane -> component.document.getText(0, component.document.length)
                    else -> null
                }?.replace(Regex("<[^>]+>"), " ")
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
            }
        val expectedHelp =
            listOf(
                "Allows automatic documentation and icon downloads, " +
                    "release checks, and update notifications. Cached data may still be used.",
                "Uses local data without background requests. " +
                    "Refresh documentation manually and check releases on explicit request.",
                "Uses installed, bundled, and cached data without plugin network requests. " +
                    "Suitable for restricted or offline environments.",
            )
        for (expected in expectedHelp) {
            assertTrue("Missing network help text: $expected", helpText.any { expected in it })
        }
    }

    private fun Container.descendants(): List<Component> =
        components.flatMap { component ->
            listOf(component) + if (component is Container) component.descendants() else emptyList()
        }
}
