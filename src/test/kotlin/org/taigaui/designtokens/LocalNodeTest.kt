package org.taigaui.designtokens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
