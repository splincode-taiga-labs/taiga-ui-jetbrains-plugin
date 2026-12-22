package org.taigaui.designtokens.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.documentation.TaigaApiProperty
import org.taigaui.designtokens.documentation.TaigaDocsGuide
import org.taigaui.designtokens.documentation.TaigaDocsIndex
import org.taigaui.designtokens.documentation.TaigaEntityDoc
import org.taigaui.designtokens.documentation.TaigaUiProjectContext
import org.taigaui.designtokens.documentation.discovery.TaigaApiCatalog
import org.taigaui.designtokens.documentation.discovery.TaigaApiMatch
import org.taigaui.designtokens.icons.IconBrowserSnippet
import org.taigaui.designtokens.icons.filterIconNames
import org.taigaui.designtokens.settings.TaigaNetworkMode

internal fun catalogSearchResult(
    catalog: TaigaApiCatalog?,
    matches: List<TaigaApiMatch>,
    limit: Int,
    installedVersion: String?,
    compact: Boolean = false,
) = buildJsonObject {
    put("installedVersion", installedVersion)
    putDocumentation(catalog?.index)
    if (catalog == null) {
        put(
            "message",
            "Documentation is unavailable. Use taiga_ui_api_at at a source location for installed API.",
        )
    }
    put("total", matches.size)
    put(
        "matches",
        matches.limitedJson(limit) { match ->
            val entry = match.entry
            buildJsonObject {
                put("sectionId", entry.entity.sectionId)
                put("title", entry.entity.title)
                put("kind", entry.entity.kind.name)
                put("packages", entry.packages.jsonStrings())
                if (!compact) {
                    put("symbols", entry.entity.publicSymbols.jsonStrings())
                    put("selectors", entry.entity.selectors.jsonStrings())
                    put("summary", entry.summary)
                }
                put("hasExample", entry.entity.example != null)
                put("documentationUrl", entry.entity.documentationUri.toString())
            }
        },
    )
}

internal fun catalogApiResult(
    entry: TaigaEntityDoc?,
    sectionId: String,
    installedVersion: String?,
    index: TaigaDocsIndex?,
) = buildJsonObject {
    put("installedVersion", installedVersion)
    putDocumentation(index)
    put("status", if (entry == null) "unavailable" else "available")
    if (entry == null) {
        put("sectionId", sectionId)
        put(
            "message",
            "This entry is unavailable. Use taiga_ui_api_at at a source location for installed API.",
        )
        return@buildJsonObject
    }
    put("sectionId", entry.sectionId)
    put("title", entry.title)
    put("kind", entry.kind.name)
    put("description", entry.description?.take(4_000))
    put("documentationUrl", entry.documentationUri.toString())
    put("documentedInputs", entry.inputs.jsonArray(::propertyInfo))
    put("documentedOutputs", entry.outputs.jsonArray(::propertyInfo))
    put("example", entry.example?.code?.take(6_000))
    put("exampleLanguage", entry.example?.language)
}

internal fun generationContextResult(
    context: TaigaUiProjectContext?,
    index: TaigaDocsIndex?,
    compact: Boolean = false,
): kotlinx.serialization.json.JsonObject {
    val checklist = index?.guides?.get(TaigaDocsGuide.GENERATION_CHECKLIST)
    val commonMistakes = index?.guides?.get(TaigaDocsGuide.COMMON_MISTAKES)

    return buildJsonObject {
        put("installedVersion", context?.version)
        put(
            "installedPackages",
            context
                ?.installedPackages
                .orEmpty()
                .sorted()
                .jsonStrings(),
        )
        putDocumentation(index)
        if (compact) {
            put("guidanceOmitted", checklist != null || commonMistakes != null)
        } else {
            put("checklist", checklist?.take(4_000))
            put("commonMistakes", commonMistakes?.take(4_000))
        }
    }
}

internal fun iconSearchResult(
    catalog: List<String>,
    query: String,
    limit: Int,
    networkMode: TaigaNetworkMode,
): kotlinx.serialization.json.JsonObject {
    val icons = filterIconNames(catalog, query)

    return buildJsonObject {
        put("total", icons.size)
        put("status", if (catalog.isEmpty()) "unavailable" else "available")
        put("networkPolicy", networkMode.name)
        put(
            "matches",
            icons.limitedJson(limit) { name ->
                buildJsonObject {
                    put("name", name)
                    put("element", IconBrowserSnippet.ELEMENT.render(name))
                    put("iconStart", IconBrowserSnippet.ICON_START.render(name))
                }
            },
        )
    }
}

internal fun JsonObjectBuilder.putDocumentation(index: TaigaDocsIndex?) {
    val provenance = index?.provenance

    put(
        "documentation",
        buildJsonObject {
            put("available", index != null)
            put("major", index?.source?.majorVersion)
            put("origin", provenance?.origin?.name)
            put("stale", provenance?.isStale)
            put("retrievedAt", provenance?.retrievedAt?.toString())
            put("sourceRevision", provenance?.sourceRevision)
            put("retrievedDate", provenance?.bundledDate?.toString())
        },
    )
}

internal fun propertyInfo(value: TaigaApiProperty) =
    buildJsonObject {
        put("name", value.name)
        put("signature", value.signature.take(2_000))
        put("type", value.documentedType?.take(2_000))
        put("description", value.description?.take(500))
    }

internal fun Iterable<String>.jsonStrings(): JsonArray = jsonArray(::JsonPrimitive)

internal fun <T> Iterable<T>.jsonArray(transform: (T) -> JsonElement): JsonArray = JsonArray(map(transform))

internal fun <T> List<T>.limitedJson(
    limit: Int,
    transform: (T) -> JsonElement,
): JsonArray {
    check(limit in 1..50) { "The result limit must be between 1 and 50." }

    return take(limit).jsonArray(transform)
}
