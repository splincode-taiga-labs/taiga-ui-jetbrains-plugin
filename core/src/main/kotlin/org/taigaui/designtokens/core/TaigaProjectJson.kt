package org.taigaui.designtokens.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.diagnostics.TaigaDoctorPackage
import org.taigaui.designtokens.diagnostics.TaigaDoctorReport
import org.taigaui.designtokens.settings.TaigaNetworkMode

internal fun inspectProjectResult(
    report: TaigaDoctorReport,
    networkMode: TaigaNetworkMode,
): JsonObject {
    val sources = report.sources

    return buildJsonObject {
        put("networkPolicy", networkMode.name)
        put(
            "networkRequests",
            buildJsonObject {
                NetworkRequestDiagnostics.snapshot().forEach { (kind, count) -> put(kind.key, count) }
            },
        )
        put("version", report.reference?.version)
        put("versionSource", report.reference?.name)
        put("packages", report.packages.jsonArray(::packageInfo))
        if (sources != null) {
            put(
                "sources",
                buildJsonObject {
                    put("designTokens", sources.designTokens.jsonStrings())
                    put("icons", sources.icons)
                    sources.cdnIconCache?.let { cache ->
                        put(
                            "cdnIconCache",
                            buildJsonObject {
                                put("freshness", cache.freshness)
                                val count =
                                    cache.snapshot
                                        ?.catalog
                                        ?.names
                                        ?.size ?: 0
                                put("count", count)
                                put("fetchedAt", cache.snapshot?.fetchedAt?.toString())
                            },
                        )
                    }
                    put("documentation", sources.documentation?.cacheStatus?.name)
                    put("documentationMajor", sources.documentation?.source?.majorVersion)
                    put("bundledDocumentation", sources.documentation?.bundledAvailable)
                },
            )
        }
    }
}

private fun packageInfo(value: TaigaDoctorPackage) =
    buildJsonObject {
        put("name", value.name)
        put("version", value.version)
        put("expectedVersion", value.expectedVersion)
    }
