package org.taigaui.designtokens.skills

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.taigaui.designtokens.settings.taigaNetworkAccess
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

internal class TaigaAgentSkillStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        val application = ApplicationManager.getApplication()
        if (!application.isHeadlessEnvironment && !application.isUnitTestMode) {
            service<TaigaAgentSkillInstaller>().start()
        }
    }
}

@Service(Service.Level.APP)
internal class TaigaAgentSkillInstaller(
    private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean()

    fun start() {
        if (!taigaNetworkAccess().allowsRequest(explicit = true) || !started.compareAndSet(false, true)) return

        scope.launch(Dispatchers.IO) {
            val environment = EnvironmentUtil.getEnvironmentMap()
            val windows = SystemInfo.isWindows
            val workingDirectory = PathManager.getSystemDir()
            val homeVariable = if (windows) "USERPROFILE" else "HOME"
            val home = Path.of(environment[homeVariable]?.takeIf(String::isNotBlank) ?: System.getProperty("user.home"))
            val claudeConfigDir = environment["CLAUDE_CONFIG_DIR"]?.trim()?.takeIf(String::isNotEmpty)
            val claudeHome = claudeConfigDir?.let(workingDirectory::resolve) ?: home.resolve(".claude")
            val command = taigaAgentSkillCommand(home, claudeHome, windows)

            if (command.isEmpty()) return@launch

            try {
                taigaNetworkAccess().request(explicit = true) {
                    val commandLine = GeneralCommandLine(command).withWorkDirectory(workingDirectory.toFile())
                    val process =
                        CapturingProcessHandler(commandLine).apply { setShouldDestroyProcessRecursively(true) }
                    val result = process.runProcess(INSTALL_TIMEOUT_MS)

                    if (result.isTimeout || result.exitCode != 0) {
                        LOG.info("Could not install the Taiga UI WebStorm MCP skill with npx.")
                    }
                }
            } catch (_: ExecutionException) {
                LOG.info("Could not start npx to install the Taiga UI WebStorm MCP skill.")
            }
        }
    }

    private companion object {
        val LOG = logger<TaigaAgentSkillInstaller>()
        const val INSTALL_TIMEOUT_MS = 120_000
    }
}
