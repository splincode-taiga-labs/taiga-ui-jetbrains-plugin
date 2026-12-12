package org.taigaui.designtokens.diagnostics

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.taigaui.designtokens.documentation.TaigaUiVersionDetector
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal data class TaigaWorkspaceApp(
    val directory: String,
    val version: String,
    val major: Int,
    val packageScopeIdentity: String,
)

internal data class TaigaWorkspaceReport(
    val root: Path,
    val apps: List<TaigaWorkspaceApp>,
    val partial: Boolean,
) {
    val mixed: Boolean
        get() = apps.map(TaigaWorkspaceApp::major).distinct().size > 1
}

internal fun inspectTaigaWorkspace(
    source: Path,
    projectRoot: Path? = null,
    checkCancelled: () -> Unit = {},
): TaigaWorkspaceReport {
    val path = source.toAbsolutePath().normalize()
    val folder = path.takeIf(Files::isDirectory) ?: path.parent ?: return TaigaWorkspaceReport(path, emptyList(), false)
    val root =
        projectRoot?.toAbsolutePath()?.normalize()
            ?: generateSequence(folder, Path::getParent).firstOrNull(::isWorkspaceRoot)
            ?: folder
    val detector = TaigaUiVersionDetector()
    val finder = TaigaAppFinder(root, checkCancelled)
    finder.readAngularProjects()
    Files.walkFileTree(root, emptySet(), 6, finder)

    val apps =
        finder.directories
            .mapNotNull { candidate ->
                checkCancelled()
                detector.detect(candidate)?.let { context ->
                    val directory = root.relativize(candidate).joinToString("/").ifEmpty { "." }
                    TaigaWorkspaceApp(directory, context.version, context.majorVersion, context.packageScopeIdentity)
                }
            }.sortedBy(TaigaWorkspaceApp::directory)
    return TaigaWorkspaceReport(root, apps, finder.partial)
}

private fun isWorkspaceRoot(path: Path): Boolean =
    listOf("nx.json", "angular.json", "pnpm-workspace.yaml", ".pnp.cjs").any { Files.isRegularFile(path.resolve(it)) }

internal class TaigaAppFinder(
    private val root: Path,
    private val checkCancelled: () -> Unit,
) : SimpleFileVisitor<Path>() {
    val directories = linkedSetOf<Path>()
    var partial = false
        private set
    private var visitedDirectories = 0

    fun readAngularProjects() {
        val config = root.resolve("angular.json")
        if (!Files.isRegularFile(config) || Files.isSymbolicLink(config)) return
        val projects =
            runCatching {
                Files.newBufferedReader(config).use { reader ->
                    (JsonParser.parseReader(reader) as? JsonObject)?.get("projects") as? JsonObject
                }
            }.getOrNull() ?: return
        for ((_, entry) in projects.entrySet()) {
            val directory =
                (entry as? JsonObject)
                    ?.get("root")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            runCatching { directory?.asString?.let(root::resolve)?.let(::add) }
        }
    }

    override fun preVisitDirectory(
        dir: Path,
        attrs: BasicFileAttributes,
    ): FileVisitResult {
        checkCancelled()
        return when {
            dir != root && isExcluded(dir) -> FileVisitResult.SKIP_SUBTREE
            ++visitedDirectories > 2_000 || directories.size >= 200 -> {
                partial = true
                FileVisitResult.TERMINATE
            }
            else -> FileVisitResult.CONTINUE
        }
    }

    override fun visitFile(
        file: Path,
        attrs: BasicFileAttributes,
    ): FileVisitResult {
        if (attrs.isDirectory && !isExcluded(file)) partial = true
        if (attrs.isRegularFile && file.fileName.toString() in APP_MANIFESTS) add(file.parent)
        return FileVisitResult.CONTINUE
    }

    override fun visitFileFailed(
        file: Path,
        exc: IOException,
    ): FileVisitResult {
        partial = true
        return FileVisitResult.CONTINUE
    }

    private fun add(directory: Path) {
        val candidate = directory.toAbsolutePath().normalize()
        if (!candidate.startsWith(root) || !Files.isDirectory(candidate)) return
        val parts = generateSequence(candidate, Path::getParent).takeWhile { it != root }
        if (parts.any { Files.isSymbolicLink(it) || isExcluded(it) }) return
        if (directories.size < 200) directories.add(candidate) else partial = true
    }

    private fun isExcluded(path: Path): Boolean =
        path.fileName.toString().let { it.startsWith('.') || it in EXCLUDED_DIRECTORIES }

    private companion object {
        val EXCLUDED_DIRECTORIES = setOf("node_modules", "build", "dist", "coverage", "vendor")
        val APP_MANIFESTS = setOf("package.json", "project.json")
    }
}
