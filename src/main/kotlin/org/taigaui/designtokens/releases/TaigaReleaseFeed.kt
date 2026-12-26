package org.taigaui.designtokens.releases

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.intellij.openapi.components.Service
import com.intellij.util.io.HttpRequests
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.NetworkRequestKind
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import org.taigaui.designtokens.settings.taigaIdeCacheRoot
import org.taigaui.designtokens.settings.taigaNetworkAccess
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.toKotlinDuration

@Service(Service.Level.APP)
internal class TaigaReleaseFeed {
    private val mutex = Mutex()
    private var checkedAt: TimeMark? = null
    private var refreshInterval = RELEASE_RETRY_INTERVAL
    private var cacheLoaded = false

    @Volatile
    private var snapshot = ReleaseSnapshot(emptyMap(), null)

    suspend fun latestFor(
        major: Int,
        fetch: (() -> Map<Int, TaigaReleaseVersion>)? = null,
        clock: TimeSource = TimeSource.Monotonic,
    ): TaigaReleaseVersion? = lookup(major, fetch, clock).version

    suspend fun lookup(
        major: Int,
        fetch: (() -> Map<Int, TaigaReleaseVersion>)? = null,
        clock: TimeSource = TimeSource.Monotonic,
        options: TaigaReleaseLookupOptions =
            TaigaReleaseLookupOptions(
                network = if (fetch == null) taigaNetworkAccess() else null,
                cache = if (fetch == null) TaigaReleaseCache(taigaIdeCacheRoot().resolve("releases")) else null,
            ),
    ): TaigaReleaseLookup =
        mutex.withLock {
            restoreCache(clock, options.cache)

            if (options.network?.allowsRequest(options.explicit) == false) return@withLock snapshot.lookup(major)

            refreshIfNeeded(fetch, clock, options)
            snapshot.lookup(major)
        }

    private suspend fun restoreCache(
        clock: TimeSource,
        cache: TaigaReleaseCache?,
    ) {
        if (cacheLoaded || cache == null) return

        val restored = withContext(Dispatchers.IO) { cache.read() }
        cacheLoaded = true
        if (restored != null && snapshot.releases.isEmpty()) {
            val age = Duration.between(restored.retrievedAt, Instant.now()).toKotlinDuration()
            val retrieved = clock.markNow() - age
            snapshot = ReleaseSnapshot(restored.releases, retrieved)
            checkedAt = retrieved
            refreshInterval = RELEASE_CHECK_INTERVAL
        }
    }

    private suspend fun refreshIfNeeded(
        fetch: (() -> Map<Int, TaigaReleaseVersion>)?,
        clock: TimeSource,
        options: TaigaReleaseLookupOptions,
    ) {
        if (checkedAt?.elapsedNow()?.let { it < refreshInterval } == true) return

        val updated =
            runInterruptible(Dispatchers.IO) {
                val load = fetch ?: { fetchStableReleases() }
                if (options.network == null) load() else options.network.request(options.explicit) { load() }
            } ?: return

        val now = clock.markNow()
        if (updated.isNotEmpty()) {
            snapshot = ReleaseSnapshot(updated, now)
            withContext(Dispatchers.IO) {
                options.cache?.write(updated, Instant.now())
            }
        }
        checkedAt = now
        refreshInterval = if (updated.isEmpty()) RELEASE_RETRY_INTERVAL else RELEASE_CHECK_INTERVAL
    }

    private data class ReleaseSnapshot(
        val releases: Map<Int, TaigaReleaseVersion>,
        val retrievedAt: TimeMark?,
    ) {
        fun lookup(major: Int): TaigaReleaseLookup {
            val version = releases[major]
            val freshness =
                when {
                    version == null -> "unavailable"
                    retrievedAt?.elapsedNow()?.let { it < RELEASE_CHECK_INTERVAL } == true -> "fresh"
                    else -> "stale"
                }

            return TaigaReleaseLookup(version, freshness)
        }
    }
}

internal data class TaigaReleaseLookupOptions(
    val network: TaigaNetworkAccess? = null,
    val explicit: Boolean = false,
    val cache: TaigaReleaseCache? = null,
) {
    companion object {
        fun forExplicitRequest(): TaigaReleaseLookupOptions =
            TaigaReleaseLookupOptions(
                network = taigaNetworkAccess(),
                explicit = true,
                cache = TaigaReleaseCache(taigaIdeCacheRoot().resolve("releases")),
            )
    }
}

internal data class TaigaReleaseLookup(
    val version: TaigaReleaseVersion?,
    val freshness: String,
)

internal val RELEASE_CHECK_INTERVAL = 6.hours
internal val RELEASE_RETRY_INTERVAL = 15.minutes

internal fun fetchStableReleases(
    url: String = "https://api.github.com/repos/taiga-family/taiga-ui/releases?per_page=100",
): Map<Int, TaigaReleaseVersion> =
    try {
        NetworkRequestDiagnostics.record(NetworkRequestKind.RELEASES)
        HttpRequests
            .request(url)
            .productNameAsUserAgent()
            .accept("application/vnd.github+json")
            .connectTimeout(3_000)
            .readTimeout(8_000)
            .readString()
            .let(::parseTaigaReleases)
    } catch (_: IOException) {
        emptyMap()
    } catch (_: JsonParseException) {
        emptyMap()
    }

internal fun parseTaigaReleases(json: String): Map<Int, TaigaReleaseVersion> {
    val releases = JsonParser.parseString(json).takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return emptyMap()
    val latest = mutableMapOf<Int, TaigaReleaseVersion>()

    releases.mapNotNull(::stableVersion).forEach { version ->
        latest.merge(version.major, version, ::maxOf)
    }

    return latest
}

private fun stableVersion(element: JsonElement): TaigaReleaseVersion? {
    val release =
        (element as? JsonObject)?.takeIf {
            it.flag("draft") == false && it.flag("prerelease") == false
        }
    val tag = release?.get("tag_name")?.takeIf(JsonElement::isJsonPrimitive)?.asString ?: return null

    return TaigaReleaseVersion.parse(tag)?.takeIf { it.stable && it.tag == tag }
}

private fun JsonObject.flag(name: String): Boolean? =
    get(name)
        ?.takeIf(JsonElement::isJsonPrimitive)
        ?.asJsonPrimitive
        ?.takeIf { it.isBoolean }
        ?.asBoolean

internal data class TaigaReleaseVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val stable: Boolean,
) : Comparable<TaigaReleaseVersion> {
    val tag: String
        get() = "v$major.$minor.$patch"

    val url: String
        get() = "https://github.com/taiga-family/taiga-ui/releases/tag/$tag"

    override fun compareTo(other: TaigaReleaseVersion): Int =
        compareValuesBy(
            this,
            other,
            TaigaReleaseVersion::major,
            TaigaReleaseVersion::minor,
            TaigaReleaseVersion::patch,
            TaigaReleaseVersion::stable,
        )

    companion object {
        private val pattern = Regex("""v?(\d+)\.(\d+)\.(\d+)(-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?""")

        fun parse(value: String): TaigaReleaseVersion? {
            val match = pattern.matchEntire(value) ?: return null
            val numbers = match.groupValues.subList(1, 4).mapNotNull(String::toIntOrNull)

            return numbers.takeIf { it.size == 3 }?.let { (major, minor, patch) ->
                TaigaReleaseVersion(major, minor, patch, match.groups[4] == null)
            }
        }
    }
}

internal fun shouldShowRelease(
    installed: TaigaReleaseVersion,
    available: TaigaReleaseVersion,
    lastNotified: TaigaReleaseVersion?,
): Boolean =
    available.stable &&
        available.major == installed.major &&
        available > installed &&
        (lastNotified == null || available > lastNotified)
