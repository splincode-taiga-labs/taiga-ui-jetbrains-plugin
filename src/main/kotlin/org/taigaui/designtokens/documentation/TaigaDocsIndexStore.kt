package org.taigaui.designtokens.documentation

import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import java.time.Duration
import java.time.Instant

internal class TaigaDocsIndexStore(
    private val coroutineScope: CoroutineScope,
    private val repository: TaigaDocsRepository,
    private val now: () -> Instant = Instant::now,
) {
    private val lock = Any()
    private val snapshots = mutableMapOf<TaigaDocsSource, TaigaDocsIndex>()
    private val generations = mutableMapOf<TaigaDocsSource, Long>()
    private val pendingLoads = mutableMapOf<TaigaDocsSource, Deferred<TaigaDocsIndex?>>()
    private val pendingRefreshes = mutableMapOf<TaigaDocsSource, Deferred<TaigaDocsIndex?>>()
    private val lastRefreshAttempts = mutableMapOf<TaigaDocsSource, Instant>()

    fun cached(source: TaigaDocsSource): TaigaDocsIndex? = synchronized(lock) { snapshots[source] }

    fun cachedForLookup(source: TaigaDocsSource): TaigaDocsIndex? =
        cached(source)?.also { index -> scheduleRefresh(source, index) }

    suspend fun indexFor(source: TaigaDocsSource): TaigaDocsIndex? {
        cachedForLookup(source)?.let { return it }

        return initialLoad(source).await() ?: cachedForLookup(source)
    }

    suspend fun refresh(source: TaigaDocsSource): TaigaDocsIndex? =
        refreshLoad(source, allowCachedFallback = true).await() ?: cached(source)

    fun invalidate(
        source: TaigaDocsSource,
        removeDiskCache: Boolean = false,
    ) {
        val jobs =
            synchronized(lock) {
                generations[source] = (generations[source] ?: 0L) + 1L
                snapshots.remove(source)
                lastRefreshAttempts.remove(source)

                listOfNotNull(
                    pendingLoads.remove(source),
                    pendingRefreshes.remove(source),
                )
            }

        jobs.forEach { job -> job.cancel() }

        if (removeDiskCache) {
            repository.invalidate(source)
        }
    }

    fun clearMemory() {
        val jobs =
            synchronized(lock) {
                val currentJobs = (pendingLoads.values + pendingRefreshes.values).distinct()

                snapshots.clear()
                generations.clear()
                pendingLoads.clear()
                pendingRefreshes.clear()
                lastRefreshAttempts.clear()
                currentJobs
            }

        jobs.forEach { job -> job.cancel() }
    }

    private fun initialLoad(source: TaigaDocsSource): Deferred<TaigaDocsIndex?> =
        synchronized(lock) {
            pendingLoads[source] ?: createInitialLoad(source).also { created ->
                pendingLoads[source] = created
                created.invokeOnCompletion {
                    synchronized(lock) {
                        if (pendingLoads[source] === created) {
                            pendingLoads.remove(source)
                        }
                    }
                }
            }
        }

    private fun createInitialLoad(source: TaigaDocsSource): Deferred<TaigaDocsIndex?> {
        val expectedGeneration = generations[source] ?: 0L

        return coroutineScope.async(Dispatchers.IO + CoroutineName("Taiga UI documentation index load")) {
            val result = repository.load(source) ?: return@async null
            val published = publish(source, expectedGeneration, result.index)

            if (published && result.refreshRecommended) {
                scheduleRefresh(source, result.index)
            }

            result.index.takeIf { published }
        }
    }

    private fun scheduleRefresh(
        source: TaigaDocsSource,
        index: TaigaDocsIndex,
    ) {
        synchronized(lock) {
            val current = now()
            val retrieved = index.provenance?.retrievedAt
            val fresh = retrieved != null && retrieved.plus(FRESHNESS).isAfter(current)
            val throttled = lastRefreshAttempts[source]?.plus(RETRY_INTERVAL)?.isAfter(current) == true

            if (snapshots[source] === index && !fresh && !throttled &&
                pendingRefreshes[source] == null && repository.allowsAutomaticRefresh()
            ) {
                refreshLoad(source, allowCachedFallback = false)
            }
        }
    }

    private fun refreshLoad(
        source: TaigaDocsSource,
        allowCachedFallback: Boolean,
    ): Deferred<TaigaDocsIndex?> =
        synchronized(lock) {
            pendingRefreshes[source]
                ?: createRefreshLoad(source, allowCachedFallback).also { created ->
                    lastRefreshAttempts[source] = now()
                    pendingRefreshes[source] = created
                    created.invokeOnCompletion {
                        synchronized(lock) {
                            if (pendingRefreshes[source] === created) {
                                pendingRefreshes.remove(source)
                            }
                        }
                    }
                }
        }

    private fun createRefreshLoad(
        source: TaigaDocsSource,
        allowCachedFallback: Boolean,
    ): Deferred<TaigaDocsIndex?> {
        val expectedGeneration = generations[source] ?: 0L

        return coroutineScope.async(Dispatchers.IO + CoroutineName("Taiga UI documentation index refresh")) {
            val result =
                if (allowCachedFallback) {
                    repository.loadFresh(source, explicit = true)
                        ?: if (cached(source) == null) repository.loadLocal(source) else null
                } else {
                    repository.loadFresh(source)
                }
            val index = result?.index ?: return@async null

            index.takeIf { publish(source, expectedGeneration, index) }
        }
    }

    private fun publish(
        source: TaigaDocsSource,
        expectedGeneration: Long,
        index: TaigaDocsIndex,
    ): Boolean =
        synchronized(lock) {
            if ((generations[source] ?: 0L) != expectedGeneration) {
                false
            } else {
                snapshots[source] = index
                true
            }
        }

    private companion object {
        val FRESHNESS: Duration = Duration.ofHours(6)
        val RETRY_INTERVAL: Duration = Duration.ofMinutes(15)
    }
}
