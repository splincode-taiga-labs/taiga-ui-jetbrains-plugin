package org.taigaui.designtokens.completion

import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertThrows

class TemplateChangesTest : BasePlatformTestCase() {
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

    fun testStaleSecondFilePreventsFirstWrite() {
        val plan =
            listOf("first.html", "second.html").map { name ->
                val file = myFixture.configureByText(name, "before")
                val document = myFixture.editor.document
                val preview = FolderColorPreview(name, file.fileType, "before", "after")
                TemplateChange(file.virtualFile, document, document.modificationStamp, preview)
            }
        val revision = VirtualFileManager.getInstance().modificationCount
        val stale = plan.last().copy(stamp = -1)
        assertFalse(applyChanges(project, revision, listOf(plan.first(), stale)))
        assertTrue(plan.all { it.document.text == "before" })
    }
}
