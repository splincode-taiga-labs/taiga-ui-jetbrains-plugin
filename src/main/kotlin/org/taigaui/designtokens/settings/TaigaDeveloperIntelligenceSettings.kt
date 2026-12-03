package org.taigaui.designtokens.settings

import com.intellij.ide.BrowserUtil
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.dsl.builder.Panel
import java.awt.Component
import java.io.IOException
import java.nio.file.Files

internal fun Panel.developerIntelligence() {
    group("Developer intelligence") {
        row {
            link("Documentation cache") { event ->
                val project =
                    CommonDataKeys.PROJECT.getData(DataManager.getInstance().getDataContext(event.source as Component))
                val window = project?.let { ToolWindowManager.getInstance(it).getToolWindow("Taiga UI") }
                window?.show {
                    val contents = window.contentManager
                    contents.findContent("API")?.let(contents::setSelectedContent)
                }
            }.comment("Open the API browser to view or reload documentation for the current app.")
        }
        row {
            link("Export Agent Skills") { event -> exportSkills(event.source as Component) }
                .comment("Save the bundled skills to a ZIP for manual installation in your agent.")
        }
        row {
            link("CLI installation") { BrowserUtil.browse(CLI_GUIDE) }
                .comment("Use the standalone CLI in a terminal or CI.")
        }
    }
}

private fun exportSkills(component: Component) {
    val project = CommonDataKeys.PROJECT.getData(DataManager.getInstance().getDataContext(component))
    val descriptor = FileSaverDescriptor("Export Taiga UI Agent Skills", "Choose a destination.", "zip")
    val file =
        FileChooserFactory
            .getInstance()
            .createSaveFileDialog(descriptor, project)
            .save("taiga-agent-skills")
            ?.file ?: return
    try {
        val archive =
            TaigaDesignTokensConfigurable::class.java.getResourceAsStream("/taiga-agent-skills.zip")
                ?: throw IOException("The plugin package does not contain the skills archive.")
        archive.use { Files.copy(it, file.toPath()) }
    } catch (error: IOException) {
        Messages.showErrorDialog(project, error.message ?: "Could not save the skills archive.", "Export Agent Skills")
    }
}

private const val CLI_GUIDE =
    "https://github.com/splincode-taiga-labs/taiga-ui-jetbrains-plugin/" +
        "blob/main/docs/agent-integration.md#install-the-cli"
