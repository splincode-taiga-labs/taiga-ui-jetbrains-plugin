package org.taigaui.designtokens

import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.EelOsFamily
import com.intellij.platform.eel.provider.LocalEelDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalNodeTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun `configured executable wins without consulting PATH`() {
        val bin = File(System.getProperty("java.home"), "bin")
        val executable = listOf(File(bin, "java"), File(bin, "java.exe")).first(File::isFile)

        assertEquals(executable, resolveLocalNode(executable) { error("PATH must not be queried") })
    }

    @Test
    fun `local Node refuses a non-local project or workspace path`() {
        val remote =
            object : EelDescriptor {
                override val name = "synthetic remote"
                override val osFamily = EelOsFamily.Posix
            }

        requireLocalNodeEnvironment(LocalEelDescriptor, listOf(LocalEelDescriptor))
        val projectError =
            assertThrows(IllegalStateException::class.java) {
                requireLocalNodeEnvironment(remote, listOf(LocalEelDescriptor))
            }
        assertTrue(projectError.message.orEmpty().contains("non-local project environment"))

        val pathError =
            assertThrows(IllegalStateException::class.java) {
                requireLocalNodeEnvironment(LocalEelDescriptor, listOf(LocalEelDescriptor, remote))
            }
        assertTrue(pathError.message.orEmpty().contains("non-local workspace path"))
    }

    @Test
    fun `selected non-local interpreter never consults host PATH`() {
        val error =
            assertThrows(IllegalStateException::class.java) {
                resolveLocalNode(null, isLocalInterpreter = false) { error("PATH must not be queried") }
            }
        assertTrue(error.message.orEmpty().contains("non-local Node.js interpreter"))
    }

    @Test
    fun `migration rejects a changed runtime and propagates remote selection failure`() {
        val expected = File("node")
        assertEquals(expected, requireUnchangedLocalNode(expected) { expected })
        val changed =
            assertThrows(IllegalStateException::class.java) {
                requireUnchangedLocalNode(expected) { File("other-node") }
            }
        assertTrue(changed.message.orEmpty().contains("runtime changed"))

        val remote =
            assertThrows(IllegalStateException::class.java) {
                requireUnchangedLocalNode(expected) {
                    resolveLocalNode(null, isLocalInterpreter = false) { error("PATH must not be queried") }
                        ?: error("Expected a runtime")
                }
            }
        assertTrue(remote.message.orEmpty().contains("non-local Node.js interpreter"))
    }

    @Test
    fun `missing or non-file interpreter uses PATH once`() {
        val fallback = File("node")
        for (configured in listOf(null, File(temporary.root, "missing"), temporary.root, File("relative-node"))) {
            var calls = 0
            assertEquals(
                fallback,
                resolveLocalNode(configured) {
                    calls++
                    fallback
                },
            )
            assertEquals(1, calls)
        }
        assertNull(resolveLocalNode(null) { null })
    }
}
