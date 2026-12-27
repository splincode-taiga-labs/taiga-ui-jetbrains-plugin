package org.taigaui.designtokens.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CancellationException

class TaigaWorkspaceDoctorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun `flat directories respect cancellation during file discovery`() {
        val root = temporaryFolder.root.toPath()
        repeat(3) { Files.createFile(root.resolve("source-$it.ts")) }
        var checks = 0

        assertThrows(CancellationException::class.java) {
            inspectTaigaWorkspace(root) {
                if (++checks > 2) throw CancellationException("cancelled")
            }
        }
    }

    @Test
    fun `file traversal budget prevents a false complete report`() {
        val root = temporaryFolder.root.toPath()
        val path = Files.createFile(root.resolve("source.ts"))
        val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
        val finder = TaigaAppFinder(root) {}

        repeat(20_000) {
            assertEquals(FileVisitResult.CONTINUE, finder.visitFile(path, attributes))
        }
        assertFalse(finder.partial)
        assertEquals(FileVisitResult.TERMINATE, finder.visitFile(path, attributes))
        assertTrue(finder.partial)
    }

    @Test
    fun `workspace config accepts the exact size limit and rejects an oversized valid document`() {
        val root = temporaryFolder.root.toPath()
        val path = root.resolve("angular.json")
        val content = """{"projects":{}}""".padEnd(1_048_576)
        Files.writeString(path, content)

        assertFalse(inspectTaigaWorkspace(root).partial)

        Files.writeString(path, "$content ")
        assertTrue(inspectTaigaWorkspace(root).partial)
    }
}
