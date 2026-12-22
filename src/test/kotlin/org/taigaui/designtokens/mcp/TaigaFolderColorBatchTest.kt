package org.taigaui.designtokens.mcp

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.taigaui.designtokens.completion.FolderColorReplacement
import org.taigaui.designtokens.completion.previewRevision
import java.nio.file.Files
import java.util.concurrent.Callable

class TaigaFolderColorBatchTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testFolderColorApprovalAndGlobalUndoAffectAllFilesTogether() {
        val (documents, replacement) = createBatch()
        val before = documents.map { it.text }
        val after = before.map { it.replace("#fff", "var(--tui-white)") }
        assertEquals(listOf("a.css", "b.css"), replacement.previews.map { it.relativePath })
        assertEquals(before, replacement.previews.map { it.original })
        assertEquals(after, replacement.previews.map { it.proposed })

        assertEquals("cancelled", approve(replacement, false)["status"]?.jsonPrimitive?.content)
        assertEquals(before, documents.map { it.text })
        val manager = FileDocumentManager.getInstance()
        documents.forEach { document ->
            val file = requireNotNull(manager.getFile(document))
            val revision = requireNotNull(previewRevision(file))
            assertFalse(manager.isDocumentUnsaved(document))
            assertEquals(document.text, revision.text)
            assertEquals(revision, previewRevision(file))
        }
        assertEquals("applied", approve(replacement, true)["status"]?.jsonPrimitive?.content)
        assertEquals(after, documents.map { it.text })

        val root = getOrCreateProjectBaseDir().toNioPath()
        assertEquals(after, listOf("a.css", "b.css").map { Files.readString(root.resolve(it)) })
        assertFalse(replacement.apply(project).applied)

        val undoManager = UndoManager.getInstance(project)
        val previousDialog = TestDialogManager.setTestDialog(TestDialog.OK)
        try {
            assertTrue(undoManager.isUndoAvailable(null))
            undoManager.undo(null)
            assertEquals(before, documents.map { it.text })
            assertTrue(undoManager.isRedoAvailable(null))
            undoManager.redo(null)
            assertEquals(after, documents.map { it.text })
        } finally {
            TestDialogManager.setTestDialog(previousDialog)
        }
    }

    fun testFolderColorPlanRejectsAllEditsWhenOneFileChangesAfterScan() {
        val (documents, replacement) = createBatch()
        assertEquals(2, replacement.previews.size)

        WriteCommandAction.runWriteCommandAction(project) { documents[1].setText(".button { background: #000; }") }
        val before = documents.map { it.text }
        val result = replacement.apply(project)

        assertFalse(result.applied)
        assertTrue(result.message.contains("changed since the scan"))
        assertEquals(before, documents.map { it.text })
    }

    fun testExternalDiskEditDoesNotGetOverwritten() {
        val (documents, replacement) = createBatch()
        val path = getOrCreateProjectBaseDir().toNioPath()
        val original = documents.map { it.text }
        Files.writeString(path.resolve("b.css"), "external")
        assertFalse(replacement.apply(project).applied)
        assertEquals("external", Files.readString(path.resolve("b.css")))
        assertEquals(original.first(), Files.readString(path.resolve("a.css")))
        assertEquals(original, documents.map { it.text })
    }

    fun testSameTextReplacementAndDeletionInvalidatePreview() {
        val (documents, replacement) = createBatch()
        val path = getOrCreateProjectBaseDir().toNioPath()
        val original = documents.map { it.text }
        val target = path.resolve("b.css")
        Files.move(target, path.resolve("old.css"))
        Files.writeString(target, original.last())
        assertFalse(replacement.apply(project).applied)
        Files.delete(target)
        assertFalse(replacement.apply(project).applied)
        assertTrue(Files.notExists(target))
        assertEquals(original.first(), Files.readString(path.resolve("a.css")))
        assertEquals(original, documents.map { it.text })
    }

    private fun createBatch(): Pair<List<Document>, FolderColorReplacement> {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        val path = root.toNioPath()
        val tokens = Files.createDirectories(path.resolve("node_modules/@taiga-ui/design-tokens"))
        Files.writeString(tokens.resolve("package.json"), """{"name":"@taiga-ui/design-tokens","version":"0.310.0"}""")
        Files.writeString(tokens.resolve("tokens.css"), ":root { --tui-white: #fff; }")
        Files.writeString(path.resolve("a.css"), ".card { color: #fff; }")
        Files.writeString(path.resolve("b.css"), ".button { background: #fff; }")
        root.refresh(false, true)
        val documents =
            listOf("a.css", "b.css").map { name ->
                val file = requireNotNull(root.findChild(name))
                requireNotNull(FileDocumentManager.getInstance().getDocument(file))
            }
        val replacement =
            PlatformTestUtil.waitForFuture(
                AppExecutorUtil.getAppExecutorService().submit(
                    Callable { FolderColorReplacement.scan(project, root, EmptyProgressIndicator()) },
                ),
            )

        return documents to replacement
    }

    private fun approve(
        replacement: FolderColorReplacement,
        approved: Boolean,
    ): JsonObject =
        PlatformTestUtil.waitForFuture(
            AppExecutorUtil.getAppExecutorService().submit(
                Callable { runBlocking { confirmAndApply(project, replacement) { approved } } },
            ),
        )
}
