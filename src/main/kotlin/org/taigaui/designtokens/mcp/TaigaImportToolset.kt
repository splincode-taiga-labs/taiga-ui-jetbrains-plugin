package org.taigaui.designtokens.mcp

import com.intellij.lang.javascript.psi.JSFile
import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolset
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.intellij.mcpserver.annotations.McpToolHintValue.FALSE
import com.intellij.mcpserver.annotations.McpToolHintValue.TRUE
import com.intellij.mcpserver.annotations.McpToolHints
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiModificationTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.completion.FolderColorPreview
import org.taigaui.designtokens.completion.FolderColorPreviewDialog
import org.taigaui.designtokens.core.jsonArray
import org.taigaui.designtokens.imports.TaigaImportMove
import org.taigaui.designtokens.imports.findTaigaImportMoves
import org.taigaui.designtokens.imports.taigaImports
import org.taigaui.designtokens.imports.taigaPackageName
import org.taigaui.designtokens.project.requireTaigaIndexes

@Suppress("FunctionName", "unused")
class TaigaImportToolset : McpToolset {
    @McpTool
    @McpToolHints(readOnlyHint = TRUE, destructiveHint = FALSE, openWorldHint = FALSE)
    @McpDescription("Preview simple incorrect Taiga UI imports using the installed exports. Does not change files.")
    suspend fun taiga_ui_preview_import_fixes(
        @McpDescription(TYPESCRIPT_SOURCE) source: String,
    ): McpToolCallResult =
        taigaSourceResult(source) { project, file ->
            val plan = taigaImportPlan(project, file)

            buildJsonObject {
                put("revision", plan.revision)
                put("total", plan.edits.size)
                put(
                    "replacements",
                    plan.edits.jsonArray { edit ->
                        buildJsonObject {
                            put("symbol", edit.symbol)
                            put("from", edit.original)
                            put("to", edit.replacement)
                        }
                    },
                )
            }
        }

    @McpTool
    @McpToolHints(readOnlyHint = FALSE, destructiveHint = TRUE, openWorldHint = FALSE)
    @McpDescription("Apply import fixes after reviewing the diff and confirming in WebStorm. Preview first.")
    suspend fun taiga_ui_apply_import_fixes(
        @McpDescription(TYPESCRIPT_SOURCE) source: String,
        @McpDescription("Revision returned by taiga_ui_preview_import_fixes.") revision: String,
    ): McpToolCallResult =
        taigaSourceResult(source) { project, file ->
            val plan = taigaImportPlan(project, file)
            check(plan.revision == revision) { "The imports or installed exports changed. Preview again." }

            when {
                plan.edits.isEmpty() -> importResult("no_changes")
                ApplicationManager.getApplication().isHeadlessEnvironment -> importResult("confirmation_required")
                else -> confirmImports(project, plan)
            }
        }
}

internal fun taigaImportPlan(
    project: Project,
    file: VirtualFile,
): TaigaImportPlan {
    check(!file.isDirectory && file.extension == "ts") { "Select an existing TypeScript file." }
    project.requireTaigaIndexes()

    return ReadAction
        .nonBlocking<TaigaImportPlan> {
            project.requireTaigaIndexes()
            val psi = checkNotNull(PsiManager.getInstance(project).findFile(file) as? JSFile)
            val document = checkNotNull(FileDocumentManager.getInstance().getDocument(file))
            check(document.textLength <= MAX_IMPORT_FILE_LENGTH) { "Select a TypeScript file of at most 1 MiB." }
            val preview = buildTaigaImportPreview(psi)
            val snapshot = ImportSnapshot(file.path, document, document.modificationStamp)
            val revisions = ImportRevisions.capture(project)

            TaigaImportPlan(file, snapshot, revisions, preview)
        }.withDocumentsCommitted(project)
        .expireWith(project)
        .executeSynchronously()
}

internal fun buildTaigaImportPreview(file: JSFile): TaigaImportPreview {
    val original = file.text
    val importedPackages = file.taigaImports().mapNotNull { it.taigaPackageName }.toSet()
    val edits =
        findTaigaImportMoves(file)
            .filterNot { move -> move.targetPackage in importedPackages }
            .mapNotNull(TaigaImportMove::simpleEdit)
            .sortedBy { edit -> edit.start }
    check(edits.size <= MAX_IMPORT_FIXES) { "Too many import fixes. Select a smaller file." }
    val proposed = StringBuilder(original)
    edits.asReversed().forEach { edit -> proposed.replace(edit.start, edit.end, edit.replacement) }

    return TaigaImportPreview(original, proposed.toString(), edits)
}

private fun TaigaImportMove.simpleEdit(): ImportEdit? {
    val clause =
        specifier.declaration
            ?.takeIf { declaration ->
                declaration.importSpecifiers.size == 1 && declaration.importedBindings.isEmpty()
            }?.fromClause ?: return null
    val text = clause.text
    val literal = text.trim().removePrefix("from").trim()

    return if (literal == "'$currentPackage'" || literal == "\"$currentPackage\"") {
        val start = clause.textRange.startOffset + text.indexOf(currentPackage)

        ImportEdit(start, start + currentPackage.length, symbol, currentPackage, targetPackage)
    } else {
        null
    }
}

internal data class ImportEdit(
    val start: Int,
    val end: Int,
    val symbol: String,
    val original: String,
    val replacement: String,
)

internal data class TaigaImportPreview(
    val original: String,
    val proposed: String,
    val edits: List<ImportEdit>,
)

internal data class ImportSnapshot(
    val path: String,
    val document: Document,
    val stamp: Long,
)

internal data class ImportRevisions(
    val psi: Long,
    val vfs: Long,
    val roots: Long,
) {
    companion object {
        fun capture(project: Project): ImportRevisions =
            ImportRevisions(
                PsiModificationTracker.getInstance(project).modificationCount,
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS.modificationCount,
                ProjectRootManager.getInstance(project).modificationCount,
            )
    }
}

internal class TaigaImportPlan(
    private val file: VirtualFile,
    private val snapshot: ImportSnapshot,
    private val revisions: ImportRevisions,
    preview: TaigaImportPreview,
) {
    val edits = preview.edits
    val diff = FolderColorPreview(file.name, file.fileType, preview.original, preview.proposed)
    val revision = filePreviewRevision(file, listOf(diff))

    fun apply(project: Project) {
        WriteCommandAction
            .writeCommandAction(project)
            .withName(IMPORT_TITLE)
            .run<RuntimeException> {
                project.requireTaigaIndexes()
                check(
                    file.isValid &&
                        file.isWritable &&
                        file.path == snapshot.path &&
                        snapshot.document.isWritable &&
                        snapshot.document.getRangeGuard(0, snapshot.document.textLength) == null &&
                        snapshot.document.modificationStamp == snapshot.stamp &&
                        revisions == ImportRevisions.capture(project),
                ) { "The imports or installed exports changed. Preview again." }
                edits.asReversed().forEach { edit ->
                    snapshot.document.replaceString(edit.start, edit.end, edit.replacement)
                }
            }
    }
}

internal suspend fun confirmImports(
    project: Project,
    plan: TaigaImportPlan,
    confirm: () -> Boolean = {
        FolderColorPreviewDialog(project, listOf(plan.diff), IMPORT_TITLE).showAndGet()
    },
) = withContext(Dispatchers.EDT) {
    requireTaigaMcpChanges()
    if (project.isDisposed || !confirm()) return@withContext importResult("cancelled")

    currentCoroutineContext().ensureActive()
    requireTaigaMcpChanges()
    check(!project.isDisposed) { "The project is closed." }
    plan.apply(project)
    importResult("applied")
}

private fun importResult(status: String) = buildJsonObject { put("status", status) }

private const val TYPESCRIPT_SOURCE = "Project-relative path to an existing TypeScript file."
private const val IMPORT_TITLE = "Fix Taiga UI Imports"
private const val MAX_IMPORT_FILE_LENGTH = 1024 * 1024
private const val MAX_IMPORT_FIXES = 500
