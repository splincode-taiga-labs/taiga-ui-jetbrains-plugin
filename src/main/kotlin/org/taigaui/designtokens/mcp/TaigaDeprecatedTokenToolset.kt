package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolset
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.intellij.mcpserver.annotations.McpToolHintValue.FALSE
import com.intellij.mcpserver.annotations.McpToolHintValue.TRUE
import com.intellij.mcpserver.annotations.McpToolHints
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.taigaui.designtokens.completion.FolderColorPreview
import org.taigaui.designtokens.completion.FolderColorPreviewDialog
import org.taigaui.designtokens.completion.isLocalStylesheet
import org.taigaui.designtokens.core.jsonArray
import org.taigaui.designtokens.documentation.DesignTokenReferenceAtOffsetFinder
import org.taigaui.designtokens.project.DesignTokenIndexService
import java.security.MessageDigest
import java.util.HexFormat

@Suppress("FunctionName", "unused")
class TaigaDeprecatedTokenToolset : McpToolset {
    @McpTool
    @McpToolHints(readOnlyHint = TRUE, destructiveHint = FALSE, openWorldHint = FALSE)
    @McpDescription(
        "Preview explicit replacements for deprecated Taiga UI token references in one stylesheet. Does not change files.",
    )
    suspend fun taiga_ui_preview_deprecated_tokens(
        @McpDescription(STYLESHEET_SOURCE) source: String,
    ): McpToolCallResult =
        taigaSourceResult(source) { project, file ->
            val plan = deprecatedTokenPlan(project, file)

            buildJsonObject {
                put("revision", plan.revision)
                put("total", plan.edits.size)
                put(
                    "replacements",
                    plan.edits.jsonArray { edit ->
                        buildJsonObject {
                            put("line", edit.line)
                            put("from", edit.original)
                            put("to", edit.replacement)
                        }
                    },
                )
            }
        }

    @McpTool
    @McpToolHints(readOnlyHint = FALSE, destructiveHint = TRUE, openWorldHint = FALSE)
    @McpDescription(
        "Apply deprecated token replacements after reviewing the exact diff and confirming in WebStorm. Preview first.",
    )
    suspend fun taiga_ui_apply_deprecated_tokens(
        @McpDescription(STYLESHEET_SOURCE) source: String,
        @McpDescription("Revision returned by taiga_ui_preview_deprecated_tokens.") revision: String,
    ): McpToolCallResult =
        taigaSourceResult(source) { project, file ->
            val plan = deprecatedTokenPlan(project, file)
            check(plan.revision == revision) { "The stylesheet or token replacements changed. Preview again." }

            when {
                plan.edits.isEmpty() -> deprecatedTokenResult("no_changes")
                ApplicationManager.getApplication().isHeadlessEnvironment ->
                    deprecatedTokenResult("confirmation_required")
                else -> confirmDeprecatedTokens(project, plan)
            }
        }
}

internal suspend fun confirmDeprecatedTokens(
    project: Project,
    plan: DeprecatedTokenPlan,
    confirm: () -> Boolean = {
        FolderColorPreviewDialog(project, listOf(plan.preview), DEPRECATED_TOKEN_TITLE).showAndGet()
    },
) = withContext(Dispatchers.EDT) {
    requireTaigaMcpChanges()
    if (project.isDisposed || !confirm()) return@withContext deprecatedTokenResult("cancelled")

    currentCoroutineContext().ensureActive()
    requireTaigaMcpChanges()
    check(!project.isDisposed) { "The project is closed." }
    plan.apply(project)
    deprecatedTokenResult("applied")
}

internal suspend fun deprecatedTokenPlan(
    project: Project,
    file: VirtualFile,
): DeprecatedTokenPlan {
    check(!file.isDirectory && file.isLocalStylesheet()) { "Select an existing CSS, Less or SCSS file." }
    val index = project.service<DesignTokenIndexService>()
    val tokenRevision = index.modificationCount
    val rootsRevision = ProjectRootManager.getInstance(project).modificationCount
    val source =
        readAction {
            val document =
                checkNotNull(FileDocumentManager.getInstance().getDocument(file)) {
                    "The stylesheet is unavailable."
                }
            check(document.textLength <= MAX_STYLESHEET_LENGTH) { "Select a stylesheet of at most 1 MiB of text." }
            StylesheetSnapshot(file.path, document, document.modificationStamp, document.text)
        }
    val catalog = index.completionTokenCatalog(file.toNioPath())
    val replacements = catalog.associate { entry -> entry.name to entry.deprecation?.replacement }
    var line = 1
    var offset = 0
    val edits =
        DesignTokenReferenceAtOffsetFinder
            .findAll(source.text)
            .mapNotNull { reference ->
                val replacement = replacements[reference.name] ?: return@mapNotNull null
                if (replacement == reference.name || !TOKEN_NAME.matches(replacement)) return@mapNotNull null

                while (offset < reference.startOffset) {
                    if (source.text[offset] == '\n') line++
                    offset++
                }

                DeprecatedTokenEdit(
                    reference.startOffset,
                    reference.endOffset,
                    line,
                    reference.name,
                    replacement,
                )
            }
    check(edits.size <= MAX_REPLACEMENTS) { "Too many replacements. Select a smaller stylesheet." }
    val proposed = StringBuilder(source.text)
    edits.asReversed().forEach { edit -> proposed.replace(edit.start, edit.end, edit.replacement) }
    val preview = FolderColorPreview(file.name, file.fileType, source.text, proposed.toString())

    return DeprecatedTokenPlan(file, source, tokenRevision, rootsRevision, preview, edits)
}

internal class DeprecatedTokenPlan(
    private val file: VirtualFile,
    private val source: StylesheetSnapshot,
    private val tokenRevision: Long,
    private val rootsRevision: Long,
    val preview: FolderColorPreview,
    val edits: List<DeprecatedTokenEdit>,
) {
    val revision: String =
        MessageDigest
            .getInstance("SHA-256")
            .apply {
                for (value in listOf(source.path, preview.original, preview.proposed)) {
                    val bytes = value.toByteArray()
                    update("${bytes.size}:".toByteArray())
                    update(bytes)
                }
            }.digest()
            .let { HexFormat.of().formatHex(it) }

    fun apply(project: Project) {
        WriteCommandAction
            .writeCommandAction(project)
            .withName(DEPRECATED_TOKEN_TITLE)
            .run<RuntimeException> {
                check(
                    file.isValid &&
                        file.isWritable &&
                        file.path == source.path &&
                        source.document.isWritable &&
                        source.document.getRangeGuard(0, source.document.textLength) == null &&
                        source.document.modificationStamp == source.stamp &&
                        project.service<DesignTokenIndexService>().modificationCount == tokenRevision &&
                        ProjectRootManager.getInstance(project).modificationCount == rootsRevision,
                ) { "The stylesheet or token index changed. Preview again." }
                edits.asReversed().forEach { edit ->
                    source.document.replaceString(edit.start, edit.end, edit.replacement)
                }
            }
    }
}

internal data class StylesheetSnapshot(
    val path: String,
    val document: Document,
    val stamp: Long,
    val text: String,
)

internal data class DeprecatedTokenEdit(
    val start: Int,
    val end: Int,
    val line: Int,
    val original: String,
    val replacement: String,
)

private fun deprecatedTokenResult(status: String) = buildJsonObject { put("status", status) }

private const val STYLESHEET_SOURCE = "Project-relative path to an existing CSS, Less or SCSS file."
private const val DEPRECATED_TOKEN_TITLE = "Replace Deprecated Taiga UI Tokens"
private const val MAX_STYLESHEET_LENGTH = 1024 * 1024
private const val MAX_REPLACEMENTS = 500
private val TOKEN_NAME = Regex("--tui-[A-Za-z0-9_-]+")
