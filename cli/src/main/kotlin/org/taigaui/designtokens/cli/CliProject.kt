package org.taigaui.designtokens.cli

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.taigaui.designtokens.core.TaigaCatalogStore
import org.taigaui.designtokens.core.inspectProjectResult
import org.taigaui.designtokens.core.jsonArray
import org.taigaui.designtokens.core.jsonStrings
import org.taigaui.designtokens.diagnostics.TaigaDoctorReport
import org.taigaui.designtokens.diagnostics.inspectTaigaWorkspace
import org.taigaui.designtokens.diagnostics.installedTaigaSkills
import org.taigaui.designtokens.diagnostics.toMarkdown
import org.taigaui.designtokens.documentation.TaigaDocsGuide
import org.taigaui.designtokens.documentation.TaigaDocsSources
import org.taigaui.designtokens.migration.RUN_NX_MIGRATIONS
import org.taigaui.designtokens.migration.TaigaMigrationCli
import org.taigaui.designtokens.migration.prepareExistingNxMigration
import org.taigaui.designtokens.migration.prepareNewTaigaMigration
import org.taigaui.designtokens.settings.TaigaNetworkMode
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

internal fun inspectProject(
    report: TaigaDoctorReport,
    mode: TaigaNetworkMode,
): CliResponse =
    CliResponse(inspectProjectResult(report, mode), if (report.packages.isEmpty()) 1 else 0, report.toMarkdown())

internal fun doctor(
    project: Path,
    report: TaigaDoctorReport,
    store: TaigaCatalogStore,
    mode: TaigaNetworkMode,
): CliResponse {
    val workspace = inspectTaigaWorkspace(project)
    val documentation =
        report.sources
            ?.documentation
            ?.source
            ?.let(store::localDocumentation)
    val data =
        buildJsonObject {
            inspectProjectResult(report, mode).forEach { (key, value) -> put(key, value) }
            put(
                "workspace",
                buildJsonObject {
                    put("mixed", workspace.mixed)
                    put("partial", workspace.partial)
                    put(
                        "apps",
                        workspace.apps.jsonArray { app ->
                            buildJsonObject {
                                put("path", app.directory)
                                put("version", app.version)
                                put("major", app.major)
                            }
                        },
                    )
                },
            )
            put("offlineDocumentationAvailable", documentation != null)
            put("documentationRefreshRecommended", documentation?.refreshRecommended)
            put(
                "integrations",
                buildJsonObject {
                    put("cli", "running")
                    put("mcp", "requires_ide")
                    put("skills", installedTaigaSkills(workspace.root).jsonStrings())
                    put("cdnProbe", "offline")
                },
            )
        }
    return CliResponse(data, if (report.packages.isEmpty() && workspace.apps.isEmpty()) 1 else 0)
}

internal fun inspectMigration(
    project: Path,
    installedMajor: Int?,
    store: TaigaCatalogStore,
): CliResponse {
    val path = project.toRealPath()
    val folder = path.takeIf(Files::isDirectory) ?: path.parent
    val workspace =
        generateSequence(folder, Path::getParent).firstOrNull {
            Files.isRegularFile(it.resolve("nx.json")) || Files.isRegularFile(it.resolve("angular.json"))
        }
            ?: return cliError(
                1,
                "migration_unavailable",
                "No Angular or Nx workspace was found above the selected path.",
            )
    val guide =
        TaigaDocsSources
            .forMajor(5)
            ?.let(store::localDocumentation)
            ?.index
            ?.guides
            ?.get(TaigaDocsGuide.MIGRATION)
            ?.replace("{CURRENT_MAJOR}", "4")
            ?.replace("{NEXT_MAJOR}", "5")
            ?.take(12_000)
    val details =
        try {
            if (Files.isRegularFile(workspace.resolve("nx.json")) &&
                Files.exists(workspace.resolve("migrations.json"), LinkOption.NOFOLLOW_LINKS)
            ) {
                existingMigration(folder, workspace)
            } else {
                newMigration(folder, workspace)
            }
        } catch (error: IllegalStateException) {
            buildJsonObject {
                put("status", if (installedMajor == 5) "already_v5" else "migration_unavailable")
                put("message", error.message)
            }
        }
    return CliResponse(
        buildJsonObject {
            details.forEach { (key, value) -> put(key, value) }
            put("guideUrl", "https://taiga-ui.dev/migration-guide/")
            put("guide", guide)
        },
        if (details.getValue("status").jsonPrimitive.content == "migration_unavailable") 1 else 0,
    )
}

private fun existingMigration(
    folder: Path,
    workspace: Path,
) = prepareExistingNxMigration(folder, workspace).let { plan ->
    buildJsonObject {
        put("status", "existing")
        put("cli", plan.workspace.cli.command)
        put("revision", plan.revision)
        put("migrations", plan.migrations.jsonStrings())
        put(
            "commands",
            listOf(listOf(plan.workspace.cli.command) + RUN_NX_MIGRATIONS).jsonArray { it.jsonStrings() },
        )
    }
}

private fun newMigration(
    folder: Path,
    workspace: Path,
) = prepareNewTaigaMigration(folder, workspace).let { plan ->
    val cli = plan.workspace.cli
    val commands =
        buildList {
            add(listOf(cli.command) + cli.updateArguments)
            if (cli == TaigaMigrationCli.NX) add(listOf(cli.command) + RUN_NX_MIGRATIONS)
        }
    buildJsonObject {
        put("status", "available")
        put("cli", cli.command)
        put("revision", plan.revision)
        put("commands", commands.jsonArray { it.jsonStrings() })
    }
}
