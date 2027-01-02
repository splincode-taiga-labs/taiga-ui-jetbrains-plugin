package org.taigaui.designtokens.mcp

import com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager
import com.intellij.openapi.project.Project
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.EelExecApi
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.platform.eel.provider.asEelPath
import com.intellij.platform.eel.provider.asNioPath
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.platform.eel.provider.toEelApi
import com.intellij.platform.eel.spawnProcess
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.taigaui.designtokens.core.finishAngularWorker
import org.taigaui.designtokens.core.scanAngularTemplates
import org.taigaui.designtokens.core.withAngularWorker
import org.taigaui.designtokens.localNode
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal fun requireTaigaEelPath(
    projectEnvironment: EelDescriptor,
    pathEnvironment: EelDescriptor,
) {
    check(projectEnvironment == pathEnvironment) {
        "The selected path does not belong to the project execution environment."
    }
}

internal suspend fun scanProjectAngularTemplates(
    project: Project,
    root: Path,
    limit: Int,
    checkCancelled: () -> Unit,
): JsonObject {
    check(isProjectTrusted(project)) { "Select a trusted project to run Node.js." }
    val environment = project.getEelDescriptor()
    if (environment === LocalEelDescriptor) {
        val node = localNode(project, listOf(root))?.absolutePath
        return scanAngularTemplates(root, limit, node, checkCancelled)
    }

    // Do not replace a configured interpreter whose target we cannot verify.
    check(NodeJsInterpreterManager.getInstance(project).getInterpreter(false) == null) {
        "The selected Node.js interpreter cannot be verified in this execution environment."
    }
    return scanAngularTemplatesWithEel(root, limit, environment, "node", checkCancelled)
}

internal suspend fun scanAngularTemplatesWithEel(
    root: Path,
    limit: Int,
    environment: EelDescriptor,
    node: String,
    checkCancelled: () -> Unit,
): JsonObject =
    withTimeout(60_000) {
        val context = currentCoroutineContext()
        val checkActive = {
            context.ensureActive()
            checkCancelled()
        }
        checkActive()
        requireTaigaEelPath(environment, root.getEelDescriptor())
        val resolved = root.toRealPath()
        requireTaigaEelPath(environment, resolved.getEelDescriptor())
        check(Files.isDirectory(resolved) && limit in 1..50) { "Select an Angular application directory." }
        checkActive()
        val eel = environment.toEelApi()
        requireTaigaEelPath(environment, eel.descriptor)
        // Use the target filesystem, not the IDE host's java.io.tmpdir or an internal Eel API.
        val home = eel.userInfo.home.asNioPath()
        requireTaigaEelPath(environment, home.getEelDescriptor())
        val parent = home.toRealPath()
        requireTaigaEelPath(environment, parent.getEelDescriptor())
        val work = Files.createTempDirectory(parent, "taiga-templates-")
        requireTaigaEelPath(environment, work.getEelDescriptor())
        requireTaigaEelPath(environment, work.toRealPath().getEelDescriptor())
        withAngularWorker(work) { directory ->
            checkActive()
            val process =
                try {
                    eel.exec
                        .spawnProcess(node)
                        .args(
                            "--max-old-space-size=512",
                            "worker.mjs",
                            resolved.asEelPath().toString(),
                            limit.toString(),
                        ).workingDirectory(directory.asEelPath())
                        .env(mapOf("NODE_OPTIONS" to "", "NODE_PATH" to ""))
                        .interactionOptions(EelExecApi.RedirectStdErr(EelExecApi.RedirectTo.NULL))
                        .scope(this)
                        .eelIt()
                        .convertToJavaProcess()
                } catch (_: IOException) {
                    checkActive()
                    null
                }
            finishAngularWorker(process, checkActive)
        }
    }
