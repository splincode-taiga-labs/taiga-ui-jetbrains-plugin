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
    val resource = TaigaCopyReviewPromptAction::class.java.getResourceAsStream("/agent-skills/taiga-ui-review/SKILL.md")
    checkNotNull(resource) { "Missing bundled Taiga UI review skill." }
        .bufferedReader()
        .useLines { lines ->
            lines
                .drop(1)
                .dropWhile { it != "---" }
                .drop(1)
                .joinToString("\n")
                .trim()
        }.also { check(it.isNotBlank()) { "The bundled Taiga UI review skill has no instructions." } }
}
