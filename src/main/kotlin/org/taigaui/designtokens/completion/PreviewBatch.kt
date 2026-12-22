package org.taigaui.designtokens.completion

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.StandardFileSystems
import com.intellij.openapi.vfs.VirtualFile
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes

internal enum class BatchResult { APPLIED, REJECTED, RECOVERED, PARTIAL }

internal data class DiskRevision(
    val path: String,
    val key: Any,
    val modified: Long,
    val text: String,
)

private fun VirtualFile.revision(): DiskRevision {
    if (fileSystem.protocol != StandardFileSystems.FILE_PROTOCOL) {
        return DiskRevision(path, this, modificationStamp, String(contentsToByteArray(), charset))
    }
    val local = toNioPath()
    val attributes = Files.readAttributes(local, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    check(attributes.isRegularFile && Files.isWritable(local))
    return DiskRevision(
        path,
        checkNotNull(attributes.fileKey()),
        attributes.lastModifiedTime().toMillis(),
        Files.readString(local, charset),
    )
}

internal fun previewRevision(file: VirtualFile): DiskRevision? =
    try {
        file.revision()
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

private class PendingEdit(
    val change: TemplateChange,
) {
    private val file = change.file
    private val document = change.document
    private val manager = FileDocumentManager.getInstance()
    private val original = checkNotNull(change.disk)
    private val before = change.preview.original
    private val after = change.preview.proposed
    private val expected = after.replace("\n", if ("\r\n" in original.text) "\r\n" else "\n")
    private var written: DiskRevision? = null
    private var editedStamp: Long? = null

    private fun writable(): Boolean =
        file.isValid &&
            file.isWritable &&
            file.path == original.path &&
            manager.getFile(document) === file &&
            document.isWritable &&
            document.getRangeGuard(0, document.textLength) == null

    fun ready(): Boolean =
        writable() &&
            document.modificationStamp == change.stamp &&
            !manager.isDocumentUnsaved(document) &&
            document.text == before &&
            original.text.replace("\r\n", "\n") == before &&
            file.revision() == original

    fun persist(save: (Document) -> Unit) {
        check(ready())
        document.setText(after)
        editedStamp = document.modificationStamp
        check(writable() && document.text == after && file.revision() == original)
        try {
            save(document)
        } finally {
            written = file.revision().takeIf { it.text == expected && it.path == original.path }
        }
        check(verified())
    }

    fun verified(): Boolean =
        writable() &&
            document.text == after &&
            document.modificationStamp == editedStamp &&
            !manager.isDocumentUnsaved(document) &&
            file.revision() == written

    fun restore(save: (Document) -> Unit): Boolean {
        if (document.text == before) return ready()
        check(writable() && document.text == after && editedStamp == document.modificationStamp)
        val current = file.revision()
        check(current == original || current == written)
        document.setText(before)
        check(document.text == before && current == file.revision())
        if (current != original) save(document)
        return document.text == before && file.revision().text == original.text
    }
}

@Suppress("TooGenericExceptionCaught")
internal fun persistBatch(
    project: Project,
    title: String,
    plan: List<TemplateChange>,
    save: (Document) -> Unit = { FileDocumentManager.getInstance().saveDocument(it) },
    current: () -> Boolean,
): BatchResult {
    if (project.isDisposed || plan.distinctBy { it.document }.size != plan.size) return BatchResult.REJECTED
    return WriteCommandAction
        .writeCommandAction(project)
        .withName(title)
        .withGlobalUndo()
        .compute<BatchResult, RuntimeException> {
            val attempted = mutableListOf<PendingEdit>()
            try {
                ProgressManager.checkCanceled()
                check(current())
                val edits = plan.map(::PendingEdit)
                check(edits.all { it.ready() })
                for (edit in edits) {
                    ProgressManager.checkCanceled()
                    check(!project.isDisposed)
                    attempted.add(edit)
                    edit.persist(save)
                }
                check(edits.all { it.verified() })
                BatchResult.APPLIED
            } catch (cancelled: ProcessCanceledException) {
                if (recover(attempted, save) != BatchResult.PARTIAL) throw cancelled
                BatchResult.PARTIAL
            } catch (_: Exception) {
                recover(attempted, save)
            }
        }
}

private fun recover(
    attempted: List<PendingEdit>,
    save: (Document) -> Unit,
): BatchResult {
    if (attempted.isEmpty()) return BatchResult.REJECTED
    val restored = attempted.asReversed().map { runCatching { it.restore(save) }.getOrDefault(false) }
    return if (false in restored) BatchResult.PARTIAL else BatchResult.RECOVERED
}
