package org.taigaui.designtokens.mcp

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.EDT
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.awt.event.HierarchyEvent
import javax.swing.JPanel

internal class TaigaMcpStatusPanel(
    private val serverAvailable: Boolean,
) : JPanel(BorderLayout()) {
    private val labels =
        listOf(
            JBLabel("Checking WebStorm MCP…"),
            JBLabel("Codex · Checking skill and MCP…"),
            JBLabel("Claude Code · Checking skill and MCP…"),
        )
    private val skillDetails =
        JBTextArea(3, 32).apply {
            isEditable = false
            lineWrap = true
            getAccessibleContext().accessibleName = "Taiga UI skill locations"
        }
    private var refresh: Job? = null

    init {
        isOpaque = false
        toolTipText =
            "Global skills and saved connections in the selected or default agent profiles."
        add(
            panel {
                labels.forEach { label -> row { cell(label) } }
                collapsibleGroup("Skill details") {
                    row { scrollCell(skillDetails).align(AlignX.FILL) }
                }.expanded = false
            },
            BorderLayout.CENTER,
        )
        addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (isShowing) startRefreshing() else refresh?.cancel()
            }
        }
    }

    private fun startRefreshing() {
        refresh?.cancel()
        val context = DataManager.getInstance().getDataContext(this)
        val project = CommonDataKeys.PROJECT.getData(context)
        refresh =
            CoroutineScope(Dispatchers.EDT).launch {
                val reader = withContext(Dispatchers.IO) { TaigaMcpStatusReader(project, serverAvailable) }
                while (isActive) {
                    val showDetails = skillDetails.isShowing
                    val (lines, details) =
                        withContext(Dispatchers.IO) {
                            val paths = reader.skillPaths()
                            reader.lines(paths) to if (showDetails) taigaSkillDetails(paths) else null
                        }
                    labels.zip(lines).forEach { (label, text) -> label.text = text }
                    if (details != null && skillDetails.text != details) skillDetails.text = details
                    delay(2_000)
                }
            }
    }
}
