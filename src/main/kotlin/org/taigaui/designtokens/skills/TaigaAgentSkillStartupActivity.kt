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
import java.io.IOException
import java.nio.file.Files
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
        if (!started.compareAndSet(false, true)) return

        scope.launch(Dispatchers.IO) {
            val environment = EnvironmentUtil.getEnvironmentMap()
            val windows = SystemInfo.isWindows
            val workingDirectory = PathManager.getSystemDir()
            val homeVariable = if (windows) "USERPROFILE" else "HOME"
            val home = Path.of(environment[homeVariable]?.takeIf(String::isNotBlank) ?: System.getProperty("user.home"))
            val claudeConfigDir = environment["CLAUDE_CONFIG_DIR"]?.trim()?.takeIf(String::isNotEmpty)
            val claudeHome = claudeConfigDir?.let(workingDirectory::resolve) ?: home.resolve(".claude")
            val destinations = missingTaigaAgentSkills(home, claudeHome)
            if (destinations.isEmpty()) return@launch
            try {
                install(destinations, workingDirectory, windows)
            } catch (error: IOException) {
                LOG.info("Could not install the bundled Taiga UI skill.", error)
            }
        }
    }

    private fun install(
        destinations: Map<String, Path>,
        workingDirectory: Path,
        windows: Boolean,
    ) {
        val staging = Files.createTempDirectory(workingDirectory, "taiga-skill-")
        try {
            val archive =
                javaClass.getResourceAsStream("/taiga-agent-skills.zip")
                    ?: throw IOException("Missing Taiga UI skills archive.")
            val java = Path.of(System.getProperty("java.home"), "bin", if (windows) "java.exe" else "java")
            val source = archive.use { unpackTaigaAgentSkill(it, staging, java) }
            installWithNpx(taigaAgentSkillCommand(source, destinations.keys, windows), workingDirectory)
            destinations.values.forEach { destination ->
                try {
                    copyMissingTaigaAgentSkill(source, destination)
                } catch (error: IOException) {
                    LOG.info("Could not copy the Taiga UI skill into its destination.", error)
                }
            }
        } finally {
            staging.toFile().deleteRecursively()
        }
    }

    private fun installWithNpx(
        command: List<String>,
        workingDirectory: Path,
    ) {
        try {
            taigaNetworkAccess().request(explicit = true) {
                val commandLine = GeneralCommandLine(command).withWorkDirectory(workingDirectory.toFile())
                val process =
                    CapturingProcessHandler(commandLine).apply { setShouldDestroyProcessRecursively(true) }
                process.runProcess(INSTALL_TIMEOUT_MS)
            }
        } catch (_: ExecutionException) {
            LOG.debug("npx is unavailable. Installing the bundled Taiga UI skill directly.")
        }
    }

    private companion object {
        val LOG = logger<TaigaAgentSkillInstaller>()
        const val INSTALL_TIMEOUT_MS = 20_000
    }
}
