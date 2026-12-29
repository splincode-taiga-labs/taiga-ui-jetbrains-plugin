package org.taigaui.designtokens

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class TechnologyOptionalityTest : BasePlatformTestCase() {
    fun testFileLocalCompletionSurvivesDisabledAngular() {
        val withoutAngular = java.lang.Boolean.getBoolean("taiga.test.withoutAngular")
        val angular = PluginManagerCore.getPlugin(PluginId.getId("AngularJS"))
        val taiga = PluginManagerCore.getPlugin(PluginId.getId("org.taigaui.designtokens"))

        assertEquals(!withoutAngular, angular?.isEnabled == true)
        assertTrue("The Taiga plugin must remain enabled", taiga?.isEnabled == true)
        assertEquals(!withoutAngular, ActionManager.getInstance().getAction("TaigaUI.ShowDocumentationCard") != null)

        myFixture.configureByText("template.html", """<button (click.p<caret>)="handle()"></button>""")
        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            myFixture.completeBasic()
            assertContainsElements(myFixture.lookupElementStrings.orEmpty(), "prevent", "passive")
        }
    }
}
