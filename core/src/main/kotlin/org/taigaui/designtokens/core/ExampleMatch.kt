package org.taigaui.designtokens.core

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.documentation.TaigaDocsSnapshot
import org.taigaui.designtokens.documentation.TaigaEntityDoc
import org.taigaui.designtokens.documentation.discovery.TaigaApiCatalog

internal data class ExampleMatch(
    val query: String,
    val entry: TaigaEntityDoc? = null,
    val suggestions: List<TaigaEntityDoc> = emptyList(),
) {
    fun toJson(
        hasDocumentation: Boolean,
        compact: Boolean = false,
        enrich: JsonObjectBuilder.(TaigaEntityDoc) -> Unit = {},
    ) = buildJsonObject {
        put("query", query)
        put(
            "status",
            when {
                entry != null -> "available"
                !hasDocumentation -> "documentation_unavailable"
                suggestions.isNotEmpty() -> "choose_section"
                else -> "not_found"
            },
        )
        entry?.let { section ->
            put("sectionId", section.sectionId)
            if (compact) {
                put("documentedSelectors", section.selectors.sorted().jsonStrings())
            } else {
                put("title", section.title)
                put("documentationUrl", section.documentationUri.toString())
            }
            put("example", section.example?.code?.take(6_000))
            put("exampleLanguage", section.example?.language)
            put("exampleTruncated", (section.example?.code?.length ?: 0) > 6_000)
            enrich(section)
        }
        if (suggestions.isNotEmpty()) {
            put(
                "suggestions",
                suggestions.jsonArray { section ->
                    buildJsonObject {
                        put("sectionId", section.sectionId)
                        put("title", section.title)
                        put("packages", section.packageNames.jsonStrings())
                    }
                },
            )
        }
    }
}

internal fun findExample(
    query: String,
    snapshot: TaigaDocsSnapshot?,
    catalog: TaigaApiCatalog?,
): ExampleMatch {
    val name = query.trim()
    snapshot?.findBySectionId(name)?.let { return ExampleMatch(query, it) }
    val matches = catalog?.search(name).orEmpty()
    val best = matches.firstOrNull()

    return if (best?.isExact == true && matches.getOrNull(1)?.weight != best.weight) {
        ExampleMatch(query, best.entry.entity)
    } else {
        ExampleMatch(query, suggestions = matches.take(5).map { it.entry.entity })
    }
}
