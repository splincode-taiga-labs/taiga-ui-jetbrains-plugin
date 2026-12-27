package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.project
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.provider.getEelDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.taigaui.designtokens.project.isSelectableProjectDirectory
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

internal suspend fun taigaSourceResult(
    source: String,
    action: suspend (Project, VirtualFile) -> JsonObject,
): McpToolCallResult {
    val project = currentCoroutineContext().project

    return try {
        withContext(Dispatchers.IO) {
            action(project, project.taigaMcpSource(source)).toMcpResult().also {
                project.service<TaigaMcpSessionStatus>().successfulCall.set(true)
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: IllegalStateException) {
        McpToolCallResult.error(error.message ?: "Could not inspect this Taiga UI workspace.")
    } catch (error: IOException) {
        McpToolCallResult.error(error.message ?: "Could not read this Taiga UI workspace.")
    }
}

internal suspend fun Project.taigaMcpSource(source: String): VirtualFile {
    val root = taigaMcpRoot()
    val environment = getEelDescriptor()
    val selected = resolveTaigaMcpPath(root, source)

    requireTaigaEelPath(environment, selected.getEelDescriptor())
    val file = VirtualFileManager.getInstance().refreshAndFindFileByNioPath(selected)
    if (file != null) {
        val resolved = file.toNioPath()
        requireTaigaEelPath(environment, resolved.getEelDescriptor())
        requireTaigaResolvedPath(selected, resolved)
    }
    val valid =
        readAction {
            file != null &&
                !file.`is`(VFileProperty.SYMLINK) &&
                (if (file.isDirectory) file else file.parent)?.isSelectableProjectDirectory(this) == true
        }

    return checkNotNull(
        file.takeIf {
            valid
        },
    ) { "Select a local project file or directory outside dependencies and symlinks." }
}

internal fun resolveTaigaMcpPath(
    root: Path,
    source: String,
): Path {
    val path =
        try {
            root.fileSystem.getPath(source)
        } catch (error: InvalidPathException) {
            throw IllegalStateException("Invalid project-relative path.", error)
        }

    check(source.isNotBlank() && !path.isAbsolute && path.none { it.toString() == ".." }) {
        "Use a path inside the IDE project, relative to its root."
    }
    val selected = root.resolve(path).normalize()
    check(selected.startsWith(root)) { "Use a path inside the IDE project, relative to its root." }

    return selected
}

internal fun requireTaigaResolvedPath(
    selected: Path,
    resolved: Path,
) {
    check(selected.normalize() == resolved.normalize()) {
        "The resolved file does not match the selected project path."
    }
}

internal fun Project.taigaMcpRoot(): Path {
    val root = Path.of(checkNotNull(basePath) { "The open project has no local root." }).normalize()
    requireTaigaEelPath(getEelDescriptor(), root.getEelDescriptor())
    return root
}

internal fun requireTaigaEelPath(
    projectEnvironment: EelDescriptor,
    pathEnvironment: EelDescriptor,
) {
    check(projectEnvironment == pathEnvironment) {
        "The selected path does not belong to the project execution environment."
    }
}

internal fun JsonObject.toMcpResult(): McpToolCallResult = McpToolCallResult.text(toString(), this)

internal const val TAIGA_SOURCE =
    "Project-relative file or directory. Use '.' for the root or a source file in the desired monorepo app."
internal const val TAIGA_SEARCH_LIMIT = "Maximum number of matches. Defaults to 20 and must be between 1 and 50."
