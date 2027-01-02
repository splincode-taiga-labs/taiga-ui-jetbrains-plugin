package org.taigaui.designtokens.completion

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.progress.runBlockingCancellable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.platform.eel.provider.getEelDescriptor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.taigaui.designtokens.mcp.scanProjectAngularTemplates
import org.taigaui.designtokens.project.selectedProjectDirectory
import java.io.IOException
import java.security.MessageDigest
import java.util.HexFormat

private const val TITLE = "Review Angular Templates"

internal class ReviewAngularTemplatesAction : AnAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabledAndVisible = event.selectedProjectDirectory() != null
    }

    override fun actionPerformed(event: AnActionEvent) {
        val project = event.project ?: return
        val directory = event.selectedProjectDirectory() ?: return
        TemplateReview(project, directory).queue()
    }
}

private class TemplateReview(
    private val owner: Project,
    private val directory: VirtualFile,
) : Task.Backgroundable(owner, TITLE, true) {
    private var summary = ""
    private var plan = emptyList<TemplateChange>()
    private var revision = 0L

    override fun run(indicator: ProgressIndicator) {
        revision = VirtualFileManager.getInstance().modificationCount
        val path = directory.toNioPath()
        val local = path.getEelDescriptor() === LocalEelDescriptor
        val report =
            runBlockingCancellable {
                scanProjectAngularTemplates(owner, path, 50) {
                    indicator.checkCanceled()
                    check(!owner.isDisposed) { "Project closed." }
                }
            }
        summary = templateReviewSummary(report)
        val findings = templateReviewEdits(report, local)
        if (!local) summary += "\nRemote template review is read-only."
        if (findings.isEmpty()) return
        indicator.checkCanceled()
        plan =
            ReadAction
                .nonBlocking<List<TemplateChange>> {
                    findings
                        .groupBy { it.text("file") }
                        .map { (path, edits) -> change(directory, path, edits) }
                }.expireWith(owner)
                .executeSynchronously()
    }

    override fun onThrowable(error: Throwable) {
        if (error is IOException || error is IllegalStateException) {
            Messages.showWarningDialog(owner, error.message ?: "Check Node.js and the application.", TITLE)
        } else {
            super.onThrowable(error)
        }
    }

    override fun onSuccess() {
        if (owner.isDisposed) return
        Messages.showInfoMessage(owner, summary, TITLE)
        previewTemplateChanges(owner, revision, plan) { previews ->
            FolderColorPreviewDialog(owner, previews, TITLE).showAndGet()
        }
    }
}

internal fun templateReviewEdits(
    report: JsonObject,
    local: Boolean,
): List<JsonObject> {
    if (!local) return emptyList()
    val findings = report.getValue("findings").jsonArray.map { it.jsonObject }
    return findings.filter { "edit" in it }
}

internal fun previewTemplateChanges(
    owner: Project,
    revision: Long,
    plan: List<TemplateChange>,
    confirm: (List<FolderColorPreview>) -> Boolean,
) {
    if (plan.isEmpty() || owner.isDisposed) return
    val proposed = plan.toList()
    if (!confirm(proposed.map { it.preview }) || owner.isDisposed) return
    val result = if (proposed == plan) saveTemplates(owner, revision, proposed) else BatchResult.REJECTED
    if (result == BatchResult.PARTIAL) {
        Messages.showWarningDialog(owner, "Partial recovery. Inspect documents and disk before saving.", TITLE)
    } else if (result != BatchResult.APPLIED) {
        Messages.showWarningDialog(owner, "Files changed or protected. Review the saved application again.", TITLE)
    }
}

internal fun templateReviewSummary(report: JsonObject): String {
    val issues =
        report.getValue("findings").jsonArray.map {
            val finding = it.jsonObject
            "${finding.text("file")} @${finding["start"]}..${finding["end"]}: ${finding.text("message")}"
        }
    val gaps =
        report.getValue("skipped").jsonArray.map {
            val gap = it.jsonObject
            val range = if ("start" in gap && "end" in gap) " @${gap["start"]}..${gap["end"]}" else ""
            val evidence =
                listOf("specifier", "symbol", "verification")
                    .mapNotNull { name -> gap[name]?.jsonPrimitive?.content }
                    .joinToString(" ")
                    .let { if (it.isEmpty()) "" else ": $it" }
            val detail = gap["message"]?.jsonPrimitive?.content ?: "Skipped: ${gap.text("reason")}$evidence"
            "${gap.text("file")}$range: $detail"
        }
    val status =
        when (report.text("status")) {
            "clean" -> "No findings in supported templates."
            "findings" -> "Findings in supported templates."
            else -> "Incomplete template review."
        }
    val scope =
        "Scope: standalone template composition. Strict compilation, general binding types, " +
            "PSI, accessibility, icons and runtime checks are separate."
    val integrations = report["integrations"]?.jsonObject
    val helpers =
        listOf("webmcp" to "WebMCP", "playwright" to "Playwright").mapNotNull { (key, label) ->
            val version = integrations?.get(key)?.jsonPrimitive?.contentOrNull
            version?.let { "$label $it" }
        }
    val browser =
        if (helpers.isEmpty()) {
            "No supported browser helpers detected. Browser checks were not run."
        } else {
            "Detected ${helpers.joinToString()}. Browser checks were not run."
        }
    return (listOf(status, scope, browser) + issues + gaps).joinToString("\n")
}

private fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content

internal data class TemplateChange(
    val file: VirtualFile,
    val document: Document,
    val stamp: Long,
    val preview: FolderColorPreview,
    val disk: DiskRevision? = previewRevision(file),
)

private fun change(
    directory: VirtualFile,
    path: String,
    findings: List<JsonObject>,
): TemplateChange {
    val file = checkNotNull(directory.findFileByRelativePath(path))
    val document = checkNotNull(FileDocumentManager.getInstance().getDocument(file))
    val original = document.text
    val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original.toByteArray()))
    val proposed = proposedTemplate(original, hash, findings)
    val preview = FolderColorPreview(path, file.fileType, original, proposed)
    return TemplateChange(file, document, document.modificationStamp, preview)
}

internal fun proposedTemplate(
    original: String,
    hash: String,
    findings: List<JsonObject>,
): String {
    val result = StringBuilder(original)
    var boundary = original.length + 1
    for (finding in findings.sortedByDescending { it.getValue("end").jsonPrimitive.int }) {
        val edit = finding.getValue("edit").jsonObject
        val offset = edit.getValue("offset").jsonPrimitive.int
        val end = finding.getValue("end").jsonPrimitive.int
        val start = finding.getValue("start").jsonPrimitive.int
        check(edit.text("hash") == hash && end < boundary && end <= original.length && start in 0 until end) {
            "Stale or overlapping edits."
        }
        val insert = edit.text("insert")
        val token = original.substring(start, end)
        when (finding.text("id")) {
            "TaigaSelectMissingNew" -> check(offset == end && token == "tuiTextfieldDropdown" && insert == " new")
            "TaigaMultiSelectMulti" -> {
                val tag = "<tui-textfield"
                check(token == "tuiInputChip" && insert == " multi" && offset in tag.length until start)
                check(original.startsWith("$tag>", offset - tag.length))
                check(original.substring(offset + 1, start).trimStart().startsWith("<input"))
            }
            else -> error("Unsupported template edit.")
        }
        result.insert(offset, insert)
        boundary = minOf(start, offset)
    }
    return result.toString()
}

internal fun applyChanges(
    owner: Project,
    revision: Long,
    plan: List<TemplateChange>,
): Boolean = saveTemplates(owner, revision, plan) == BatchResult.APPLIED

private fun saveTemplates(
    owner: Project,
    revision: Long,
    plan: List<TemplateChange>,
): BatchResult =
    persistBatch(owner, TITLE, plan) {
        revision == VirtualFileManager.getInstance().modificationCount
    }
