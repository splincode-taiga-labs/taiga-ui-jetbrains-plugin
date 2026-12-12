package org.taigaui.designtokens.documentation

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.taigaui.designtokens.project.VfsEventPaths
import org.taigaui.designtokens.settings.taigaIdeCacheRoot
import org.taigaui.designtokens.settings.taigaNetworkAccess
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@Service(Service.Level.APP)
internal class TaigaDocsCatalog(
    coroutineScope: CoroutineScope,
) {
    val diskCache = TaigaDocsCache(taigaIdeCacheRoot().resolve("documentation"))
    val indexStore =
        TaigaDocsIndexStore(
            coroutineScope,
            TaigaDocsRepository(cache = diskCache, network = taigaNetworkAccess(), bundled = TaigaBundledDocs::load),
        )
}

@Service(Service.Level.PROJECT)
@Suppress("TooManyFunctions")
internal class TaigaDocsService(
    private val project: Project,
    private val coroutineScope: CoroutineScope,
) {
    private val versionDetector = TaigaUiVersionDetector()
    private val catalog by lazy { service<TaigaDocsCatalog>() }
    private val diskCache get() = catalog.diskCache
    private val indexStore get() = catalog.indexStore
    private val contextLock = Any()
    private val projectContexts = mutableMapOf<Path, CachedContext>()
    private var contextGeneration = 0L

    init {
        if (!project.isDisposed) {
            project.messageBus.connect().subscribe(
                VirtualFileManager.VFS_CHANGES,
                object : BulkFileListener {
                    override fun after(events: List<VFileEvent>) {
                        invalidatePackageContexts(events.flatMap(VfsEventPaths::from))
                    }
                },
            )
        }
    }

    internal fun invalidatePackageContexts(paths: Collection<Path>) {
        if (paths.any(::isPackageChange)) {
            clearContexts()
        }
    }

    private fun isPackageChange(path: Path): Boolean =
        path.fileName?.toString() in PACKAGE_FILES ||
            path.any { segment -> segment.toString() == "@taiga-ui" } ||
            path.fileName?.toString() == "node_modules"

    suspend fun snapshotFor(sourceFile: Path): TaigaDocsSnapshot? {
        val context = detectContext(sourceFile) ?: return null
        return indexForMajor(context.majorVersion)?.let { TaigaDocsSnapshot(context, it) }
    }

    suspend fun indexForMajor(major: Int): TaigaDocsIndex? =
        TaigaDocsSources.forMajor(major)?.let { indexStore.indexFor(it) }

    suspend fun refresh(sourceFile: Path): TaigaDocsSnapshot? {
        val context = detectContext(sourceFile)
        val source = context?.let { TaigaDocsSources.forMajor(it.majorVersion) }
        val index = source?.let { indexStore.refresh(it) }

        return if (context != null && index != null) TaigaDocsSnapshot(context, index) else null
    }

    @Suppress("ReturnCount")
    fun cachedSnapshotFor(sourceFile: Path): TaigaDocsSnapshot? {
        val context =
            synchronized(contextLock) {
                val key = sourceFile.normalized()
                val cached = projectContexts[key] ?: return@synchronized null

                if (cached.detectedAt.elapsedNow() >= CONTEXT_MAX_AGE) {
                    projectContexts.remove(key)
                    null
                } else {
                    cached.context
                }
            } ?: return null
        val index =
            TaigaDocsSources
                .forMajor(context.majorVersion)
                ?.let { indexStore.cached(it, refreshIfNeeded = true) }
                ?: return null

        return TaigaDocsSnapshot(context, index)
    }

    fun warmUp(sourceFile: Path) {
        if (project.isDisposed) {
            return
        }

        coroutineScope.launch(Dispatchers.IO + CoroutineName("Taiga UI documentation warmup")) {
            snapshotFor(sourceFile)
        }
    }

    fun cachedIndexFor(majorVersion: Int): TaigaDocsIndex? =
        TaigaDocsSources.forMajor(majorVersion)?.let { indexStore.cached(it) }

    fun cacheStatusFor(source: TaigaDocsSource): TaigaDocsCacheStatus =
        when {
            indexStore.cached(source) != null -> TaigaDocsCacheStatus.IN_MEMORY
            diskCache.hasContent(source) -> TaigaDocsCacheStatus.ON_DISK
            else -> TaigaDocsCacheStatus.NOT_CACHED
        }

    fun invalidate(
        majorVersion: Int,
        removeDiskCache: Boolean = false,
    ) {
        synchronized(contextLock) {
            contextGeneration++
            projectContexts.entries.removeIf { entry -> entry.value.context.majorVersion == majorVersion }
        }
        TaigaDocsSources.forMajor(majorVersion)?.let { source ->
            indexStore.invalidate(source, removeDiskCache)
        }
    }

    internal fun clearMemory() {
        clearContexts()
        indexStore.clearMemory()
    }

    suspend fun detectContext(sourceFile: Path): TaigaUiProjectContext? {
        val normalized = sourceFile.normalized()

        while (true) {
            val generation = synchronized(contextLock) { contextGeneration }
            val context = withContext(Dispatchers.IO) { versionDetector.detect(normalized) }

            synchronized(contextLock) {
                if (generation == contextGeneration) {
                    if (context == null) {
                        projectContexts.remove(normalized)
                    } else {
                        projectContexts[normalized] = CachedContext(context, TimeSource.Monotonic.markNow())
                    }
                    return context
                }
            }
        }
    }

    private fun clearContexts() {
        synchronized(contextLock) {
            contextGeneration++
            projectContexts.clear()
        }
    }

    private fun Path.normalized(): Path = toAbsolutePath().normalize()

    private data class CachedContext(
        val context: TaigaUiProjectContext,
        val detectedAt: TimeMark,
    )

    private companion object {
        val CONTEXT_MAX_AGE = 30.seconds
        val PACKAGE_FILES =
            setOf("package.json", "package-lock.json", "pnpm-lock.yaml", "yarn.lock", ".pnp.cjs", ".pnp.data.json")
    }
}
