package org.taigaui.designtokens.documentation.discovery

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.taigaui.designtokens.diagnostics.inspectTaigaWorkspace
import org.taigaui.designtokens.documentation.TaigaDocKind
import org.taigaui.designtokens.documentation.TaigaDocsSources
import java.awt.BorderLayout
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.AbstractAction
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

internal class TaigaApiToolWindowFactory :
    ToolWindowFactory,
    DumbAware {
    override fun createToolWindowContent(
        project: Project,
        toolWindow: ToolWindow,
    ) {
        val panel = TaigaApiToolWindowPanel(project)
        val manager = toolWindow.contentManager
        val content = manager.factory.createContent(panel, "API", false)

        content.setDisposer(panel)
        content.setPreferredFocusableComponent(panel.searchField.textEditor)
        manager.addContent(content)

        val tokens = TaigaTokenExplorerPanel(project)
        val tokenContent = manager.factory.createContent(tokens, "Tokens", false)

        tokenContent.setDisposer(tokens)
        tokenContent.setPreferredFocusableComponent(tokens.searchField.textEditor)
        manager.addContent(tokenContent)

        val doctor = TaigaProjectDoctorPanel(project)
        val doctorContent = manager.factory.createContent(doctor, "Doctor", false)

        doctorContent.setDisposer(doctor)
        doctorContent.setPreferredFocusableComponent(doctor.packages)
        manager.addContent(doctorContent)
    }
}

private class TaigaApiToolWindowPanel(
    private val project: Project,
) : JPanel(BorderLayout()),
    Disposable {
    val searchField =
        SearchTextField(false).apply {
            textEditor.emptyText.text = "Search Taiga UI"
            textEditor.getAccessibleContext().accessibleName = "Search Taiga UI"
        }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)
    private val versionLabel = JBLabel()
    private val projectSelector =
        ComboBox(arrayOf(AUTO_PROJECT)).apply {
            isVisible = false
            getAccessibleContext().accessibleName = "Taiga UI documentation project"
        }
    private val tree =
        Tree(DefaultTreeModel(DefaultMutableTreeNode())).apply {
            isRootVisible = false
            showsRootHandles = true
            selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
            cellRenderer = TaigaApiTreeRenderer()
            getAccessibleContext().accessibleName = "Taiga UI documentation tree"
        }
    private val details =
        JBTextArea(3, 0).apply {
            isEditable = false
            lineWrap = true
            wrapStyleWord = true
            getAccessibleContext().accessibleName = "Taiga UI API summary"
        }
    private val openButton = JButton("Open Documentation")
    private val reloadButton = JButton("Reload")
    private var source: Path? = null
    private var catalog: TaigaApiCatalog? = null
    private var loadJob: Job? = null
    private var filterJob: Job? = null
    private var discoveryJob: Job? = null
    private val pinnedDirectory: Path?
        get() = (projectSelector.selectedItem as? TaigaApiProjectChoice)?.directory

    init {
        val versionPanel =
            JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                add(projectSelector, BorderLayout.CENTER)
                add(versionLabel, BorderLayout.WEST)
            }
        val searchPanel =
            JPanel(BorderLayout(JBUI.scale(4), JBUI.scale(4))).apply {
                add(searchField, BorderLayout.CENTER)
                add(reloadButton, BorderLayout.EAST)
                add(versionPanel, BorderLayout.SOUTH)
                border = JBUI.Borders.empty(6)
            }
        val detailsPanel =
            JPanel(BorderLayout(JBUI.scale(4), JBUI.scale(4))).apply {
                add(JBScrollPane(details), BorderLayout.CENTER)
                add(openButton, BorderLayout.SOUTH)
                border = JBUI.Borders.empty(6)
            }

        add(searchPanel, BorderLayout.NORTH)
        add(JBScrollPane(tree), BorderLayout.CENTER)
        add(detailsPanel, BorderLayout.SOUTH)
        configureActions()

        project.messageBus.connect(this).subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    if (pinnedDirectory != null) return
                    val next = taigaApiSource(project, event.newFile)

                    if (source != next) {
                        load(next)
                    }
                }
            },
        )
        projectSelector.addActionListener {
            val next = pinnedDirectory ?: taigaApiSource(project)
            versionLabel.isVisible = pinnedDirectory == null

            if (source != next) {
                load(next)
            }
        }
        reloadButton.addActionListener { discoverProjects(refresh = true) }
        load(taigaApiSource(project))
        discoverProjects()
    }

    private fun discoverProjects(refresh: Boolean = false) {
        discoveryJob?.cancel()
        val root = project.basePath?.let(Path::of)
        discoveryJob =
            scope.launch {
                val choices =
                    withContext(Dispatchers.IO) {
                        root?.let { discoverTaigaApiProjects(it) { ensureActive() } }.orEmpty()
                    }
                val pinned = pinnedDirectory
                val selected = choices.firstOrNull { it.directory == pinned } ?: AUTO_PROJECT
                projectSelector.model =
                    DefaultComboBoxModel((listOf(AUTO_PROJECT) + choices).toTypedArray()).apply {
                        selectedItem = selected
                    }
                projectSelector.isVisible = choices.isNotEmpty()
                versionLabel.isVisible = selected == AUTO_PROJECT

                if (refresh) {
                    load(pinnedDirectory ?: taigaApiSource(project), refresh = true)
                }
            }
    }

    private fun configureActions() {
        searchField.addDocumentListener(
            object : DocumentAdapter() {
                override fun textChanged(event: DocumentEvent) = filter()
            },
        )
        searchField.textEditor.addActionListener {
            if (tree.selectionPath != null) {
                tree.requestFocusInWindow()
            }
        }
        tree.addTreeSelectionListener { showDetails() }
        openButton.addActionListener { openSelected() }
        tree.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "taiga.openApiDocumentation")
        tree.actionMap.put(
            "taiga.openApiDocumentation",
            object : AbstractAction() {
                override fun actionPerformed(event: ActionEvent) = openSelected()
            },
        )
        tree.addMouseListener(
            object : MouseAdapter() {
                override fun mouseClicked(event: MouseEvent) {
                    if (event.clickCount == 2 && SwingUtilities.isLeftMouseButton(event)) {
                        val path = tree.getPathForLocation(event.x, event.y)
                        path?.lastPathComponent.toApiEntry()?.openDocumentation()
                    }
                }
            },
        )
    }

    private fun load(
        path: Path?,
        refresh: Boolean = false,
    ) {
        source = path
        loadJob?.cancel()
        filterJob?.cancel()
        catalog = null
        versionLabel.text = ""
        versionLabel.toolTipText = null
        render(emptyList(), "Loading Taiga UI documentation…")

        loadJob =
            scope.launch {
                catalog = path?.let { loadTaigaApiCatalog(project, it, refresh) }
                versionLabel.text = catalog?.let { "Taiga UI ${it.version}" }.orEmpty()
                versionLabel.toolTipText =
                    catalog?.index?.provenance?.let { provenance ->
                        val date = provenance.retrievedAt?.toString() ?: provenance.bundledDate?.toString()
                        listOfNotNull(
                            "Documentation: ${provenance.origin}",
                            date,
                            provenance.sourceRevision,
                            "Catalog is major-version documentation, not an exact release snapshot.",
                        ).joinToString(" | ")
                    }

                if (catalog == null) {
                    render(emptyList(), "Taiga UI documentation is unavailable for this project.")
                } else {
                    filter()
                }
            }
    }

    private fun filter() {
        val current = catalog ?: return
        val query = searchField.text
        filterJob?.cancel()
        filterJob =
            scope.launch {
                val matches =
                    withContext(Dispatchers.Default) {
                        current.search(query) { ensureActive() }.map(TaigaApiMatch::entry)
                    }

                render(matches, if (query.isBlank()) "No Taiga UI entries" else "No matching Taiga UI entries")
            }
    }

    private fun render(
        entries: List<TaigaApiEntry>,
        emptyText: String,
    ) {
        val root = DefaultMutableTreeNode()
        val groups = entries.groupBy { it.entity.kind }
        val searching = searchField.text.isNotBlank()

        (if (searching) groups else groups.toSortedMap()).forEach { (kind, items) ->
            val category = DefaultMutableTreeNode(kind)
            items.forEach { category.add(DefaultMutableTreeNode(it, false)) }
            root.add(category)
        }

        tree.emptyText.text = emptyText
        tree.model = DefaultTreeModel(root)

        if (searching) {
            val categories = root.children()

            while (categories.hasMoreElements()) {
                tree.expandPath(TreePath(arrayOf(root, categories.nextElement())))
            }

            if (root.childCount > 0) {
                val firstGroup = root.firstChild
                tree.selectionPath = TreePath(arrayOf(root, firstGroup, firstGroup.getChildAt(0)))
            }
        }

        showDetails()
    }

    private fun selectedEntry(): TaigaApiEntry? = tree.lastSelectedPathComponent.toApiEntry()

    private fun showDetails() {
        val entry = selectedEntry()
        details.text = entry?.let { listOfNotNull(it.metadata, it.summary).joinToString("\n") }.orEmpty()
        details.caretPosition = 0
        openButton.isEnabled = entry != null
    }

    private fun openSelected() {
        selectedEntry()?.openDocumentation()
    }

    override fun dispose() = scope.cancel()
}

private data class TaigaApiProjectChoice(
    val directory: Path?,
    private val label: String,
) {
    override fun toString(): String = label
}

private val AUTO_PROJECT = TaigaApiProjectChoice(null, "Auto (current file)")

private fun discoverTaigaApiProjects(
    root: Path,
    checkCancelled: () -> Unit,
): List<TaigaApiProjectChoice> {
    val workspace = inspectTaigaWorkspace(root, root, checkCancelled)
    val projects = workspace.apps.filter { TaigaDocsSources.forMajor(it.major) != null }
    val scopes = projects.map { it.packageScopeIdentity to it.version }.toSet()

    return if (scopes.size > 1) {
        projects.map { app ->
            val path = if (app.directory == ".") "workspace root" else app.directory
            TaigaApiProjectChoice(workspace.root.resolve(app.directory).normalize(), "Taiga UI ${app.version} ($path)")
        }
    } else {
        emptyList()
    }
}

private class TaigaApiTreeRenderer : ColoredTreeCellRenderer() {
    override fun customizeCellRenderer(
        tree: JTree,
        value: Any?,
        selected: Boolean,
        expanded: Boolean,
        leaf: Boolean,
        row: Int,
        hasFocus: Boolean,
    ) {
        when (val item = (value as? DefaultMutableTreeNode)?.userObject) {
            is TaigaApiEntry -> {
                append(item.entity.title)
                item.packages.firstOrNull()?.let { append("  $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
            }

            is TaigaDocKind -> {
                append(item.categoryLabel, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
            }
        }
    }
}

internal fun TaigaApiEntry.openDocumentation() {
    BrowserUtil.browse(entity.documentationUri.toString())
}

private fun Any?.toApiEntry(): TaigaApiEntry? = (this as? DefaultMutableTreeNode)?.userObject as? TaigaApiEntry
