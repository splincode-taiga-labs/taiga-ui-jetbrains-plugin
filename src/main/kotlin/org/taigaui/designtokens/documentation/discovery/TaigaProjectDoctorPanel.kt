package org.taigaui.designtokens.documentation.discovery

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.taigaui.designtokens.diagnostics.TaigaDoctorMode
import org.taigaui.designtokens.diagnostics.TaigaDoctorPackage
import org.taigaui.designtokens.diagnostics.TaigaDoctorReport
import org.taigaui.designtokens.diagnostics.TaigaDoctorSources
import org.taigaui.designtokens.diagnostics.TaigaIdeDoctorIntegrations
import org.taigaui.designtokens.diagnostics.TaigaProjectDoctor
import org.taigaui.designtokens.diagnostics.prepareTaigaDoctorAnalysis
import org.taigaui.designtokens.diagnostics.readTaigaIdeDoctorIntegrations
import org.taigaui.designtokens.diagnostics.toMarkdown
import org.taigaui.designtokens.documentation.TaigaDocsService
import org.taigaui.designtokens.icons.CdnIconCatalogCache
import org.taigaui.designtokens.icons.TbankIconCatalogFetcher
import org.taigaui.designtokens.migration.TAIGA_V5_MIGRATION_GUIDE
import org.taigaui.designtokens.releases.TaigaReleaseFeed
import org.taigaui.designtokens.releases.TaigaReleaseLookupOptions
import org.taigaui.designtokens.releases.TaigaReleaseVersion
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import org.taigaui.designtokens.settings.TaigaNetworkMode
import org.taigaui.designtokens.settings.taigaIdeCacheRoot
import org.taigaui.designtokens.settings.taigaNetworkAccess
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.GridLayout
import java.awt.datatransfer.StringSelection
import java.awt.event.HierarchyEvent
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel

internal class TaigaProjectDoctorPanel(
    private val project: Project,
) : JPanel(BorderLayout()),
    Disposable {
    val packages =
        JBList<TaigaDoctorPackage>().apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer = DoctorPackageRenderer()
            getAccessibleContext().accessibleName = "Installed Taiga UI packages"
        }

    private val doctor = TaigaProjectDoctor(cdnIconCache = CdnIconCatalogCache(taigaIdeCacheRoot().resolve("icons")))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.EDT)
    private val summary = JBLabel()
    private val tokenSources = JBLabel()
    private val iconSource = JBLabel()
    private val docsSource = JBLabel()
    private val networkPolicy = JBLabel()
    private val integrations = JBLabel()
    private val workspaceInfo = JBLabel()
    private val cdnStatus = JBLabel()
    private val releaseStatus = JBLabel("Releases: unchecked")
    private var releaseJob: Job? = null
    private var releaseUrl: String? = null
    private val checkUpdates = ActionLink("Check for updates") { checkRelease() }
    private val viewRelease =
        ActionLink("View release") { releaseUrl?.let { BrowserUtil.browse(it) } }.apply {
            isVisible = false
        }
    private var cdnJob: Job? = null
    private val checkCdn = ActionLink("Check CDN") { probeCdn() }
    private val openDocs =
        ActionLink("Open documentation") {
            currentReport?.sources?.documentation?.source?.let {
                BrowserUtil.browse(
                    it.documentationBaseUri.toString(),
                )
            }
        }
    private val sources =
        JPanel(GridLayout(0, 1, 0, JBUI.scale(2))).apply {
            isVisible = false
            border = JBUI.Borders.empty(4, 0, 0, 0)
            add(tokenSources)
            add(iconSource)
            add(networkPolicy)
            add(workspaceInfo)
            add(integrations)
            add(
                JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                    add(releaseStatus, BorderLayout.CENTER)
                    add(
                        JPanel(FlowLayout(FlowLayout.TRAILING, JBUI.scale(4), 0)).apply {
                            add(checkUpdates)
                            add(viewRelease)
                        },
                        BorderLayout.EAST,
                    )
                },
            )
            add(
                JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                    add(cdnStatus, BorderLayout.CENTER)
                    add(checkCdn, BorderLayout.EAST)
                },
            )
            add(
                JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                    add(docsSource, BorderLayout.CENTER)
                    add(openDocs, BorderLayout.EAST)
                },
            )
        }
    private val reload = JButton("Reload")
    private val analyze = JButton("Analyze App").apply { isEnabled = false }
    private val migration = JButton("Analyze v4 to v5 Migration").apply { isEnabled = false }
    private val openManifest = JButton("Open package.json").apply { isEnabled = false }
    private val copyReport =
        JButton("Copy Report").apply {
            isEnabled = false
            accessibleContext.accessibleName = "Copy Taiga UI Doctor report"
        }
    private var currentReport: TaigaDoctorReport? = null
    private var source: Path? = null
    private var loadJob: Job? = null
    private var analysisJob: Job? = null
    private var supportsV5Migration = false

    init {
        add(
            JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
                border = JBUI.Borders.empty(6)
                add(
                    JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
                        add(summary, BorderLayout.CENTER)
                        add(reload, BorderLayout.EAST)
                    },
                    BorderLayout.NORTH,
                )
                add(sources, BorderLayout.CENTER)
            },
            BorderLayout.NORTH,
        )
        add(JBScrollPane(packages), BorderLayout.CENTER)
        add(
            JPanel(BorderLayout()).apply {
                add(
                    JPanel(FlowLayout(FlowLayout.TRAILING)).apply {
                        add(analyze)
                        add(openManifest)
                        add(copyReport)
                    },
                    BorderLayout.NORTH,
                )
                add(
                    JPanel(FlowLayout(FlowLayout.TRAILING)).apply {
                        add(ActionLink("Migration Guide") { BrowserUtil.browse(TAIGA_V5_MIGRATION_GUIDE) })
                        add(migration)
                    },
                    BorderLayout.SOUTH,
                )
            },
            BorderLayout.SOUTH,
        )

        reload.addActionListener { load(source ?: taigaApiSource(project)) }
        analyze.addActionListener { analyzeApp(TaigaDoctorMode.APP) }
        migration.addActionListener { analyzeApp(TaigaDoctorMode.MIGRATION) }
        openManifest.addActionListener { openSelectedManifest() }
        copyReport.addActionListener {
            currentReport?.let { report ->
                CopyPasteManager.getInstance().setContents(StringSelection(report.toMarkdown()))
            }
        }
        packages.addListSelectionListener { openManifest.isEnabled = packages.selectedValue != null }

        project.messageBus.connect(this).subscribe(
            FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    val next = taigaApiSource(project, event.newFile)

                    if (isShowing && next != source && packages.selectedValue?.manifest != next) {
                        load(next)
                    }
                }
            },
        )
        addHierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && isShowing) {
                val next = taigaApiSource(project)

                load(if (packages.selectedValue?.manifest == next) source else next)
            }
        }
    }

    private fun load(path: Path?) {
        source = path
        loadJob?.cancel()
        cdnJob?.cancel()
        releaseJob?.cancel()
        releaseUrl = null
        viewRelease.isVisible = false
        releaseStatus.text = "Releases: unchecked"
        checkUpdates.isEnabled = false
        analysisJob?.cancel()
        analyze.isEnabled = false
        migration.isEnabled = false
        supportsV5Migration = false
        currentReport = null
        copyReport.isEnabled = false
        summary.text = "Checking installed Taiga UI packages…"
        summary.toolTipText = path?.toString()
        sources.isVisible = false
        packages.setListData(emptyArray())

        loadJob =
            scope.launch {
                val (report, tools) =
                    withContext(Dispatchers.IO) {
                        val report =
                            path?.let {
                                doctor.inspectWithSources(it, project.service<TaigaDocsService>()::cacheStatusFor)
                            }
                        val tools = path?.let { readTaigaIdeDoctorIntegrations(it, project.basePath?.let(Path::of)) }
                        report to tools
                    }
                val entries = report?.packages.orEmpty()

                summary.text =
                    report?.reference?.let { reference ->
                        "Taiga UI ${reference.version} (${reference.name})"
                    } ?: "Installed Taiga UI packages"
                packages.emptyText.text = "No Taiga UI packages found for this file"
                packages.setListData(entries.toTypedArray())
                currentReport = report?.takeIf { entries.isNotEmpty() }
                showSources(currentReport?.sources, tools != null)
                showIntegrations(tools)
                copyReport.isEnabled = currentReport != null
                checkUpdates.isEnabled = report?.reference != null
                analyze.isEnabled = entries.isNotEmpty()
                supportsV5Migration = report?.supportsV5Migration == true
                migration.isEnabled = supportsV5Migration
            }
    }

    private fun showIntegrations(tools: TaigaIdeDoctorIntegrations?) {
        integrations.text = tools?.summary().orEmpty()
        val apps = tools?.workspace?.apps.orEmpty()
        val versions = apps.map { it.version }.distinct().joinToString()
        workspaceInfo.text =
            if (tools?.workspace?.mixed == true) "Mixed workspace · $versions" else "Workspace versions: $versions"
        workspaceInfo.isVisible = versions.isNotEmpty()
        workspaceInfo.toolTipText = apps.joinToString { "${it.directory}: ${it.version}" }
        checkCdn.isVisible = service<TaigaDesignTokensSettings>().networkMode == TaigaNetworkMode.ONLINE
        checkCdn.isEnabled = true
        cdnStatus.text = if (checkCdn.isVisible) "CDN: unchecked" else "CDN: local cache only"
    }

    private fun showSources(
        status: TaigaDoctorSources?,
        hasProject: Boolean,
    ) {
        sources.isVisible = hasProject
        networkPolicy.text = "Network policy: ${service<TaigaDesignTokensSettings>().networkMode}"
        tokenSources.text = "Design tokens: ${status?.designTokenSummary ?: "Select an app"}"
        iconSource.text = "Icons: ${status?.iconSummary ?: "Select an app"}"
        docsSource.text = "Documentation: ${status?.documentationSummary ?: "Select an app"}"
        openDocs.isVisible = status?.documentation != null
    }

    private fun checkRelease() {
        val path = source ?: return
        checkUpdates.isEnabled = false
        releaseStatus.text = "Releases: checking…"
        releaseUrl = null
        viewRelease.isVisible = false
        releaseJob =
            scope.launch {
                val (installed, lookup) =
                    withContext(Dispatchers.IO) {
                        val installed =
                            doctor
                                .inspect(path)
                                .reference
                                ?.version
                                ?.let(TaigaReleaseVersion::parse)
                        installed to
                            installed?.let {
                                service<TaigaReleaseFeed>().lookup(
                                    it.major,
                                    options = TaigaReleaseLookupOptions.forExplicitRequest(),
                                )
                            }
                    }
                val latest = lookup?.version
                releaseStatus.text =
                    when {
                        installed == null -> "Releases: installed version unavailable"
                        latest == null -> "Releases: unavailable (${service<TaigaDesignTokensSettings>().networkMode})"
                        latest > installed -> "Releases: ${latest.tag} available (${lookup.freshness})"
                        else -> "Releases: ${latest.tag} (${lookup.freshness}); no newer release in snapshot"
                    }
                releaseUrl = latest?.url
                viewRelease.isVisible = latest != null
                checkUpdates.isEnabled = true
            }
    }

    private fun probeCdn() {
        if (service<TaigaDesignTokensSettings>().networkMode != TaigaNetworkMode.ONLINE) {
            cdnStatus.text = "CDN: Online mode required"
            return
        }
        checkCdn.isEnabled = false
        cdnStatus.text = "CDN: checking…"
        cdnJob =
            scope.launch {
                val available =
                    withContext(Dispatchers.IO) {
                        TbankIconCatalogFetcher(taigaNetworkAccess()).fetch() != null
                    }
                cdnStatus.text = if (available) "CDN: reachable" else "CDN: unavailable"
                checkCdn.isEnabled = true
            }
    }

    private fun analyzeApp(mode: TaigaDoctorMode) {
        val path = source ?: return

        if (DumbService.isDumb(project)) {
            summary.text = "Wait for WebStorm indexing before analyzing the application."
            return
        }

        analyze.isEnabled = false
        migration.isEnabled = false
        analysisJob =
            scope.launch {
                val analysis = prepareTaigaDoctorAnalysis(project, path, mode)

                analyze.isEnabled = true
                migration.isEnabled = supportsV5Migration

                if (analysis == null) {
                    summary.text =
                        when (mode) {
                            TaigaDoctorMode.APP -> "Open a file in the application you want to analyze."
                            TaigaDoctorMode.MIGRATION -> "Open a file in an application with Taiga UI 5 installed."
                        }
                } else {
                    analysis.run(project)
                }
            }
    }

    private fun openSelectedManifest() {
        val path = packages.selectedValue?.manifest ?: return

        scope.launch {
            val file = withContext(Dispatchers.IO) { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) }

            if (file != null) {
                OpenFileDescriptor(project, file).navigate(true)
            }
        }
    }

    override fun dispose() = scope.cancel()
}

private class DoctorPackageRenderer : ColoredListCellRenderer<TaigaDoctorPackage>() {
    override fun customizeCellRenderer(
        list: JList<out TaigaDoctorPackage>,
        value: TaigaDoctorPackage,
        index: Int,
        selected: Boolean,
        hasFocus: Boolean,
    ) {
        append("${value.name}  ${value.version}")

        value.expectedVersion?.let { version ->
            append("  Version mismatch. Expected $version", SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
        }
    }
}
