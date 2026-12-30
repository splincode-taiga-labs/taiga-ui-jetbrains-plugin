package org.taigaui.designtokens

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class TechnologyOptionalityTest : BasePlatformTestCase() {
    fun testFileLocalCompletionSurvivesDisabledTechnology() {
        val withoutTechnology = System.getProperty("taiga.test.withoutTechnology", "")
        val withoutMcp = java.lang.Boolean.getBoolean("taiga.test.withoutMcp")
        val fullIde = withoutTechnology.isEmpty()
        val taiga = PluginManagerCore.getPlugin(PluginId.getId("org.taigaui.designtokens"))

        if (!fullIde) {
            if (withoutTechnology != "AngularJS") {
                assertEquals("PlatformLangXml", System.getProperty("idea.platform.prefix"))
            }
            val technology = PluginManagerCore.getPlugin(PluginId.getId(withoutTechnology))
            assertFalse("$withoutTechnology must be disabled", technology?.isEnabled == true)
        }
        assertTrue("The Taiga plugin must remain enabled", taiga?.isEnabled == true)
        val actions = ActionManager.getInstance()
        assertEquals(fullIde, actions.getAction("TaigaUI.ShowDocumentationCard") != null)
        assertEquals(fullIde && !withoutMcp, actions.getAction("TaigaUI.ConnectWebStormMcp") != null)

        myFixture.configureByText("template.html", """<button (click.p<caret>)="handle()"></button>""")
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            myFixture.completeBasic()
            assertContainsElements(myFixture.lookupElementStrings.orEmpty(), "prevent", "passive")
        }
    }
}
