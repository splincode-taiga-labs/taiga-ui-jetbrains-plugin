package org.taigaui.designtokens

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSmokeTest {
    @Test
    fun `plugin descriptor is available`() {
        val descriptorUrl = javaClass.classLoader.getResource("META-INF/plugin.xml")

        assertNotNull("META-INF/plugin.xml must be available on the test classpath", descriptorUrl)

        val descriptor = descriptorUrl!!.readText()

        assertTrue(descriptor.contains("<id>org.taigaui.designtokens</id>"))
        assertTrue(descriptor.contains("<name>Taiga xUI Community</name>"))
        assertTrue(descriptor.contains("name=\"org.taigaui.designtokens.base\""))
        assertTrue(descriptor.contains("name=\"org.taigaui.designtokens.ide\""))
        assertTrue(descriptor.contains("name=\"org.taigaui.designtokens.mcp\""))
        assertTrue(!descriptor.contains("<depends"))
        val baseDescriptor = javaClass.classLoader.getResource("org.taigaui.designtokens.base.xml")!!.readText()
        assertTrue(baseDescriptor.contains("HtmlEventPluginCompletionContributor"))
        assertTrue(baseDescriptor.contains("RemInlayHintsProvider"))
        assertTrue(!baseDescriptor.contains("<dependencies>"))
        val ideDescriptor = javaClass.classLoader.getResource("org.taigaui.designtokens.ide.xml")!!.readText()
        val mcpDescriptor = javaClass.classLoader.getResource("org.taigaui.designtokens.mcp.xml")!!.readText()
        assertTrue(mcpDescriptor.contains("com.intellij.mcpServer"))
        assertTrue(mcpDescriptor.contains("TaigaMcpToolsProvider"))
        assertTrue(
            ideDescriptor.contains("com.intellij.diagnostic.JetBrainsMarketplaceErrorReportSubmitter"),
        )
        assertTrue(
            ideDescriptor.contains(
                "<platform.backend.documentation.targetProvider",
            ),
        )
        assertTrue(
            ideDescriptor.contains(
                "<platform.backend.documentation.lookupElementTargetProvider",
            ),
        )
        assertTrue(
            ideDescriptor.contains(
                "org.taigaui.designtokens.documentation.TaigaQuickDocumentationTargetProvider",
            ),
        )
        assertTrue(
            ideDescriptor.contains(
                "org.taigaui.designtokens.documentation.TaigaQuickDocumentationHoverPopupListener",
            ),
        )
    }
}
