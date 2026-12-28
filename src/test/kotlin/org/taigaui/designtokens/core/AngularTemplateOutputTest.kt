package org.taigaui.designtokens.core

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException

class AngularTemplateOutputTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test(timeout = 15_000)
    fun `launcher can return a complete report at the byte limit`() {
        val root = temporaryFolder.newFolder().toPath()
        val node = launcher(root, 1_048_576)

        val result = scanAngularTemplates(root, 1, node.toString())

        assertEquals("clean", result.getValue("status").jsonPrimitive.content)
        assertTrue(Files.exists(root.resolve("written")))
    }

    @Test(timeout = 15_000)
    fun `launcher cannot finish writing an oversized report`() {
        val root = temporaryFolder.newFolder().toPath()
        val node = launcher(root, 2_097_152)

        val result = scanAngularTemplates(root, 1, node.toString())

        assertEquals("incomplete", result.getValue("status").jsonPrimitive.content)
        assertFalse("Launcher wrote beyond the report budget", Files.exists(root.resolve("written")))
    }

    @Test(timeout = 15_000)
    fun `real worker returns its incomplete report without templates`() {
        val root = temporaryFolder.newFolder().toPath()
        val result = scanAngularTemplates(root, 1)

        assertEquals("incomplete", result.getValue("status").jsonPrimitive.content)
        assertTrue(result.getValue("skipped").toString().contains("no_supported_templates"))
    }

    @Test(timeout = 15_000)
    fun `cancellation terminates a worker waiting to write its report`() {
        val process = ProcessBuilder("node", "-e", "setInterval(() => {}, 1000)").start()
        val cancelled = CancellationException("cancel scan")
        try {
            val failure = runCatching { awaitAngularWorker(process) { throw cancelled } }.exceptionOrNull()
            assertSame(cancelled, failure)
            assertFalse(process.isAlive)
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }

    private fun launcher(
        root: Path,
        bytes: Int,
    ): Path {
        assumeTrue(Files.getFileStore(root).supportsFileAttributeView("posix"))
        val node = root.resolve("node")
        Files.writeString(
            node,
            """
            #!/usr/bin/env node
            const fs = require('node:fs');
            const report = '{"schemaVersion":1,"status":"clean","analyzed":1,"partial":false,"findings":[],"skipped":[]}';
            const output = Buffer.alloc($bytes, 32);
            output.write(report);
            process.stdout.on('error', () => { process.exitCode = 1; });
            process.stdout.write(output, error => {
                if (!error) fs.writeFileSync(process.argv[4] + '/written', 'done');
            });
            """.trimIndent(),
        )
        assertTrue(node.toFile().setExecutable(true))
        return node
    }
}
