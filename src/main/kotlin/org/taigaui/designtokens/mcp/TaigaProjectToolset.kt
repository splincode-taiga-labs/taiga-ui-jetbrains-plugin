package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolset
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.intellij.mcpserver.annotations.McpToolHintValue.FALSE
import com.intellij.mcpserver.annotations.McpToolHintValue.TRUE
import com.intellij.mcpserver.annotations.McpToolHints
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.service
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.core.iconSearchResult
import org.taigaui.designtokens.core.inspectProjectResult
import org.taigaui.designtokens.core.jsonArray
import org.taigaui.designtokens.core.scanAngularTemplates
import org.taigaui.designtokens.diagnostics.TaigaDoctorFindings
import org.taigaui.designtokens.diagnostics.TaigaDoctorMode
import org.taigaui.designtokens.diagnostics.TaigaProjectDoctor
import org.taigaui.designtokens.diagnostics.UpgradeImpact
import org.taigaui.designtokens.diagnostics.collectTaigaDoctorFindings
import org.taigaui.designtokens.diagnostics.upgradeImpact
import org.taigaui.designtokens.documentation.TaigaDocsService
import org.taigaui.designtokens.icons.CdnIconCatalogCache
import org.taigaui.designtokens.icons.IconCompletionService
import org.taigaui.designtokens.localNode
import org.taigaui.designtokens.migration.TAIGA_V5_MIGRATION_GUIDE
import org.taigaui.designtokens.project.requireTaigaIndexes
import org.taigaui.designtokens.releases.TaigaReleaseFeed
import org.taigaui.designtokens.releases.TaigaReleaseVersion
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import org.taigaui.designtokens.settings.taigaIdeCacheRoot
import org.taigaui.designtokens.units.RemUnitConverter
import java.nio.file.Path

@Suppress("FunctionName", "unused")
class TaigaProjectToolset : McpToolset {
    @McpTool
    @McpToolHints(readOnlyHint = TRUE, destructiveHint = FALSE, openWorldHint = FALSE)
    @McpDescription(
        "Read Project Doctor's installed Taiga UI versions, mismatches, and available token, icon, and documentation sources. Does not change files or fetch documentation.",
    )
    suspend fun taiga_ui_inspect_project(
        @McpDescription(TAIGA_SOURCE) source: String,
    ): McpToolCallResult =
        taigaSourceResult(source) { project, file ->
            val docs = project.service<TaigaDocsService>()
            val doctor = TaigaProjectDoctor(cdnIconCache = CdnIconCatalogCache(taigaIdeCacheRoot().resolve("icons")))
            val report = doctor.inspectWithSources(file.toNioPath(), docs::cacheStatusFor)
            val result = inspectProjectResult(report, service<TaigaDesignTokensSettings>().networkMode)
            val connection = taigaMcpConnectionName(Path.of(checkNotNull(project.basePath)), PathManager.getConfigDir())
            JsonObject(
                result +
                    mapOf(
                        "webStormConnection" to JsonPrimitive(connection),
                        "webStormSession" to JsonPrimitive(project.service<TaigaMcpSessionStatus>().id),
                    ),
            )
        }

    @McpTool
    @McpToolHints(readOnlyHint = TRUE, destructiveHint = FALSE, openWorldHint = FALSE)
    @McpDescription(
        "Run Taiga UI Project Doctor inspections for the selected Angular/Nx app, or inspect v4-to-v5 migration findings. Read-only and bounded to 500 source files.",
    )
    suspend fun taiga_ui_inspect_app(
        @McpDescription(TAIGA_SOURCE) source: String,
        @McpDescription(
            "Use templates for a saved app directory (Node.js, read-only), app for diagnostics, upgrade for a v4-to-v5 impact preview, or migration for post-upgrade findings.",
        ) mode: String = "app",
        @McpDescription(TAIGA_SEARCH_LIMIT) limit: Int = 20,
        @McpDescription("Exact stable v5 release required for upgrade, for example 5.36.0.")
        targetVersion: String = "",
        @McpDescription("Optional project-relative TypeScript file in an app with the target already installed.")
        targetSource: String = "",
    ): McpToolCallResult =
        taigaSourceResult(source) { project, file ->
            check(limit in 1..50) { "The result limit must be between 1 and 50." }
            check(mode == "upgrade" || (targetVersion.isEmpty() && targetSource.isEmpty())) {
                "Target parameters require upgrade mode."
            }
            if (mode == "templates") {
                val context = currentCoroutineContext()
                val path = file.toNioPath()
                val node = localNode(project, listOf(path))?.absolutePath
                return@taigaSourceResult scanAngularTemplates(path, limit, node) {
                    context.ensureActive()
                    check(!project.isDisposed) { "Project closed." }
                }
            }
            val doctorMode =
                when (mode) {
                    "app" -> TaigaDoctorMode.APP
                    "migration", "upgrade" -> TaigaDoctorMode.MIGRATION
                    else -> error("Use app, upgrade or migration for the inspection mode.")
                }
            project.requireTaigaIndexes()
            val path = file.toNioPath()
            val upgrade =
                if (mode == "upgrade") {
                    val reference = targetSource.takeIf { it.isNotEmpty() }?.let { project.taigaMcpSource(it) }
                    project.upgradeImpact(path, targetVersion, reference)
                } else {
                    null
                }
            val report =
                checkNotNull(collectTaigaDoctorFindings(project, path, doctorMode, limit, upgrade)) {
                    "No application matches this source and inspection mode."
                }
            report.appResult(mode, upgrade)
        }

    @McpTool
    @McpToolHints(readOnlyHint = TRUE, destructiveHint = FALSE, openWorldHint = TRUE)
    @McpDescription(
        "Check the newest stable GitHub release in the installed Taiga UI major. Uses cached release information in Cache first and Offline only. Reports cache freshness. Does not post a notification.",
    )
    suspend fun taiga_ui_check_release(
        @McpDescription(TAIGA_SOURCE) source: String,
    ): McpToolCallResult =
        taigaSourceResult(source) { _, file ->
            val version = TaigaProjectDoctor().inspect(file.toNioPath()).reference?.version
            val installed =
                checkNotNull(version?.let(TaigaReleaseVersion::parse)) {
                    "No installed Taiga UI release version was found for this source."
                }
            val release = service<TaigaReleaseFeed>().lookup(installed.major)
            val latest = release.version

            buildJsonObject {
                put("installed", version)
                put("latest", latest?.tag)
                put("status", if (latest == null) "unavailable" else "available")
                put("freshness", release.freshness)
                put("networkPolicy", service<TaigaDesignTokensSettings>().networkMode.name)
                put("releaseUrl", latest?.url)
                put("updateAvailable", latest?.let { it > installed })
            }
        }

    @McpTool
    @McpToolHints(readOnlyHint = FALSE, destructiveHint = TRUE, openWorldHint = TRUE)
    @McpDescription(
        "Find icon names and Angular snippets from the same effective catalog as the Taiga UI icon browser. May load the configured catalog.",
    )
    suspend fun taiga_ui_search_icons(
        @McpDescription(TAIGA_SOURCE) source: String,
        @McpDescription("Case-insensitive icon name filter. Use an empty string to browse.") query: String,
        @McpDescription(TAIGA_SEARCH_LIMIT) limit: Int = 20,
    ): McpToolCallResult =
        taigaSourceResult(source) { project, file ->
            val catalog = project.service<IconCompletionService>().loadNow(file.toNioPath())
            iconSearchResult(catalog, query, limit, service<TaigaDesignTokensSettings>().networkMode)
        }

    @McpTool
    @McpToolHints(readOnlyHint = TRUE, destructiveHint = FALSE, openWorldHint = FALSE)
    @McpDescription(
        "Convert a CSS rem value using the plugin's 16px root font size. Returns the exact decimal pixel value and a CSS snippet.",
    )
    suspend fun taiga_ui_convert_rem(
        @McpDescription("Signed decimal number without a unit, at most 40 characters. Example: '1.25'.") rem: String,
    ): McpToolCallResult {
        val value =
            rem.takeIf { it.length <= 40 && DECIMAL.matches(it) }?.toBigDecimalOrNull()
                ?: return McpToolCallResult.error("Supply a decimal rem value without a unit.")

        return buildJsonObject {
            put("px", JsonPrimitive(RemUnitConverter.toPixels(value)))
            put("css", RemUnitConverter.pxPresentation(value))
        }.toMcpResult()
    }
}

private val DECIMAL = Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)""")

private fun TaigaDoctorFindings.appResult(
    mode: String,
    upgrade: UpgradeImpact?,
): JsonObject =
    buildJsonObject {
        put("application", application)
        put("mode", mode)
        put("inspectedFiles", inspectedFiles)
        put("partial", partial || upgrade != null)
        if (upgrade != null) {
            put("installedVersion", upgrade.installed)
            put("targetVersion", upgrade.target)
            put("targetSelectMetadata", if (upgrade.verifiedTarget) "verified_local" else "unknown")
            put("scanTruncated", partial)
            put("guide", TAIGA_V5_MIGRATION_GUIDE)
            put(
                "limitations",
                "Selected project only. Inspect shared libraries separately. Only verified Select dropdowns in " +
                    "external templates are compared. Import, deprecated token and TODO findings need manual review. " +
                    "Run official schematics and verify the resulting app.",
            )
        }
        put(
            "findings",
            findings.jsonArray { finding ->
                buildJsonObject {
                    put("file", finding.file)
                    put("line", finding.line)
                    put("inspection", finding.inspection)
                    put("message", finding.message)
                    if (upgrade != null) {
                        put("confidence", if (finding.confirmedChange) "confirmed_change" else "manual_review")
                    }
                }
            },
        )
    }
