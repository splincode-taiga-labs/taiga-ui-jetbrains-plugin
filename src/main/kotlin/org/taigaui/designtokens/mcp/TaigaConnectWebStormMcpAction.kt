package org.taigaui.designtokens.mcp

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.mcpserver.createStdioMcpServerCommandLine
import com.intellij.mcpserver.impl.McpServerService
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.service
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import java.io.IOException
import java.nio.file.Path

internal class TaigaConnectWebStormMcpAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabled = event.project?.basePath != null
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val projectPath = project.basePath ?: return
        if (service<TaigaDesignTokensSettings>().exposeMcpTools) {
            chooseMcpClient(project, projectPath)
        } else {
            Messages.showInfoMessage(project, "Enable Expose Taiga UI tools via MCP in the Taiga UI settings.", TITLE)
        }
    }

    private fun chooseMcpClient(
        project: Project,
        projectPath: String,
    ) {
        val selection =
            Messages.showDialog(
                project,
                "Connect an agent to this project's WebStorm MCP server.",
                TITLE,
                (TaigaMcpClient.entries.map(TaigaMcpClient::displayName) + "Cancel").toTypedArray(),
                0,
                Messages.getQuestionIcon(),
            )
        val client = TaigaMcpClient.entries.getOrNull(selection) ?: return

        object : Task.Backgroundable(project, TITLE, true) {
            private lateinit var result: String

            override fun run(indicator: ProgressIndicator) {
                result = withTaigaMcpClientConfigLock(indicator) { registerMcpClient(projectPath, client, indicator) }
            }

            override fun onSuccess() {
                Messages.showInfoMessage(project, result, TITLE)
            }

            override fun onThrowable(error: Throwable) {
                Messages.showErrorDialog(project, error.message ?: "Could not configure the selected agent.", TITLE)
            }
        }.queue()
    }
}

private fun registerMcpClient(
    projectPath: String,
    client: TaigaMcpClient,
    indicator: ProgressIndicator,
): String {
    val root = Path.of(projectPath)
    val profile = service<TaigaMcpProfiles>().directory(client)
    return if (profile != null) {
        registerSelectedProfile(root, projectPath, client, profile)
    } else {
        registerWithAgentCommand(root, projectPath, client, indicator)
    }
}

private fun registerSelectedProfile(
    root: Path,
    projectPath: String,
    client: TaigaMcpClient,
    profile: Path,
): String {
    val (name, launcher) = createMcpLauncher(root, projectPath)
    return try {
        val added = registerTaigaMcpProfile(client, profile, root, name, launcher)
        if (added) {
            "Added $name. Restart ${client.displayName} to use the connection."
        } else {
            "${client.displayName} already has the $name connection."
        }
    } catch (_: IOException) {
        throw ExecutionException("Could not update the selected ${client.displayName} profile.")
    }
}

private fun registerWithAgentCommand(
    root: Path,
    projectPath: String,
    client: TaigaMcpClient,
    indicator: ProgressIndicator,
): String {
    val executable =
        PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS(client.executableName)
            ?: throw ExecutionException("WebStorm could not find ${client.displayName} on PATH.")

    val (name, stdio) = createMcpLauncher(root, projectPath)

    fun run(arguments: List<String>): ProcessOutput =
        runMcpClient(
            GeneralCommandLine(listOf(executable.absolutePath) + arguments).withWorkDirectory(root.toFile()),
            indicator,
        )

    val registered = "${client.displayName} already has the $name connection."
    if (client == TaigaMcpClient.CODEX && run(listOf("mcp", "get", name)).exitCode == 0) return registered

    val command = listOf(stdio.exePath) + stdio.parametersList.list
    val result = run(client.addArguments(name, command, stdio.environment))
    return when {
        result.exitCode == 0 -> "Added $name. Restart ${client.displayName} to use the connection."
        client == TaigaMcpClient.CLAUDE &&
            claudeAlreadyHasMcpConnection(name, result.stderr, result.stdout) -> registered
        else -> throw ExecutionException(
            "${client.displayName} could not register $name (exit code ${result.exitCode}).",
        )
    }
}

private fun createMcpLauncher(
    root: Path,
    projectPath: String,
): Pair<String, GeneralCommandLine> =
    try {
        val server = McpServerService.getInstance()
        if (!server.isRunning) server.start()
        val port = server.port
        val nativeLauncher = createStdioMcpServerCommandLine(port, projectPath, null)
        taigaMcpConnectionName(root, PathManager.getConfigDir()) to
            service<TaigaMcpEndpoint>().wrap(nativeLauncher, port)
    } catch (_: LinkageError) {
        throw ExecutionException("Open Settings → Tools → MCP Server to configure this version of WebStorm.")
    }

private fun runMcpClient(
    command: GeneralCommandLine,
    indicator: ProgressIndicator,
): ProcessOutput {
    val handler = CapturingProcessHandler(command).apply { setShouldDestroyProcessRecursively(true) }
    val result = handler.runProcessWithProgressIndicator(indicator, CLIENT_TIMEOUT_MS)
    indicator.checkCanceled()
    if (result.isTimeout) throw ExecutionException("MCP client setup timed out.")
    return result
}

private const val TITLE = "Connect WebStorm MCP"
private const val CLIENT_TIMEOUT_MS = 20_000
