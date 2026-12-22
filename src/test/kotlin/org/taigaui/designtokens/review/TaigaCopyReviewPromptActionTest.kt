package org.taigaui.designtokens.review

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.util.zip.ZipInputStream

class TaigaCopyReviewPromptActionTest : BasePlatformTestCase() {
    fun testRegisteredActionCopiesExportedSkillAndValidationGate() {
        val action = requireNotNull(ActionManager.getInstance().getAction("TaigaUI.CopyReviewPrompt"))
        val context = DataContext { id -> project.takeIf { id == CommonDataKeys.PROJECT.name } }
        val event = AnActionEvent.createFromAnAction(action, null, ActionPlaces.UNKNOWN, context)
        val clipboard = CopyPasteManager.getInstance()
        val original = clipboard.contents

        try {
            action.update(event)
            assertTrue(event.presentation.isEnabled)
            action.actionPerformed(event)

            val copied = requireNotNull(clipboard.getContents<String>(DataFlavor.stringFlavor))
            assertTrue(copied.startsWith("# Review Angular and Taiga UI changes"))
            assertTrue(copied.contains("Review is strictly read-only unless the user explicitly requests fixes."))
            assertTrue(copied.contains("even when MCP write operations are enabled."))
            val review = exportedSkillFile("taiga-ui-review/SKILL.md")
            val body = review.substringAfter("\n---\n", missingDelimiterValue = "").trim()
            val details = exportedSkillFile("taiga-ui-review/references/review.md")
            val tools = exportedSkillFile("taiga-ui/references/tools.md")
            val gate = exportedSkillFile("taiga-ui/references/angular-ui-validation.md")
            assertEquals("$body\n\n$details\n\n$tools\n\n$gate", copied)
        } finally {
            clipboard.setContents(original ?: StringSelection(""))
        }
    }

    private fun exportedSkillFile(path: String): String {
        val resource = requireNotNull(javaClass.getResourceAsStream("/taiga-agent-skills.zip"))
        return ZipInputStream(resource).use { zip ->
            check(generateSequence { zip.nextEntry }.any { it.name == path }) {
                "The export archive is missing $path."
            }
            zip
                .bufferedReader()
                .readText()
                .replace("\r\n", "\n")
                .trim()
        }
    }
}
