package org.taigaui.designtokens.mcp

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.EDT
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.GridLayout
import java.awt.event.HierarchyEvent
import java.nio.file.Path
import javax.swing.JPanel

internal class TaigaMcpStatusPanel(
    private val serverAvailable: Boolean,
) : JPanel(GridLayout(0, 1, 0, JBUI.scale(2))) {
    private val labels =
        listOf(
            JBLabel("Checking WebStorm MCP…"),
            JBLabel("Codex · Checking skill and MCP…"),
            JBLabel("Claude Code · Checking skill and MCP…"),
        )
    private var refresh: Job? = null

    init {
        isOpaque = false
        toolTipText =
            "Global skills and connections in profiles available to WebStorm. Shell aliases can use separate profiles."
        labels.forEach(::add)
        addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (isShowing) startRefreshing() else refresh?.cancel()
            }
        }
    }

    private fun startRefreshing() {
        refresh?.cancel()
        val context = DataManager.getInstance().getDataContext(this)
        val project =
            CommonDataKeys.PROJECT
                .getData(context)
                ?.basePath
                ?.let(Path::of)
        refresh =
            CoroutineScope(Dispatchers.EDT).launch {
                val reader = withContext(Dispatchers.IO) { TaigaMcpStatusReader(project, serverAvailable) }
                while (isActive) {
                    val lines = withContext(Dispatchers.IO) { reader.lines() }
                    labels.zip(lines).forEach { (label, text) -> label.text = text }
                    delay(2_000)
                }
            }
    }
}
