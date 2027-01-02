package org.taigaui.designtokens.completion

import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertThrows

class TemplateChangesTest : BasePlatformTestCase() {
    fun testRemoteReviewKeepsFindingsOutOfTheWritePlan() {
        val report = Json.parseToJsonElement("""{"findings":[{"file":"view.html","edit":{}},{"file":"a.ts"}]}""")
        assertTrue(templateReviewEdits(report.jsonObject, local = false).isEmpty())
        assertEquals(1, templateReviewEdits(report.jsonObject, local = true).size)
    }

    fun testStaleAndDuplicateEditsAreRejected() {
        val original = "*tuiTextfieldDropdown"
        val finding =
            Json
                .parseToJsonElement(
                    """
                    {"id":"TaigaSelectMissingNew","start":1,"end":${original.length},
                    "edit":{"hash":"expected","offset":${original.length},"insert":" new"}}
                    """.trimIndent(),
                ).jsonObject
        val edits = listOf(finding)
        assertEquals("$original new", proposedTemplate(original, "expected", edits))
        assertThrows(IllegalStateException::class.java) { proposedTemplate(original, "changed", edits) }
        assertThrows(IllegalStateException::class.java) { proposedTemplate(original, "expected", edits + edits) }
    }

    fun testChipEditTargetsOwnerAndRejectsChangedAnchor() {
        val html = "<tui-textfield><input tuiInputChip/></tui-textfield>"
        val start = html.indexOf("tuiInputChip")
        val end = start + "tuiInputChip".length
        val finding =
            Json
                .parseToJsonElement(
                    """
                    {"id":"TaigaMultiSelectMulti","start":$start,"end":$end,
                    "edit":{"hash":"expected","offset":14,"insert":" multi"}}
                    """.trimIndent(),
                ).jsonObject
        val edits = listOf(finding)
        val fixed = proposedTemplate(html, "expected", edits)
        assertEquals("<tui-textfield multi><input tuiInputChip/></tui-textfield>", fixed)
        assertThrows(IllegalStateException::class.java) {
            proposedTemplate(html.replace("textfield", "something"), "expected", edits)
        }
    }

    fun testCancelledPreviewAndGuardedSecondDocumentLeaveBothFilesUnchanged() {
        val plan = templatePlan()
        val revision = VirtualFileManager.getInstance().modificationCount
        var shown = false
        previewTemplateChanges(project, revision, plan) { previews ->
            assertEquals(plan.map { it.preview }, previews)
            shown = true
            false
        }
        assertTrue(shown)
        assertTrue(plan.all { it.document.text == "before" })

        val document = plan.last().document
        val guard = document.createGuardedBlock(1, 3)
        try {
            assertFalse(applyChanges(project, revision, plan))
            assertTrue(plan.all { it.document.text == "before" })
        } finally {
            document.removeGuardedBlock(guard)
        }

        previewTemplateChanges(project, revision, plan) { true }
        assertTrue(plan.all { it.document.text == "after" })
    }

    fun testBatchChangedDuringConfirmationCannotApplyAnUnseenEdit() {
        val plan = templatePlan().toMutableList()
        val revision = VirtualFileManager.getInstance().modificationCount
        val previous = TestDialogManager.setTestDialog(TestDialog.OK)
        try {
            previewTemplateChanges(project, revision, plan) { previews ->
                assertEquals(listOf("after", "after"), previews.map { it.proposed })
                val second = plan.last()
                val unseen = FolderColorPreview("second.html", second.file.fileType, "before", "unseen")
                plan[1] = second.copy(preview = unseen)
                true
            }
            assertTrue(plan.all { it.document.text == "before" })
        } finally {
            TestDialogManager.setTestDialog(previous)
        }
    }

    fun testReadOnlySecondDocumentAndCancellationNeverStartAWrite() {
        val plan = templatePlan()
        val revision = VirtualFileManager.getInstance().modificationCount
        val changes = mutableListOf<DocumentEvent>()
        val observer =
            object : DocumentListener {
                override fun beforeDocumentChange(event: DocumentEvent) {
                    changes.add(event)
                }
            }
        plan.forEach { it.document.addDocumentListener(observer, testRootDisposable) }
        var prompts = 0
        previewTemplateChanges(project, revision, plan) {
            prompts++
            false
        }
        assertEquals(1, prompts)
        assertTrue(changes.isEmpty())

        val second = plan.last().document
        second.setReadOnly(true)
        try {
            assertFalse(applyChanges(project, revision, plan))
            assertTrue(changes.isEmpty())
            assertTrue(plan.all { it.document.text == "before" })
        } finally {
            second.setReadOnly(false)
        }

        previewTemplateChanges(project, revision, plan) {
            prompts++
            assertTrue(changes.isEmpty())
            true
        }
        assertEquals(2, prompts)
        assertEquals(plan.map { it.document }.toSet(), changes.map { it.document }.toSet())
        assertTrue(plan.all { it.document.text == "after" })
    }

    fun testStaleBatchIsRejectedAndFreshBatchHasOneUndo() {
        val plan = templatePlan()
        val revision = VirtualFileManager.getInstance().modificationCount
        val preview = FolderColorPreview("second.html", plan.last().file.fileType, "before", "conflicting")
        val conflict = plan.last().copy(preview = preview)
        assertFalse(applyChanges(project, revision, plan + conflict))
        assertTrue(plan.all { it.document.text == "before" })

        val mismatched = plan.last().copy(file = plan.first().file)
        assertFalse(applyChanges(project, revision, listOf(plan.first(), mismatched)))
        assertTrue(plan.all { it.document.text == "before" })

        assertFalse(applyChanges(project, revision - 1, plan))
        assertTrue(plan.all { it.document.text == "before" })
        val stale = plan.last().copy(stamp = -1)
        assertFalse(applyChanges(project, revision, listOf(plan.first(), stale)))
        assertTrue(plan.all { it.document.text == "before" })

        assertTrue(applyChanges(project, revision, plan))
        assertTrue(plan.all { it.document.text == "after" })
        val undoManager = UndoManager.getInstance(project)
        val previous = TestDialogManager.setTestDialog(TestDialog.OK)
        try {
            assertTrue(undoManager.isUndoAvailable(null))
            undoManager.undo(null)
            assertTrue(plan.all { it.document.text == "before" })
            undoManager.redo(null)
            assertTrue(plan.all { it.document.text == "after" })
        } finally {
            TestDialogManager.setTestDialog(previous)
        }
    }

    fun testSaveFailureRestoresPriorFiles() {
        val plan = templatePlan()
        val manager = FileDocumentManager.getInstance()
        var calls = 0
        val result =
            persistBatch(project, "Save test", plan, {
                if (++calls == 2) error("Injected failure")
                manager.saveDocument(it)
            }) { true }
        assertEquals(BatchResult.RECOVERED, result)
        for (edit in plan) {
            assertEquals("before", edit.document.text)
            assertEquals("before", String(edit.file.contentsToByteArray(), edit.file.charset))
        }
    }

    fun testRollbackFailureIsReported() {
        val plan = templatePlan()
        var calls = 0
        val result =
            persistBatch(project, "Rollback test", plan, {
                if (++calls >= 2) error("Unavailable")
                FileDocumentManager.getInstance().saveDocument(it)
            }) { true }
        assertEquals(BatchResult.PARTIAL, result)
    }

    fun testSaveVetoAndRepeatedExecutionCannotReportSuccess() {
        val plan = templatePlan()
        assertEquals(BatchResult.RECOVERED, persistBatch(project, "Veto", plan, {}) { true })
        assertEquals(BatchResult.REJECTED, persistBatch(project, "Retry", plan) { true })
        assertTrue(plan.all { it.document.text == "before" })
    }

    fun testConcurrentEditAfterFirstSaveIsPreserved() {
        val plan = templatePlan()
        val manager = FileDocumentManager.getInstance()
        val result =
            persistBatch(project, "Conflict", plan, {
                manager.saveDocument(it)
                if (it.text == "after") plan.last().document.setText("unrelated")
            }) { true }
        assertEquals(BatchResult.PARTIAL, result)
        assertEquals("unrelated", plan.last().document.text)
        assertEquals("before", plan.first().document.text)
    }

    fun testThirdSaveFailureCompensatesBothPriorSaves() {
        val pair = templatePlan()
        val file = myFixture.addFileToProject("third.html", "before").virtualFile
        val document = requireNotNull(FileDocumentManager.getInstance().getDocument(file))
        val plan = pair + TemplateChange(file, document, document.modificationStamp, pair.first().preview)
        val result =
            persistBatch(project, "Third", plan, {
                if (it === document) error("Unavailable")
                FileDocumentManager.getInstance().saveDocument(it)
            }) { true }
        assertEquals(BatchResult.RECOVERED, result)
        assertTrue(plan.all { it.document.text == "before" })
        assertTrue(plan.all { String(it.file.contentsToByteArray(), it.file.charset) == "before" })
    }

    private fun templatePlan(): List<TemplateChange> =
        listOf("first.html", "second.html").map { name ->
            val file = myFixture.addFileToProject(name, "before")
            val document = requireNotNull(FileDocumentManager.getInstance().getDocument(file.virtualFile))
            val preview = FolderColorPreview(name, file.fileType, "before", "after")
            TemplateChange(file.virtualFile, document, document.modificationStamp, preview)
        }
}
