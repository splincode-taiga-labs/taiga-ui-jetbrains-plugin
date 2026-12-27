package org.taigaui.designtokens.icons

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.taigaui.designtokens.core.BoundedUtf8BodySubscriber
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.NetworkRequestKind
import org.taigaui.designtokens.packageinfo.TaigaUiPackageLocator
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

internal fun interface IconCatalogFetcher {
    fun fetch(): String?
}

internal sealed interface IconSvgSource {
    val uri: URI

    data class Local(
        val path: Path,
    ) : IconSvgSource {
        override val uri: URI = path.toUri()
    }

    data class Remote(
        override val uri: URI,
    ) : IconSvgSource
}

internal data class IconCatalogEntry(
    val name: String,
    val svgSource: IconSvgSource,
)

internal class IconCatalog(
    entries: List<IconCatalogEntry>,
    val completeLocalRoot: Path? = null,
) {
    private val entriesByName = entries.associateBy(IconCatalogEntry::name)

    val names: List<String> = entriesByName.keys.sorted()

    fun svgSource(iconName: String): IconSvgSource? = entriesByName[iconName]?.svgSource
}

internal enum class IconCatalogCachePolicy(
    val maxAge: Duration?,
) {
    LOCAL(maxAge = null),
    REMOTE_SUCCESS(maxAge = Duration.ofMinutes(15)),
    REMOTE_RETRY(maxAge = Duration.ofSeconds(30)),
}

internal data class IconCatalogLoadResult(
    val catalog: IconCatalog,
    val cachePolicy: IconCatalogCachePolicy,
    val expiresAtMillis: Long? = null,
)

internal class IconCatalogLoader(
    sources: List<IconCatalogSource>,
    private val packageLocator: TaigaUiPackageLocator = TaigaUiPackageLocator(),
) {
    private val sources = sources.toList()
    private val resolvedContexts = ConcurrentHashMap<Path, IconCatalogContext>()

    constructor(remoteFetcher: IconCatalogFetcher = TbankIconCatalogFetcher()) :
        this(defaultIconCatalogSources(remoteFetcher))

    constructor(network: TaigaNetworkAccess, cache: CdnIconCatalogCache) :
        this(
            listOf(
                TdsIconCatalogSource(),
                CachedCdnIconCatalogSource(
                    CdnIconCatalogRepository(
                        network,
                        TbankIconCatalogFetcher(network),
                        cache,
                        explicitFetcher = TbankIconCatalogFetcher(network, explicit = true),
                    ),
                ),
                PublicIconCatalogSource(),
            ),
        )

    fun resolveScopeRoot(sourceFile: Path): Path? =
        packageLocator
            .locate(sourceFile)
            ?.let(IconCatalogContext::from)
            ?.also { context ->
                resolvedContexts[context.scopeRoot] = context
            }?.scopeRoot

    fun load(scopeRoot: Path): List<String> = loadCatalog(scopeRoot).names

    fun loadCatalog(scopeRoot: Path): IconCatalog = loadCatalogWithPolicy(scopeRoot).catalog

    fun loadCatalogWithPolicy(
        scopeRoot: Path,
        explicit: Boolean = false,
    ): IconCatalogLoadResult {
        val normalizedScope = scopeRoot.toAbsolutePath().normalize()
        val context =
            resolvedContexts[normalizedScope]
                ?: IconCatalogContext.from(normalizedScope)

        val source = sources.firstOrNull { it.supports(context) }

        return if (explicit && source is CachedCdnIconCatalogSource) {
            source.refresh()
        } else {
            source?.load(context) ?: EMPTY_CATALOG
        }
    }

    fun loadLocalForInspection(
        scopeRoot: Path,
        checkCanceled: () -> Unit,
    ): IconCatalogLoadResult? {
        val context = resolvedContexts[scopeRoot] ?: return null
        val root = if (context.isProprietary) context.tdsIconsRoot else context.publicIconsRoot
        return LocalIconCatalogScanner().load(root, checkCanceled).takeIf { it.catalog.completeLocalRoot != null }
    }

    fun isAffected(
        scopeRoot: Path,
        changedPath: Path,
    ): Boolean {
        val normalizedScope = scopeRoot.toAbsolutePath().normalize()
        val context = resolvedContexts[normalizedScope]

        return if (context == null) {
            IconCatalogInvalidation.isAffected(normalizedScope, changedPath)
        } else {
            IconCatalogInvalidation.isAffected(context, changedPath)
        }
    }

    fun clearResolvedContexts() {
        resolvedContexts.clear()
    }

    private companion object {
        val EMPTY_CATALOG =
            IconCatalogLoadResult(
                catalog = IconCatalog(emptyList()),
                cachePolicy = IconCatalogCachePolicy.LOCAL,
            )
    }
}

internal object TbankIconCatalogParser {
    fun parse(content: String): List<String> = parseEntries(content).map(IconCatalogEntry::name)

    fun parseEntries(content: String): List<IconCatalogEntry> {
        val root = runCatching { Json.parseToJsonElement(content) as? JsonObject }.getOrNull()
        val icons = root?.get("icons") as? JsonObject ?: return emptyList()

        return icons.entries
            .asSequence()
            .flatMap { (rawPath, members) ->
                val path = normalizeGroupPath(rawPath)
                val names = members as? JsonArray

                if (path == null || names == null) {
                    emptySequence()
                } else {
                    names
                        .asSequence()
                        .filterIsInstance<JsonPrimitive>()
                        .filter(JsonPrimitive::isString)
                        .mapNotNull { name -> createRemoteEntry(path, name.content) }
                }
            }.distinctBy(IconCatalogEntry::name)
            .sortedBy(IconCatalogEntry::name)
            .toList()
    }

    private fun createRemoteEntry(
        path: String,
        rawIconName: String,
    ): IconCatalogEntry? {
        val iconName = normalizeSegment(rawIconName) ?: return null
        val namePath = path.replace('/', '.')
        val uri = runCatching { URI.create("$ICONS_BASE_URL/$path/$iconName.svg") }.getOrNull()

        return uri?.let { sourceUri ->
            IconCatalogEntry(
                name = "$ICON_PREFIX$namePath.$iconName",
                svgSource = IconSvgSource.Remote(sourceUri),
            )
        }
    }

    private fun normalizeGroupPath(rawPath: String): String? {
        val segments = rawPath.split('/').map(String::trim)

        return segments
            .takeIf { values -> values.isNotEmpty() && values.all { segment -> normalizeSegment(segment) != null } }
            ?.joinToString("/")
    }

    private fun normalizeSegment(value: String): String? =
        value
            .trim()
            .takeIf { segment ->
                segment.isNotEmpty() && segment != "." && segment != ".." && segment.all(Char::isIconNameCharacter)
            }
}

internal class TbankIconCatalogFetcher(
    private val network: TaigaNetworkAccess? = null,
    private val explicit: Boolean = false,
) : IconCatalogFetcher {
    private val client =
        HttpClient
            .newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()

    override fun fetch(): String? =
        ICONS_BASE_URLS.firstNotNullOfOrNull { baseUrl ->
            runCatching {
                val request =
                    HttpRequest
                        .newBuilder(URI.create("$baseUrl/data.json"))
                        .timeout(REQUEST_TIMEOUT)
                        .GET()
                        .build()
                val response =
                    if (network == null) {
                        send(request)
                    } else {
                        network.request(explicit) { send(request) }
                    }

                response?.body()?.takeIf {
                    response.statusCode() in HTTP_SUCCESS &&
                        TbankIconCatalogParser.parseEntries(it).isNotEmpty()
                }
            }.getOrNull()
        }

    private fun send(request: HttpRequest): HttpResponse<String> {
        NetworkRequestDiagnostics.record(NetworkRequestKind.ICON_CATALOG)
        return client.send(request) { BoundedUtf8BodySubscriber(CDN_ICON_CATALOG_MAX_BYTES) }
    }

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(3)
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(8)
        val HTTP_SUCCESS = 200..299
    }
}

internal const val ICON_PREFIX = "@tui."
internal const val ICONS_BASE_URL = "https://cdn.tbank.ru/core/design-tokens/v1/web"

internal val ICONS_BASE_URLS =
    listOf(
        ICONS_BASE_URL,
        "https://cdn.tbank-online.com/core/design-tokens/v1/web",
        "https://cdn.t-bank-app.ru/core/design-tokens/v1/web",
    )

internal fun IconSvgSource.candidateUris(): List<URI> {
    val url = uri.toString()
    val sourceBase =
        (this as? IconSvgSource.Remote)
            ?.let { ICONS_BASE_URLS.firstOrNull { baseUrl -> url.startsWith("$baseUrl/") } }

    return if (sourceBase == null) {
        listOf(uri)
    } else {
        val relativePath = url.removePrefix(sourceBase)

        listOf(uri) +
            ICONS_BASE_URLS
                .filterNot { it == sourceBase }
                .map { baseUrl -> URI.create("$baseUrl$relativePath") }
    }
}

internal fun Char.isIconNameCharacter(): Boolean = isLetterOrDigit() || this == '-' || this == '_' || this == '.'
