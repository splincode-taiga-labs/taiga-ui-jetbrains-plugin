package org.taigaui.designtokens.events

import com.intellij.openapi.project.DumbAware
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class HtmlEventPluginCompletionContributorTest : BasePlatformTestCase() {
    fun testCompletesEventModifierInDumbMode() {
        assertTrue(DumbAware::class.java.isAssignableFrom(HtmlEventPluginCompletionContributor::class.java))
        assertFalse(DumbAware::class.java.isAssignableFrom(TypeScriptHostEventPluginCompletionContributor::class.java))
        myFixture.configureByText("template.html", """<button (click.p<caret>)="handle()"></button>""")

        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            myFixture.completeBasic()
            assertContainsElements(myFixture.lookupElementStrings.orEmpty(), "prevent", "passive")
        }
    }

    fun testExcludesPreviouslyUsedModifiersInDumbMode() {
        myFixture.configureByText("template.html", """<button (click.stop.<caret>)="handle()"></button>""")

        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            myFixture.completeBasic()
            val items = myFixture.lookupElementStrings.orEmpty()
            assertContainsElements(items, "prevent", "once")
            assertFalse(items.contains("stop"))
        }
    }
}
