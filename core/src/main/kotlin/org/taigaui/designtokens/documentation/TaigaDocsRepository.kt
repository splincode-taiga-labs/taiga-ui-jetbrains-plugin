package org.taigaui.designtokens.documentation

import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.NetworkRequestKind
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import org.taigaui.designtokens.settings.TaigaNetworkMode
import java.io.IOException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Flow

internal fun interface TaigaDocsFetcher {
    fun fetch(source: TaigaDocsSource): String?
}

internal enum class TaigaDocsLoadOrigin {
    DISK_CACHE,
    BUNDLED,
    REMOTE,
}

internal data class TaigaDocsLoadResult(
    val index: TaigaDocsIndex,
    val origin: TaigaDocsLoadOrigin,
    val refreshRecommended: Boolean = false,
    val persisted: Boolean = false,
)

internal class TaigaDocsRepository(
    private val fetcher: TaigaDocsFetcher = HttpTaigaDocsFetcher(),
    private val cache: TaigaDocsCache,
    private val parser: TaigaDocsParser = TaigaDocsParser(),
    private val network: TaigaNetworkAccess = TaigaNetworkAccess { TaigaNetworkMode.ONLINE },
    private val bundled: (TaigaDocsSource) -> TaigaDocsLoadResult? = { null },
) {
    fun load(source: TaigaDocsSource): TaigaDocsLoadResult? = loadLocal(source) ?: loadFresh(source)

    fun refresh(source: TaigaDocsSource): TaigaDocsLoadResult? = loadFresh(source, explicit = true) ?: loadLocal(source)

    fun loadLocal(source: TaigaDocsSource): TaigaDocsLoadResult? = loadCached(source) ?: bundled(source)

    fun allowsAutomaticRefresh(): Boolean = network.allowsRequest()

    fun allowsExplicitRefresh(): Boolean = network.allowsRequest(explicit = true)

    fun loadCached(source: TaigaDocsSource): TaigaDocsLoadResult? =
        cache
            .read(source)
            ?.let { content ->
                parser.parse(
                    source,
                    content,
                    TaigaDocsProvenance(TaigaDocsLoadOrigin.DISK_CACHE, retrievedAt = cache.modifiedAt(source)),
                )
            }?.let { index ->
                TaigaDocsLoadResult(
                    index = index,
                    origin = TaigaDocsLoadOrigin.DISK_CACHE,
                    refreshRecommended = !cache.isFresh(source, TAIGA_DOCS_FRESHNESS),
                )
            }

    fun loadFresh(
        source: TaigaDocsSource,
        explicit: Boolean = false,
    ): TaigaDocsLoadResult? {
        val content =
            network
                .request(explicit) { fetcher.fetch(source) }
                ?.takeIf { it.isNotBlank() && it.toByteArray(StandardCharsets.UTF_8).size <= TAIGA_DOCS_MAX_BYTES }
        val provenance = TaigaDocsProvenance(TaigaDocsLoadOrigin.REMOTE, retrievedAt = Instant.now())
        val index = content?.let { parser.parse(source, it, provenance) }
        val persisted = content != null && index != null && cache.write(source, content)

        return index?.let {
            TaigaDocsLoadResult(
                index = it,
                origin = TaigaDocsLoadOrigin.REMOTE,
                persisted = persisted,
            )
        }
    }

    fun invalidate(source: TaigaDocsSource): Boolean = cache.invalidate(source)
}

internal val TAIGA_DOCS_FRESHNESS: Duration = Duration.ofHours(6)

private class HttpTaigaDocsFetcher : TaigaDocsFetcher {
    private val client =
        HttpClient
            .newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()

    override fun fetch(source: TaigaDocsSource): String? =
        runCatching {
            val request =
                HttpRequest
                    .newBuilder(source.contentUri)
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "text/plain")
                    .GET()
                    .build()
            NetworkRequestDiagnostics.record(NetworkRequestKind.DOCUMENTATION)
            val response = client.send(request) { BoundedDocsSubscriber() }

            response.body().takeIf { response.statusCode() in HTTP_SUCCESS }
        }.getOrNull()

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(3)
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(8)
        val HTTP_SUCCESS = 200..299
    }
}

private class BoundedDocsSubscriber(
    private val downstream: HttpResponse.BodySubscriber<String> =
        HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8),
) : HttpResponse.BodySubscriber<String> by downstream {
    private lateinit var upstream: Flow.Subscription
    private var remaining = TAIGA_DOCS_MAX_BYTES.toLong()

    override fun onSubscribe(subscription: Flow.Subscription) {
        upstream = subscription
        downstream.onSubscribe(subscription)
    }

    override fun onNext(item: List<ByteBuffer>) {
        if (remaining < 0) return

        remaining -= item.sumOf { it.remaining().toLong() }
        if (remaining < 0) {
            upstream.cancel()
            downstream.onError(IOException("Documentation response exceeds the byte limit"))
        } else {
            downstream.onNext(item)
        }
    }

    override fun onError(throwable: Throwable) {
        if (remaining >= 0) downstream.onError(throwable)
    }

    override fun onComplete() {
        if (remaining >= 0) downstream.onComplete()
    }
}
