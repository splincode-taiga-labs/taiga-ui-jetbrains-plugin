package org.taigaui.designtokens.skills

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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.taigaui.designtokens.mcp.TaigaMcpClient
import org.taigaui.designtokens.mcp.TaigaMcpProfiles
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
    private val mutex = Mutex()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        installSelectedClaudeProfile()
    }

    fun installSelectedClaudeProfile() {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    install()
                } catch (error: IOException) {
                    LOG.info("Could not install the bundled Taiga UI skills.", error)
                }
            }
        }
    }

    private fun install() {
        val environment = EnvironmentUtil.getEnvironmentMap()
        val windows = SystemInfo.isWindows
        val workingDirectory = PathManager.getSystemDir()
        val home = taigaAgentHome(environment, windows)
        val claudeHome = taigaClaudeHome(environment, home, workingDirectory)
        val paths = taigaAgentSkillPaths(home, claudeHome)
        val selected = service<TaigaMcpProfiles>().directory(TaigaMcpClient.CLAUDE)
        val profiles =
            listOfNotNull(
                paths.getValue("claude-code"),
                selected?.takeIf(Files::isDirectory)?.resolve("skills"),
            )
        val staging = Files.createTempDirectory(workingDirectory, "taiga-skill-")
        try {
            val archive =
                javaClass.getResourceAsStream("/taiga-agent-skills.zip")
                    ?: throw IOException("Missing Taiga UI skills archive.")
            val java = Path.of(System.getProperty("java.home"), "bin", if (windows) "java.exe" else "java")
            val sources = archive.use { unpackTaigaAgentSkills(it, staging, java) }
            sources.forEach { source ->
                try {
                    syncTaigaAgentSkill(source, paths.getValue("shared"), profiles)
                } catch (error: IOException) {
                    LOG.info("Could not install Taiga UI skill ${source.fileName}.", error)
                }
            }
        } finally {
            staging.toFile().deleteRecursively()
        }
    }

    private companion object {
        val LOG = logger<TaigaAgentSkillInstaller>()
    }
}
