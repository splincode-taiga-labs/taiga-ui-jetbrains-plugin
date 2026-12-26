package org.taigaui.designtokens.mcp

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.IndexingTestUtil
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
import java.nio.file.Path
import java.util.concurrent.Callable

class TaigaImportToolsetTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testRegisteredPreviewAndApplyRequireConfirmationAndRejectStaleRevision() {
        val file = createImportFixture()
        val document = requireNotNull(FileDocumentManager.getInstance().getDocument(file))
        val preview = tool("taiga_ui_preview_import_fixes").callInProject(sourceArgs()).successData()
        val replacement = requireNotNull(preview["replacements"]).jsonArray.single().jsonObject
        assertEquals("TuiCheckbox", replacement["symbol"]?.jsonPrimitive?.content)
        assertEquals("@taiga-ui/kit", replacement["from"]?.jsonPrimitive?.content)
        assertEquals("@taiga-ui/core", replacement["to"]?.jsonPrimitive?.content)
        assertEquals(ORIGINAL, document.text)

        val applyArgs =
            buildJsonObject {
                put("source", "app.ts")
                put("revision", requireNotNull(preview["revision"]))
            }
        val apply = tool("taiga_ui_apply_import_fixes")
        assertEquals("confirmation_required", apply.callInProject(applyArgs).successData().status())
        assertEquals(ORIGINAL, document.text)

        WriteCommandAction.runWriteCommandAction(project) { document.setText("$ORIGINAL\n") }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val stale = apply.callInProject(applyArgs)
        assertTrue(stale.isError)
        assertTrue(stale.toString().contains("Preview again"))
        assertEquals("$ORIGINAL\n", document.text)

        assertEquals("cancelled", confirm(file, false).status())
        assertEquals("$ORIGINAL\n", document.text)

        val start = document.text.indexOf("@taiga-ui/kit")
        val guard = document.createGuardedBlock(start, start + "@taiga-ui/kit".length)
        try {
            val failure = runCatching { confirm(file, true) }.exceptionOrNull()
            assertNotNull(failure)
            assertTrue(generateSequence(failure) { it.cause }.any { it.message?.contains("Preview again.") == true })
            assertEquals("$ORIGINAL\n", document.text)
        } finally {
            document.removeGuardedBlock(guard)
        }

        assertEquals("applied", confirm(file, true).status())
        assertUndoRedo(document, "$ORIGINAL\n", "$CORRECTED\n")
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val remaining = tool("taiga_ui_preview_import_fixes").callInProject(sourceArgs()).successData()
        assertEquals("0", remaining["total"]?.jsonPrimitive?.content)
        assertEquals(
            "no_changes",
            apply
                .callInProject(
                    buildJsonObject {
                        put("source", "app.ts")
                        put("revision", requireNotNull(remaining["revision"]))
                    },
                ).successData()
                .status(),
        )
    }

    fun testImportPreviewAndApplyRejectUnavailableIndexes() {
        val file = createImportFixture()
        val document = requireNotNull(FileDocumentManager.getInstance().getDocument(file))
        val preview = tool("taiga_ui_preview_import_fixes")
        val apply = tool("taiga_ui_apply_import_fixes")
        val initial = preview.callInProject(sourceArgs()).successData()
        val applyArgs =
            buildJsonObject {
                put("source", "app.ts")
                put("revision", requireNotNull(initial["revision"]))
            }
        val plan =
            PlatformTestUtil.waitForFuture(
                AppExecutorUtil.getAppExecutorService().submit(Callable { taigaImportPlan(project, file) }),
            )

        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            for ((operation, arguments) in listOf(preview to sourceArgs(), apply to applyArgs)) {
                val result = operation.callInProject(arguments)
                assertTrue(result.isError)
                assertTrue(result.toString().contains("Project indexes are not available"))
            }
            val failure = runCatching { plan.apply(project) }.exceptionOrNull()
            val causes = generateSequence(failure) { it.cause }
            assertTrue(causes.any { it.message?.contains("indexes are not available") == true })
            assertEquals(ORIGINAL, document.text)
        }

        IndexingTestUtil.waitUntilIndexesAreReady(project)
        val recovered = preview.callInProject(sourceArgs()).successData()
        assertEquals("1", recovered["total"]?.jsonPrimitive?.content)
        assertEquals(ORIGINAL, document.text)
    }

    fun testImportRevisionsCannotAuthorizeAnotherProject() {
        val firstFile = createImportFixture()
        val secondPath = createTempDir("import-checkout").toPath()
        Files.createDirectories(secondPath.resolve(".idea"))
        writeImportFixture(secondPath)
        val second = PlatformTestUtil.loadAndOpenProject(secondPath, testRootDisposable)

        try {
            val secondModule = doCreateRealModuleIn("import-app", second, getModuleType())
            val secondRoot = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(secondPath))
            PsiTestUtil.addContentRoot(secondModule, secondRoot)
            secondRoot.refresh(false, true)
            IndexingTestUtil.waitUntilIndexesAreReady(second)
            IndexingTestUtil.waitUntilIndexesAreReady(project)
            val secondFile = requireNotNull(secondRoot.findChild("app.ts"))

            val preview = tool("taiga_ui_preview_import_fixes")
            val first = preview.callInProject(sourceArgs(), project).successData()
            val other = preview.callInProject(sourceArgs(), second).successData()
            assertEquals("1", first["total"]?.jsonPrimitive?.content)
            assertEquals(first["replacements"], other["replacements"])
            assertFalse(first["revision"] == other["revision"])

            assertRevisionOwnership(project, first, other)
            assertRevisionOwnership(second, other, first)
            assertImportUnchanged(firstFile)
            assertImportUnchanged(secondFile)

            assertEquals("applied", confirm(firstFile, true).status())
            val document = requireNotNull(FileDocumentManager.getInstance().getDocument(firstFile))
            assertEquals(CORRECTED, document.text)
            assertImportUnchanged(secondFile)
        } finally {
            PlatformTestUtil.forceCloseProjectWithoutSaving(second)
        }
    }

    private fun assertRevisionOwnership(
        target: Project,
        own: JsonObject,
        foreign: JsonObject,
    ) {
        val apply = tool("taiga_ui_apply_import_fixes")
        val rejected = apply.callInProject(applyArgs(foreign), target)
        assertTrue(rejected.isError)
        assertTrue(rejected.toString().contains("Preview again"))

        val pending = apply.callInProject(applyArgs(own), target).successData()
        assertEquals("confirmation_required", pending.status())
    }

    private fun applyArgs(preview: JsonObject): JsonObject =
        buildJsonObject {
            put("source", "app.ts")
            put("revision", preview.getValue("revision"))
        }

    private fun assertImportUnchanged(file: VirtualFile) {
        val document = requireNotNull(FileDocumentManager.getInstance().getDocument(file))
        assertEquals(ORIGINAL, document.text)
        assertEquals(ORIGINAL, Files.readString(file.toNioPath()))
    }

    private fun createImportFixture(): VirtualFile {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        writeImportFixture(root.toNioPath())
        root.refresh(false, true)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return requireNotNull(root.findChild("app.ts"))
    }

    private fun writeImportFixture(path: Path) {
        Files.writeString(
            path.resolve("package.json"),
            """{"name":"fixture","dependencies":{"@taiga-ui/core":"5.18.0","@taiga-ui/kit":"5.18.0"}}""",
        )
        Files.writeString(
            path.resolve("tsconfig.json"),
            """{"compilerOptions":{"module":"ESNext","moduleResolution":"bundler"}}""",
        )
        installPackage(path, "core", "export declare class TuiCheckbox {}")
        installPackage(path, "kit", "export declare class TuiBadge {}")
        Files.writeString(path.resolve("app.ts"), ORIGINAL)
    }

    private fun installPackage(
        root: Path,
        name: String,
        declarations: String,
    ) {
        val directory = Files.createDirectories(root.resolve("node_modules/@taiga-ui/$name"))
        Files.writeString(
            directory.resolve("package.json"),
            """
            {"name":"@taiga-ui/$name","version":"5.18.0","types":"./index.d.ts","type":"module",
            "exports":{".":{"types":"./index.d.ts","default":"./index.mjs"}}}
            """.trimIndent(),
        )
        Files.writeString(directory.resolve("index.d.ts"), declarations)
        Files.writeString(directory.resolve("index.mjs"), declarations.replace("declare ", ""))
    }

    private fun sourceArgs(): JsonObject = buildJsonObject { put("source", "app.ts") }

    private fun confirm(
        file: VirtualFile,
        approved: Boolean,
    ): JsonObject =
        PlatformTestUtil.waitForFuture(
            AppExecutorUtil.getAppExecutorService().submit(
                Callable {
                    runBlocking {
                        val plan = taigaImportPlan(project, file)
                        confirmImports(project, plan) { approved }
                    }
                },
            ),
        )

    private fun JsonObject.status(): String? = this["status"]?.jsonPrimitive?.content

    private companion object {
        const val ORIGINAL = "import {TuiCheckbox as Checkbox} from '@taiga-ui/kit';"
        const val CORRECTED = "import {TuiCheckbox as Checkbox} from '@taiga-ui/core';"
    }
}
