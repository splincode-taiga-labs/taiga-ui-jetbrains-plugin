package org.taigaui.designtokens

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted
import com.intellij.javascript.nodejs.interpreter.NodeJsInterpreterManager
import com.intellij.javascript.nodejs.interpreter.local.NodeJsLocalInterpreter
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.platform.eel.provider.getEelDescriptor
import java.io.File
import java.nio.file.Path

private const val MAX_PATH_ENTRIES = 128

internal fun requireLocalNode(
    project: Project,
    vararg paths: Path,
): File {
    val node = localNode(project, paths.asList())
    return node ?: error("Select a local Node.js runtime in WebStorm or add Node.js to its PATH.")
}

internal fun requireUnchangedLocalNode(
    expected: File,
    resolve: () -> File,
): File =
    resolve().also { actual ->
        check(actual == expected) { "The Node.js runtime changed. Inspect and confirm the migration again." }
    }

internal fun requireLocalNodeEnvironment(
    project: EelDescriptor,
    paths: List<EelDescriptor>,
) {
    check(project === LocalEelDescriptor) {
        "Node.js execution in a non-local project environment is not supported yet."
    }
    check(paths.all { it === LocalEelDescriptor }) {
        "Node.js execution on a non-local workspace path is not supported yet."
    }
}

// The routed path and its resolved target must both belong to the supported execution environment.
internal fun requireLocalExecutionPaths(
    paths: List<Path>,
    descriptor: (Path) -> EelDescriptor = { it.getEelDescriptor() },
) {
    requireLocalNodeEnvironment(LocalEelDescriptor, paths.map(descriptor))
    requireLocalNodeEnvironment(LocalEelDescriptor, paths.map { descriptor(it.toRealPath()) })
}

internal fun localNode(
    project: Project,
    paths: List<Path>,
): File? {
    check(isProjectTrusted(project)) { "Select a trusted project to run Node.js." }
    requireLocalNodeEnvironment(project.getEelDescriptor(), paths.map { it.getEelDescriptor() })
    val interpreter = NodeJsInterpreterManager.getInstance(project).getInterpreter(false)
    val executable = (interpreter as? NodeJsLocalInterpreter)?.interpreterSystemDependentPath?.let(::File)

    val isLocal = interpreter == null || interpreter is NodeJsLocalInterpreter
    executable?.takeIf(File::isAbsolute)?.let {
        requireLocalNodeEnvironment(LocalEelDescriptor, listOf(it.toPath().getEelDescriptor()))
    }
    return resolveLocalNode(executable, isLocalInterpreter = isLocal) {
        nodeOnPath(System.getenv("PATH"))
    }?.also { requireLocalExecutionPaths(paths + listOf(it.toPath())) }
}

internal fun resolveLocalNode(
    configured: File?,
    isLocalInterpreter: Boolean = true,
    fromPath: () -> File?,
): File? {
    check(isLocalInterpreter) { "A non-local Node.js interpreter is selected. Host PATH fallback is not supported." }
    return configured?.takeIf { it.isAbsolute && it.isExecutableFile() } ?: fromPath()
}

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
