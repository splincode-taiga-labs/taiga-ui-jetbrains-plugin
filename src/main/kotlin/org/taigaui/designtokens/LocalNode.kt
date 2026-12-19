package org.taigaui.designtokens

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager
import com.intellij.javascript.nodejs.interpreter.local.NodeJsLocalInterpreter
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import java.io.File

private const val MAX_PATH_ENTRIES = 128

internal fun requireLocalNode(project: Project): File =
    localNode(project) ?: error("Select a local Node.js runtime in WebStorm or add Node.js to its PATH.")

internal fun localNode(project: Project): File? {
    check(isProjectTrusted(project)) { "Select a trusted project to run Node.js." }
    val configured = NodeJsInterpreterManager.getInstance(project).getInterpreter(false) as? NodeJsLocalInterpreter
    val executable = configured?.interpreterSystemDependentPath?.let(::File)

    return resolveLocalNode(executable) { nodeOnPath(System.getenv("PATH")) }
}

internal fun resolveLocalNode(
    configured: File?,
    fromPath: () -> File?,
): File? = configured?.takeIf { it.isAbsolute && it.isExecutableFile() } ?: fromPath()

internal fun nodeOnPath(path: String?): File? {
    val extensions =
        if (SystemInfo.isWindows) {
            PathEnvironmentVariableUtil.getWindowsExecutableFileExtensions().ifEmpty { listOf(".exe") }
        } else {
            listOf("")
        }

    return path
        .orEmpty()
        .splitToSequence(File.pathSeparatorChar)
        .take(MAX_PATH_ENTRIES)
        .map(::File)
        .filter(File::isAbsolute)
        .flatMap { directory -> extensions.map { extension -> File(directory, "node$extension") } }
        .firstOrNull(File::isExecutableFile)
}

private fun File.isExecutableFile(): Boolean = isFile && canExecute()
