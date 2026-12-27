package org.taigaui.designtokens.diagnostics

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness
import org.taigaui.designtokens.documentation.TaigaUiVersionDetector
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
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
    private var visitedFiles = 0

    fun readAngularProjects() {
        checkCancelled()
        val config = root.resolve("angular.json")
        if (Files.notExists(config, LinkOption.NOFOLLOW_LINKS)) return
        val projects = readProjects(config)
        if (projects == null) {
            partial = true
            return
        }

        val nxWorkspace = Files.isRegularFile(root.resolve("nx.json"), LinkOption.NOFOLLOW_LINKS)
        for ((_, entry) in projects.entrySet()) {
            checkCancelled()
            val directory = (entry as? JsonObject)?.get("root") ?: entry.takeIf { nxWorkspace }
            val path =
                runCatching {
                    directory
                        ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                        ?.asString
                        ?.let(root::resolve)
                }.getOrNull()
            if (path == null || !add(path)) partial = true
        }
    }

    private fun readProjects(config: Path): JsonObject? =
        runCatching {
            if (Files.isRegularFile(config, LinkOption.NOFOLLOW_LINKS)) {
                val bytes = Files.newInputStream(config).use { it.readNBytes(MAX_WORKSPACE_CONFIG_BYTES + 1) }
                if (bytes.size > MAX_WORKSPACE_CONFIG_BYTES) return@runCatching null

                val content =
                    StandardCharsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(bytes))
                        .toString()
                val workspace = GSON.fromJson(content, JsonObject::class.java)
                // Angular's workspace schema allows projects to be omitted.
                if (workspace != null && !workspace.has("projects")) {
                    JsonObject()
                } else {
                    workspace?.get("projects") as? JsonObject
                }
            } else {
                null
            }
        }.getOrNull()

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
        if (!visitEntry()) return FileVisitResult.TERMINATE
        if (attrs.isDirectory && !isExcluded(file)) partial = true
        if (attrs.isRegularFile && file.fileName.toString() in APP_MANIFESTS) add(file.parent)
        return FileVisitResult.CONTINUE
    }

    override fun visitFileFailed(
        file: Path,
        exc: IOException,
    ): FileVisitResult {
        partial = true
        return if (visitEntry()) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
    }

    private fun visitEntry(): Boolean {
        checkCancelled()
        val withinLimit = ++visitedFiles <= MAX_VISITED_FILES
        if (!withinLimit) partial = true
        return withinLimit
    }

    private fun add(directory: Path): Boolean {
        val candidate = directory.toAbsolutePath().normalize()
        if (!isAdmittedDirectory(candidate)) return false
        val withinLimit = candidate in directories || directories.size < 200
        if (withinLimit) directories.add(candidate) else partial = true
        return withinLimit
    }

    private fun isAdmittedDirectory(candidate: Path): Boolean =
        candidate.startsWith(root) &&
            Files.isDirectory(candidate) &&
            generateSequence(candidate, Path::getParent)
                .takeWhile { it != root }
                .none { Files.isSymbolicLink(it) || isExcluded(it) }

    private fun isExcluded(path: Path): Boolean =
        path.fileName.toString().let { it.startsWith('.') || it in EXCLUDED_DIRECTORIES }

    private companion object {
        const val MAX_WORKSPACE_CONFIG_BYTES = 1_048_576
        const val MAX_VISITED_FILES = 20_000
        val GSON = GsonBuilder().setStrictness(Strictness.LENIENT).create()
        val EXCLUDED_DIRECTORIES = setOf("node_modules", "build", "dist", "coverage", "vendor")
        val APP_MANIFESTS = setOf("package.json", "project.json")
    }
}
