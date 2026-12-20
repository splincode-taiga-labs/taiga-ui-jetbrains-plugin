package org.taigaui.designtokens.mcp

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.util.concurrent.Callable

class TaigaDeprecatedTokenToolsetTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testPreviewRequiresConfirmationAndRejectsStaleRevision() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        val path = root.toNioPath()
        val tokens = Files.createDirectories(path.resolve("node_modules/@taiga-ui/design-tokens"))
        Files.writeString(tokens.resolve("package.json"), """{"name":"@taiga-ui/design-tokens","version":"0.310.0"}""")
        Files.writeString(
            tokens.resolve("tokens.css"),
            """
            :root {
                /** @deprecated use --tui-text-primary instead */
                --tui-legacy: #000;
                --tui-text-primary: #222;
            }
            """.trimIndent(),
        )
        val css = path.resolve("card.css")
        val original = ".card { color: var(--tui-legacy); }"
        Files.writeString(css, original)
        root.refresh(false, true)

        val args = buildJsonObject { put("source", "card.css") }
        val preview = tool("taiga_ui_preview_deprecated_tokens").callInProject(args).successData()
        val edit = requireNotNull(preview["replacements"]).jsonArray.single().jsonObject
        assertEquals("--tui-legacy", edit["from"]?.jsonPrimitive?.content)
        assertEquals("--tui-text-primary", edit["to"]?.jsonPrimitive?.content)
        assertEquals("1", edit["line"]?.jsonPrimitive?.content)

        val applyArgs =
            buildJsonObject {
                put("source", "card.css")
                put("revision", requireNotNull(preview["revision"]))
            }
        val apply = tool("taiga_ui_apply_deprecated_tokens")
        assertEquals(
            "confirmation_required",
            apply
                .callInProject(applyArgs)
                .successData()["status"]
                ?.jsonPrimitive
                ?.content,
        )
        val file = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(css))
        val document = requireNotNull(FileDocumentManager.getInstance().getDocument(file))
        assertEquals(original, document.text)

        WriteCommandAction.runWriteCommandAction(project) { document.setText("$original\n") }
        assertTrue(apply.callInProject(applyArgs).isError)
        assertEquals("$original\n", document.text)

        val cancelled = confirm(file, false)
        assertEquals("cancelled", cancelled["status"]?.jsonPrimitive?.content)
        assertEquals("$original\n", document.text)

        val start = document.text.indexOf("--tui-legacy")
        val guard = document.createGuardedBlock(start, start + "--tui-legacy".length)
        try {
            val failure = runCatching { confirm(file, true) }.exceptionOrNull()
            assertNotNull(failure)
            assertTrue(generateSequence(failure) { it.cause }.any { it.message?.contains("Preview again.") == true })
            assertEquals("$original\n", document.text)
        } finally {
            document.removeGuardedBlock(guard)
        }

        val approved = confirm(file, true)
        assertEquals("applied", approved["status"]?.jsonPrimitive?.content)
        assertUndoRedo(document, "$original\n", ".card { color: var(--tui-text-primary); }\n")
        assertEquals(
            "0",
            tool("taiga_ui_preview_deprecated_tokens")
                .callInProject(args)
                .successData()["total"]
                ?.jsonPrimitive
                ?.content,
        )
    }

    private fun confirm(
        file: VirtualFile,
        approved: Boolean,
    ): JsonObject =
        PlatformTestUtil.waitForFuture(
            AppExecutorUtil.getAppExecutorService().submit(
                Callable {
                    runBlocking {
                        val plan = deprecatedTokenPlan(project, file)
                        confirmDeprecatedTokens(project, plan) { approved }
                    }
                },
            ),
        )
}
