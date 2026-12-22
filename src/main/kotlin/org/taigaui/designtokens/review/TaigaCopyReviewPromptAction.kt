package org.taigaui.designtokens.review

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.wm.WindowManager
import java.awt.datatransfer.StringSelection

internal class TaigaCopyReviewPromptAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabled = event.project != null
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        CopyPasteManager.getInstance().setContents(StringSelection(reviewPrompt))
        WindowManager.getInstance().getStatusBar(project)?.setInfo("Taiga UI review prompt copied")
    }
}

private val reviewPrompt: String by lazy {
    val review =
        bundledInstructions(
            "taiga-ui-review/SKILL.md",
        ).substringAfter("\n---\n", missingDelimiterValue = "").trim()
    check(review.isNotBlank()) { "The bundled Taiga UI review skill has no instructions." }
    val details = bundledInstructions("taiga-ui-review/references/review.md")
    val tools = bundledInstructions("taiga-ui/references/tools.md")
    val gate = bundledInstructions("taiga-ui/references/angular-ui-validation.md")
    "$review\n\n$details\n\n$tools\n\n$gate"
}

private fun bundledInstructions(path: String): String =
    checkNotNull(TaigaCopyReviewPromptAction::class.java.getResourceAsStream("/agent-skills/$path")) {
        "Missing bundled Taiga UI instructions: $path"
    }.bufferedReader().use { it.readText().trim().replace("\r\n", "\n") }
