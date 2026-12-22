package org.taigaui.designtokens.cli

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.taigaui.designtokens.core.TaigaCatalogStore
import org.taigaui.designtokens.core.TaigaLocalProject
import org.taigaui.designtokens.core.catalogApiResult
import org.taigaui.designtokens.core.catalogSearchResult
import org.taigaui.designtokens.core.findExample
import org.taigaui.designtokens.core.generationContextResult
import org.taigaui.designtokens.core.iconSearchResult
import org.taigaui.designtokens.core.jsonArray
import org.taigaui.designtokens.core.jsonStrings
import org.taigaui.designtokens.core.limitedJson
import org.taigaui.designtokens.core.putDocumentation
import org.taigaui.designtokens.core.scanAngularTemplates
import org.taigaui.designtokens.documentation.discovery.TaigaApiCatalog
import org.taigaui.designtokens.settings.TaigaNetworkAccess
import org.taigaui.designtokens.settings.TaigaNetworkMode
import java.nio.file.Files
import java.nio.file.Path

internal class TaigaCli(
    private val args: CliArguments,
    cache: Path,
) {
    private val mode =
        if (args.command == CliCommand.CACHE_UPDATE && !args.offline) {
            TaigaNetworkMode.ONLINE
        } else {
            TaigaNetworkMode.OFFLINE_ONLY
        }
    private val store = TaigaCatalogStore(cache, TaigaNetworkAccess { mode })
    private val project = TaigaLocalProject(args.project, store)

    fun execute(): CliResponse {
        require(Files.exists(args.project) || args.command in SKIP_PATH_PRECHECK) {
            "Project path does not exist: ${args.project}"
        }

        return when (args.command) {
            CliCommand.SEARCH, CliCommand.API, CliCommand.EXAMPLES, CliCommand.CONTEXT -> documentation()
            CliCommand.INSPECT -> inspectProject(project.inspect(), mode)
            CliCommand.DOCTOR -> doctor(args.project, project.inspect(), store, mode)
            CliCommand.VALIDATE -> validateProject(args)
            CliCommand.TEMPLATES -> templates()
            CliCommand.TOKENS -> tokens()
            CliCommand.ICONS -> icons()
            CliCommand.MIGRATION -> inspectMigration(args.project, project.installed?.majorVersion, store)
            CliCommand.CACHE_STATUS, CliCommand.CACHE_UPDATE ->
                cacheCommand(args, project.installed?.majorVersion, store)
        }
    }

    private fun templates(): CliResponse {
        val report = scanAngularTemplates(args.project, args.limit)
        val code =
            when {
                report["partial"].toString() == "true" -> 4
                report.getValue("findings").jsonArray.isNotEmpty() -> 1
                else -> 0
            }
        return CliResponse(report, code)
    }

    private fun documentation(): CliResponse {
        val snapshot =
            project.documentation(args.version) ?: return cliError(
                1,
                "documentation_unavailable",
                "Select an app with installed Taiga UI 4.x or 5.x, or pass --version.",
            )
        val catalog = TaigaApiCatalog(snapshot)
        val version = project.installed?.version
        val query = args.value

        return when (args.command) {
            CliCommand.SEARCH -> {
                val matches = catalog.search(query)
                val data = catalogSearchResult(catalog, matches, args.limit, version)
                val summary =
                    matches
                        .take(args.limit)
                        .joinToString("\n") { match ->
                            "${match.entry.entity.title}\t${match.entry.entity.sectionId}"
                        }.ifEmpty { "No API matches." }
                CliResponse(data, if (matches.isEmpty()) 1 else 0, summary)
            }
            CliCommand.CONTEXT -> CliResponse(generationContextResult(project.installed, snapshot.index, args.compact))
            CliCommand.API, CliCommand.EXAMPLES -> {
                val match = findExample(query, snapshot, catalog)
                val response =
                    if (args.command == CliCommand.API) {
                        catalogApiResult(match.entry, query, version, snapshot.index)
                    } else {
                        buildJsonObject {
                            put("installedVersion", version)
                            putDocumentation(snapshot.index)
                            put("matched", if (match.entry == null) 0 else 1)
                            put("results", listOf(match).jsonArray { it.toJson(true) })
                        }
                    }
                val available = match.entry != null && (args.command == CliCommand.API || match.entry.example != null)
                CliResponse(response, if (available) 0 else 1)
            }
            else -> error("Expected a documentation command.")
        }
    }

    private fun tokens(): CliResponse {
        val tokens = project.tokens(args.value)
        val data =
            buildJsonObject {
                put("scope", "installed_declarations")
                put("total", tokens.size)
                put(
                    "matches",
                    tokens.entries.toList().limitedJson(args.limit) { (name, declarations) ->
                        buildJsonObject {
                            put("name", name)
                            put("packages", declarations.mapNotNull { it.packageName }.distinct().jsonStrings())
                        }
                    },
                )
            }
        val names =
            tokens.keys
                .take(args.limit)
                .joinToString("\n")
                .ifEmpty { "No installed design tokens match." }
        return CliResponse(data, if (tokens.isEmpty()) 1 else 0, names)
    }

    private fun icons(): CliResponse {
        val names =
            if (args.cdn) {
                store.iconCache
                    .read()
                    ?.catalog
                    ?.names
                    .orEmpty()
            } else {
                project.icons()
            }
        val data = iconSearchResult(names, args.value, args.limit, mode)
        return CliResponse(data, if (data.getValue("total").jsonPrimitive.int == 0) 1 else 0)
    }
}

private val SKIP_PATH_PRECHECK = setOf(CliCommand.CACHE_STATUS, CliCommand.CACHE_UPDATE, CliCommand.VALIDATE)
