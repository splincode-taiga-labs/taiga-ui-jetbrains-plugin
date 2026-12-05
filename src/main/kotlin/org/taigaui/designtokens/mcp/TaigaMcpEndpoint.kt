package org.taigaui.designtokens.mcp

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.mcpserver.impl.McpServerService
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.taigaui.designtokens.core.replaceCatalogAtomically
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal class TaigaMcpEndpointStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (ApplicationManager.getApplication().isHeadlessEnvironment) return
        withContext(Dispatchers.IO) {
            service<TaigaMcpEndpoint>().startIfConfigured()
        }
    }
}

@Service(Service.Level.APP)
internal class TaigaMcpEndpoint(
    private val scope: CoroutineScope,
) {
    private val directory = PathManager.getConfigDir().resolve("taiga-webstorm-mcp")
    private val endpoint = directory.resolve("endpoint")
    private val launcherClass = TaigaMcpLauncher::class.java.name
    private val launcherResource = launcherClass.replace('.', '/') + ".class"
    private val launcherFile = directory.resolve(launcherResource)
    private val process = ProcessHandle.current()
    private var publishedPort: Int? = null
    private var publisher: Job? = null

    @Synchronized
    fun wrap(
        nativeLauncher: GeneralCommandLine,
        port: Int,
    ): GeneralCommandLine {
        if (Files.notExists(launcherFile)) {
            Files.createDirectories(launcherFile.parent)
            writeMcpFile(launcherFile) { temporary ->
                requireNotNull(TaigaMcpLauncher::class.java.getResourceAsStream("/$launcherResource")).use { input ->
                    Files.newOutputStream(temporary).use(input::transferTo)
                }
            }
        }
        publish(port)
        startIfConfigured()

        val java = nativeLauncher.exePath
        val command = listOf(java, "-cp", directory.toString(), launcherClass, endpoint.toString(), java)
        return GeneralCommandLine(command + nativeLauncher.parametersList.list)
            .withEnvironment(nativeLauncher.environment - "IJ_MCP_SERVER_PORT")
    }

    @Synchronized
    fun startIfConfigured() {
        if (publisher?.isActive == true || !Files.isRegularFile(launcherFile)) return
        publisher =
            scope.launch(Dispatchers.IO) {
                while (isActive) {
                    try {
                        publish(currentMcpPort())
                    } catch (error: IOException) {
                        logger<TaigaMcpEndpoint>().debug("Could not refresh the WebStorm MCP endpoint", error)
                    } catch (error: LinkageError) {
                        logger<TaigaMcpEndpoint>().debug("The WebStorm MCP endpoint API is unavailable", error)
                        break
                    }
                    delay(1_000)
                }
            }
    }

    @Synchronized
    private fun publish(port: Int) {
        if (publishedPort == port) return
        val started =
            process.info().startInstant().orElseThrow {
                IOException(
                    "WebStorm process start time unavailable.",
                )
            }
        writeMcpFile(endpoint) { Files.writeString(it, "${process.pid()} $started $port") }
        publishedPort = port
    }
}

private fun currentMcpPort(): Int {
    val server = McpServerService.getInstance()
    return try {
        if (server.isRunning) server.port else 0
    } catch (_: IllegalStateException) {
        0
    }
}

private fun writeMcpFile(
    target: Path,
    write: (Path) -> Unit,
) {
    val temporary = Files.createTempFile(target.parent, "mcp-", ".tmp")
    try {
        write(temporary)
        replaceCatalogAtomically(temporary, target)
    } finally {
        Files.deleteIfExists(temporary)
    }
}
