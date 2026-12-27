package org.taigaui.designtokens.migration

import com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.platform.eel.provider.getEelDescriptor
import org.taigaui.designtokens.project.selectedProjectDirectory
import java.io.IOException
import java.nio.file.Path

internal class RunTaigaMigrationAction : TaigaMigrationAction(existingPlan = false)

internal class RunExistingNxMigrationAction : TaigaMigrationAction(existingPlan = true)

internal abstract class TaigaMigrationAction(
    private val existingPlan: Boolean,
) : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        val project =
            event.project?.takeIf { project ->
                isProjectTrusted(project) && project.getEelDescriptor() === LocalEelDescriptor
            }
        val directory = project?.let { event.selectedProjectDirectory() }
        val root = project?.basePath?.let { Path.of(it) }?.takeIf { it.getEelDescriptor() === LocalEelDescriptor }

        event.presentation.isEnabledAndVisible =
            directory != null &&
            root != null &&
            directory.toNioPath().getEelDescriptor() === LocalEelDescriptor &&
            (!existingPlan || hasExistingNxPlan(directory.toNioPath(), root))
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project =
            event.project?.takeIf { project ->
                isProjectTrusted(project) && project.getEelDescriptor() === LocalEelDescriptor
            } ?: return
        val selected = event.selectedProjectDirectory()?.toNioPath()
        val root = project.basePath?.let { Path.of(it) }

        if (
            selected != null &&
            root != null &&
            selected.getEelDescriptor() === LocalEelDescriptor &&
            root.getEelDescriptor() === LocalEelDescriptor
        ) {
            project.service<TaigaMigrationRunner>().run(selected, root, existingPlan)
        }
    }
}

private fun hasExistingNxPlan(
    selected: Path,
    root: Path,
): Boolean =
    try {
        prepareExistingNxMigration(selected, root)
        true
    } catch (_: IOException) {
        false
    } catch (_: IllegalStateException) {
        false
    }
