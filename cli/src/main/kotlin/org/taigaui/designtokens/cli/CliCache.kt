package org.taigaui.designtokens.cli

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.core.TaigaCatalogStore
import org.taigaui.designtokens.core.jsonArray
import org.taigaui.designtokens.core.putDocumentation
import org.taigaui.designtokens.documentation.TaigaDocsSources
import java.time.Instant

internal fun cacheCommand(
    args: CliArguments,
    installedMajor: Int?,
    store: TaigaCatalogStore,
): CliResponse {
    val update = args.command == CliCommand.CACHE_UPDATE
    if (update && args.offline) {
        return cliError(4, "offline", "Cache update requires network access. Existing snapshots remain available.")
    }
    val target = cacheTarget(args, update)
    val docs = cacheMajors(args, installedMajor, update, target).mapNotNull(TaigaDocsSources::forMajor)
    val refreshed = if (update) docs.associateWith(store::updateDocumentation) else emptyMap()
    val refreshIcons = update && target != "documentation"
    val updatedIcons = if (refreshIcons) store.updateIcons() else null
    val failed = refreshed.values.any { it?.persisted != true } || (refreshIcons && updatedIcons?.persisted != true)

    val data =
        buildJsonObject {
            put("status", if (failed) "refresh_incomplete" else "ok")
            put(
                "documentation",
                docs.jsonArray { source ->
                    buildJsonObject {
                        put("major", source.majorVersion)
                        putDocumentation(store.localDocumentation(source)?.index)
                        if (update) put("updated", refreshed[source]?.persisted == true)
                    }
                },
            )
            if (target != "documentation") {
                val icons = store.iconCache.read()
                put(
                    "cdnIcons",
                    buildJsonObject {
                        put("count", icons?.catalog?.names?.size ?: 0)
                        put("fetchedAt", icons?.fetchedAt?.toString())
                        put("fresh", icons?.isFresh(Instant.now()))
                        if (refreshIcons) put("updated", updatedIcons?.persisted == true)
                    },
                )
            }
        }
    return CliResponse(data, if (failed) 4 else 0)
}

private fun cacheTarget(
    args: CliArguments,
    update: Boolean,
): String {
    val target = args.value.ifEmpty { if (update) "documentation" else "all" }
    require(target in setOf("documentation", "icons", "all")) { "Select documentation, icons, or all." }
    require(args.version == null || target != "icons") { "--version applies to the documentation catalog." }
    return target
}

private fun cacheMajors(
    args: CliArguments,
    installedMajor: Int?,
    update: Boolean,
    target: String,
): List<Int> {
    if (target == "icons") return emptyList()
    return args.version
        ?.substringBefore('.')
        ?.toInt()
        ?.let(::listOf)
        ?: if (update && installedMajor in listOf(4, 5)) listOf(requireNotNull(installedMajor)) else listOf(4, 5)
}
