package org.taigaui.designtokens.migration

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.execution.ui.RunContentDescriptor
import com.intellij.execution.ui.RunContentManager
import com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.taigaui.designtokens.requireLocalExecutionPaths
import org.taigaui.designtokens.requireLocalNode
import org.taigaui.designtokens.requireUnchangedLocalNode
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.TimeUnit

@Service(Service.Level.PROJECT)
internal class TaigaMigrationRunner(
    private val project: Project,
    private val scope: CoroutineScope,
) {
    private val migration = Mutex()

    fun run(
        selected: Path,
        projectRoot: Path,
        existingPlan: Boolean,
    ) {
        scope.launch(Dispatchers.EDT) {
            if (!migration.tryLock()) {
                Messages.showInfoMessage(project, "A Taiga UI migration is already running.", TITLE)
                return@launch
            }

            try {
                val node = withContext(Dispatchers.IO) { requireLocalNode(project, selected, projectRoot) }
                val plan = withContext(Dispatchers.IO) { prepareMigration(selected, projectRoot, existingPlan) }

                if (confirm(plan)) {
                    execute(plan, node) { prepareMigration(selected, projectRoot, existingPlan) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: MigrationCommandFailed) {
                showError(IllegalStateException("${error.message} See the Run window for details.", error))
            } catch (error: IllegalStateException) {
                showError(error)
            } catch (error: IOException) {
                showError(error)
            } catch (error: ExecutionException) {
                showError(error)
            } finally {
                migration.unlock()
            }
        }
    }

    suspend fun runConfirmedPlan(
        revision: String,
        checkPermission: () -> Unit = {},
        prepare: suspend () -> PreparedMigration,
    ): TaigaMigrationResult {
        if (!migration.tryLock()) {
            return TaigaMigrationResult("busy", "A Taiga UI migration is already running.")
        }

        val output = MigrationOutput()

        return try {
            checkPermission()
            check(isProjectTrusted(project)) { "Trust this WebStorm project before running migrations." }
            val plan = prepare()
            plan.requireRevision(revision)

            if (ApplicationManager.getApplication().isHeadlessEnvironment) {
                output.result("confirmation_required", "Confirm the migration in an open WebStorm window.")
            } else {
                confirmAndRunPlan(plan, prepare, output, checkPermission = checkPermission)
            }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            output.result("cancelled", "Migration cancelled. Review changes already written to the workspace.")
        } catch (error: MigrationDeadline) {
            output.result("timeout", error.message)
        } catch (error: MigrationCommandFailed) {
            output.result(output.failureStatus(), error.message, error.exitCode)
        } catch (error: IllegalStateException) {
            output.result(output.failureStatus(), error.message)
        } catch (error: IOException) {
            output.result(output.failureStatus(), error.message)
        } catch (error: ExecutionException) {
            output.result(output.failureStatus(), error.message)
        } finally {
            migration.unlock()
        }
    }

    internal suspend fun confirmAndRunPlan(
        plan: PreparedMigration,
        prepare: suspend () -> PreparedMigration,
        output: MigrationOutput,
        checkPermission: () -> Unit = {},
        confirmPlan: (PreparedMigration) -> Boolean = ::confirm,
    ): TaigaMigrationResult {
        val node = withContext(Dispatchers.IO) { requireLocalNode(project, plan.workspace.root) }
        val confirmed =
            withContext(Dispatchers.EDT) {
                checkPermission()
                !project.isDisposed && confirmPlan(plan)
            }

        if (!confirmed) {
            return output.result("cancelled", "The user declined the migration.")
        }

        withContext(Dispatchers.IO) {
            requireUnchangedLocalNode(node) { requireLocalNode(project, plan.workspace.root) }
        }
        withContext(Dispatchers.EDT) {
            checkPermission()
            check(
                isProjectTrusted(project) && !project.isDisposed,
            ) { "The WebStorm project is no longer trusted or open." }
            saveWorkspaceDocuments(plan.workspace.root)
        }

        withBackgroundProgress(project, TITLE) {
            withContext(Dispatchers.IO) {
                check(
                    isProjectTrusted(project) && !project.isDisposed,
                ) { "The WebStorm project is no longer trusted or open." }
                requireUnchangedLocalNode(node) { requireLocalNode(project, plan.workspace.root) }
                check(prepare() == plan) { "The workspace or migration plan changed. Inspect the plan again." }
                checkPermission()
                try {
                    plan.run { arguments ->
                        checkPermission()
                        val currentNode =
                            requireUnchangedLocalNode(node) { requireLocalNode(project, plan.workspace.root) }
                        runMigrationCommand(currentNode, plan.workspace, arguments) { text, _ -> output.append(text) }
                        output.commandCompleted()
                    }
                } finally {
                    VirtualFileManager.getInstance().asyncRefresh()
                }
            }
        }

        return output.result("success", "Migration completed. Review the changes and migration TODOs.", 0)
    }

    private suspend fun execute(
        plan: PreparedMigration,
        node: File,
        prepare: () -> PreparedMigration,
    ) {
        check(isProjectTrusted(project) && !project.isDisposed) { "The WebStorm project is no longer trusted or open." }
        withContext(Dispatchers.IO) {
            requireUnchangedLocalNode(node) { requireLocalNode(project, plan.workspace.root) }
        }
        saveWorkspaceDocuments(plan.workspace.root)
        val console = openConsole()

        try {
            withBackgroundProgress(project, TITLE) {
                withContext(Dispatchers.IO) {
                    check(
                        isProjectTrusted(project) && !project.isDisposed,
                    ) { "The WebStorm project is no longer trusted or open." }
                    requireUnchangedLocalNode(node) { requireLocalNode(project, plan.workspace.root) }
                    check(prepare() == plan) {
                        "The workspace or migration plan changed. Open the migration action again."
                    }
                    plan.run { arguments ->
                        val currentNode =
                            requireUnchangedLocalNode(node) { requireLocalNode(project, plan.workspace.root) }
                        runMigrationCommand(currentNode, plan.workspace, arguments) { text, key ->
                            console.print(text, ConsoleViewContentType.getConsoleViewType(key))
                        }
                    }
                }
            }
            console.print(
                "Migration completed. Review the changes and migration TODOs.\n",
                ConsoleViewContentType.SYSTEM_OUTPUT,
            )
        } finally {
            VirtualFileManager.getInstance().asyncRefresh()
        }
    }

    private fun confirm(plan: PreparedMigration): Boolean =
        plan.existing?.let(::confirmExistingPlan) ?: confirmNewMigration(plan.workspace)

    private fun confirmNewMigration(plan: TaigaMigrationPlan): Boolean =
        Messages.showOkCancelDialog(
            project,
            "Run the official Taiga UI v4 to v5 migration in:\n${plan.root}\n\n" +
                "The migration can update dependencies and source files across this workspace.",
            TITLE,
            "Run Migration",
            "Cancel",
            Messages.getQuestionIcon(),
        ) == Messages.OK

    private fun confirmExistingPlan(plan: ExistingNxMigrationPlan): Boolean {
        val preview =
            JBTextArea(14, 72).apply {
                text =
                    buildString {
                        appendLine(plan.workspace.root)
                        appendLine()
                        appendLine("Nx will run the entire saved plan. Steps that already ran may run again.")
                        appendLine()
                        plan.migrations.forEach { appendLine(it) }
                    }
                isEditable = false
                lineWrap = true
                wrapStyleWord = true
                caretPosition = 0
            }

        return DialogBuilder(project)
            .apply {
                setTitle("Run Existing Nx Migration Plan")
                setCenterPanel(JBScrollPane(preview))
                addOkAction().setText("Run Plan")
                addCancelAction()
            }.showAndGet()
    }

    private fun openConsole(): ConsoleView {
        val console = TextConsoleBuilderFactory.getInstance().createBuilder(project).console
        val descriptor = RunContentDescriptor(console, null, console.component, TITLE)

        RunContentManager.getInstance(project).showRunContent(DefaultRunExecutor.getRunExecutorInstance(), descriptor)

        return console
    }

    private fun showError(error: Exception) {
        if (!project.isDisposed) {
            Messages.showErrorDialog(project, error.message ?: "The migration could not be completed.", TITLE)
        }
    }
}

internal fun prepareMigration(
    selected: Path,
    projectRoot: Path,
    existingPlan: Boolean,
): PreparedMigration =
    if (existingPlan) {
        val existing = prepareExistingNxMigration(selected, projectRoot)
        PreparedMigration(existing.workspace, existing)
    } else {
        val plan = prepareNewTaigaMigration(selected, projectRoot)
        PreparedMigration(plan.workspace, newRevision = plan.revision)
    }

internal data class PreparedMigration(
    val workspace: TaigaMigrationPlan,
    val existing: ExistingNxMigrationPlan? = null,
    val newRevision: String? = null,
) {
    fun requireRevision(expected: String) {
        if (existing != null) {
            existing.requireRevision(expected)
        } else {
            check(newRevision == expected) { "The workspace or migration plan changed. Inspect the plan again." }
        }
    }

    suspend fun run(execute: suspend (List<String>) -> Unit) {
        if (existing == null) {
            workspace.run(execute)
        } else {
            existing.run(execute)
        }
    }
}

internal fun saveWorkspaceDocuments(
    root: Path,
    save: (Document) -> Unit = { FileDocumentManager.getInstance().saveDocument(it) },
) {
    val manager = FileDocumentManager.getInstance()
    val workspace = root.normalize()

    fun pending() =
        manager.unsavedDocuments.mapNotNull { document ->
            val file = manager.getFile(document)
            val path = file?.takeIf { it.isInLocalFileSystem }?.toNioPath()?.normalize()
            if (path != null && path.startsWith(workspace)) document to path else null
        }

    val documents = pending()
    check(documents.none { (_, path) -> path == workspace.resolve("migrations.json") }) {
        "Save migrations.json and inspect the plan again before running it."
    }
    for ((document, path) in documents) {
        save(document)
        check(!manager.isDocumentUnsaved(document)) {
            "Could not save $path. Resolve the save failure before running the migration."
        }
    }
    check(pending().isEmpty()) { "Workspace documents remain unsaved. Review them before running the migration." }
}

internal suspend fun runMigrationCommand(
    node: File,
    plan: TaigaMigrationPlan,
    arguments: List<String>,
    timeoutMillis: Long = migrationTimeout(),
    onOutput: (String, Key<*>) -> Unit,
) {
    currentCoroutineContext().ensureActive()

    require(timeoutMillis > 0)
    requireLocalExecutionPaths(listOf(node.toPath(), plan.root, plan.script))
    val started = System.nanoTime()
    val command =
        GeneralCommandLine(listOf(node.absolutePath, plan.script.toString()) + arguments)
            .withWorkDirectory(plan.root.toFile())
            .withEnvironment("NO_COLOR", "1")
    if (plan.cli == TaigaMigrationCli.NX) command.guardNx(plan.script)
    val path = PathEnvironmentVariableUtil.getPathVariableValue()

    command.withEnvironment("PATH", listOfNotNull(node.absoluteFile.parent, path).joinToString(File.pathSeparator))
    val display = (listOf(plan.cli.command) + arguments).joinToString(" ")
    onOutput("> $display\n", ProcessOutputTypes.SYSTEM)
    val handler = OSProcessHandler(command).apply { setShouldDestroyProcessRecursively(true) }
    handler.addProcessListener(
        object : ProcessListener {
            override fun onTextAvailable(
                event: ProcessEvent,
                outputType: Key<*>,
            ) {
                onOutput(event.text, outputType)
            }
        },
    )
    handler.startNotify()
    val children = MigrationChildren()

    try {
        handler.processInput.close()

        while (!handler.waitFor(100)) {
            if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= timeoutMillis) {
                throw MigrationDeadline()
            }
            currentCoroutineContext().ensureActive()
            check(children.observe(handler.process.toHandle())) {
                "Too many migration subprocesses. Review the workspace."
            }
        }
    } finally {
        handler.stopOwnedTree(children)
    }

    val exitCode = checkNotNull(handler.exitCode)

    if (exitCode != 0) {
        throw MigrationCommandFailed(display, exitCode)
    }
}

private fun OSProcessHandler.stopOwnedTree(children: MigrationChildren) {
    // Capture late children while the root is still available, but retain previously
    // observed live handles even if they have already been reparented.
    children.observe(process.toHandle())
    try {
        if (!isProcessTerminated) {
            destroyProcess()
            if (!waitFor(5_000)) {
                process.destroyForcibly()
                check(waitFor(5_000)) { "Migration cleanup incomplete. Check the workspace." }
            }
        }
    } finally {
        children.stop()
    }
}

private fun migrationTimeout(): Long =
    System.getProperty("taiga.migration.timeoutMillis")?.toLongOrNull()?.coerceIn(100, 3_600_000) ?: 600_000

private class MigrationDeadline : IllegalStateException("Migration timed out. Review any workspace changes.")

private fun GeneralCommandLine.guardNx(script: Path) {
    val guard =
        checkNotNull(TaigaMigrationRunner::class.java.getResourceAsStream("/migration-guard.mjs")).use {
            Base64.getEncoder().encodeToString(it.readBytes())
        }
    val preload = "--import=data:text/javascript;base64,$guard"
    withEnvironment("NODE_OPTIONS", listOfNotNull(System.getenv("NODE_OPTIONS"), preload).joinToString(" "))
    withEnvironment("TAIGA_MIGRATION_ENTRY", script.toRealPath().toString())
    withEnvironment("TAIGA_MIGRATION_CHAIN", "[]")
    withEnvironment("NX_DAEMON", "false")
}

private class MigrationCommandFailed(
    command: String,
    val exitCode: Int,
) : IllegalStateException("$command failed (exit code $exitCode).")

private const val TITLE = "Taiga UI Migration"
