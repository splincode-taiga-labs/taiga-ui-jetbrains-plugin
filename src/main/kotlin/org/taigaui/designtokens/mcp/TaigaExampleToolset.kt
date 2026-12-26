package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolset
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.intellij.mcpserver.annotations.McpToolHintValue.FALSE
import com.intellij.mcpserver.annotations.McpToolHintValue.TRUE
import com.intellij.mcpserver.annotations.McpToolHints
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.core.ExampleMatch
import org.taigaui.designtokens.core.findExample
import org.taigaui.designtokens.core.jsonArray
import org.taigaui.designtokens.core.jsonStrings
import org.taigaui.designtokens.core.putDocumentation
import org.taigaui.designtokens.documentation.TaigaDocsService
import org.taigaui.designtokens.documentation.TaigaEntityDoc
import org.taigaui.designtokens.documentation.discovery.TaigaApiCatalog
import org.taigaui.designtokens.imports.TaigaImportTarget
import org.taigaui.designtokens.imports.verifyTaigaExports

@Suppress("FunctionName", "unused")
class TaigaExampleToolset : McpToolset {
    @McpTool
    @McpToolHints(readOnlyHint = FALSE, destructiveHint = TRUE, openWorldHint = TRUE)
    @McpDescription(
        "Read documented Taiga UI examples for up to ten API names in the selected app. " +
            "Use a source file to check documented exports against installed packages. " +
            "Read exportVerification for the result of that check. " +
            "Pass an exact section ID to select an ambiguous match. Does not modify project files.",
    )
    suspend fun taiga_ui_get_examples(
        @McpDescription(TAIGA_SOURCE) source: String,
        @McpDescription(
            "1 to 10 titles, public symbols, Angular selectors, or exact section IDs, up to 150 characters each.",
        )
        names: List<String>,
        @McpDescription("Include selectors and refer repeated sections to their first result by sectionId.")
        compact: Boolean = false,
    ): McpToolCallResult =
        taigaSourceResult(source) { project, file ->
            check(names.size in 1..10 && names.all { it.isNotBlank() && it.length <= 150 }) {
                "Provide 1 to 10 nonblank API names of at most 150 characters each."
            }
            val docs = project.service<TaigaDocsService>()
            val path = file.toNioPath()
            val snapshot = docs.snapshotFor(path)
            val catalog = snapshot?.let(::TaigaApiCatalog)
            val matches = names.map { findExample(it, snapshot, catalog) }
            val candidates =
                matches
                    .mapNotNull(ExampleMatch::entry)
                    .flatMap { it.importCandidates(snapshot?.projectContext?.installedPackages.orEmpty()) }
                    .distinct()
            val verified = verifyExports(project, file, candidates)
            val version = snapshot?.projectContext?.version ?: docs.detectContext(path)?.version

            val seen = mutableSetOf<String>()
            buildJsonObject {
                if (compact) put("source", source)
                put("installedVersion", version)
                putDocumentation(snapshot?.index)
                put("matched", matches.count { it.entry != null })
                put(
                    "results",
                    matches.jsonArray { match ->
                        val id = match.entry?.sectionId
                        if (compact && id != null && !seen.add(id)) {
                            return@jsonArray buildJsonObject {
                                put("query", match.query)
                                put("status", "reference")
                                put("sectionId", id)
                            }
                        }
                        match.toJson(snapshot != null, compact) { section ->
                            val confirmed =
                                section.importCandidates(section.packageNames).filter(verified.orEmpty()::contains)
                            put(
                                "verifiedExports",
                                confirmed.jsonArray { target ->
                                    buildJsonObject {
                                        put("symbol", target.symbol)
                                        put("package", target.packageName)
                                    }
                                },
                            )
                            put(
                                "exportVerification",
                                exportVerification(section, confirmed, !file.isDirectory, verified == null),
                            )
                        }
                    },
                )
            }
        }
}

private fun exportVerification(
    section: TaigaEntityDoc,
    confirmed: List<TaigaImportTarget>,
    hasSourceFile: Boolean,
    indexesUnavailable: Boolean,
) = buildJsonObject {
    val unconfirmed = section.publicSymbols - confirmed.map { it.symbol }.toSet()
    put(
        "status",
        when {
            section.publicSymbols.isEmpty() || section.packageNames.isEmpty() -> "no_candidates"
            !hasSourceFile -> "source_file_required"
            confirmed.isEmpty() -> "unconfirmed"
            unconfirmed.isNotEmpty() -> "partial"
            else -> "verified"
        },
    )
    if (hasSourceFile && unconfirmed.isNotEmpty() && section.packageNames.isNotEmpty()) {
        put(
            "reason",
            if (indexesUnavailable) {
                "Project indexes are not available; installed exports were not verified."
            } else {
                "Check the installed package public exports and TypeScript resolution from this source file."
            },
        )
    }
    put("unconfirmedSymbols", unconfirmed.sorted().jsonStrings())
}

private fun TaigaEntityDoc.importCandidates(installed: Set<String>): List<TaigaImportTarget> =
    packageNames
        .filter(installed::contains)
        .flatMap { name -> publicSymbols.map { TaigaImportTarget(it, name) } }

private fun verifyExports(
    project: Project,
    file: VirtualFile,
    candidates: List<TaigaImportTarget>,
): Set<TaigaImportTarget>? =
    when {
        candidates.isEmpty() || file.isDirectory -> emptySet()
        DumbService.isDumb(project) -> null
        else ->
            ReadAction
                .nonBlocking<Set<TaigaImportTarget>?> {
                    if (DumbService.isDumb(project)) {
                        null
                    } else {
                        PsiManager
                            .getInstance(project)
                            .findFile(file)
                            ?.verifyTaigaExports(candidates)
                            .orEmpty()
                    }
                }.withDocumentsCommitted(project)
                .expireWith(project)
                .executeSynchronously()
    }
