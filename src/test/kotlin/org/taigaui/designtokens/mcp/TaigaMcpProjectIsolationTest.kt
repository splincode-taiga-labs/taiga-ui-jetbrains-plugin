package org.taigaui.designtokens.mcp

import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path

class TaigaMcpProjectIsolationTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testConcurrentProjectCallsKeepVersionsSessionsAndCachesSeparate() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        writeApp(root.toNioPath().resolve("app"), "4.110.0", "legacy-isolation")
        writeColorFixture(root.toNioPath())
        root.refresh(false, true)

        val secondPath = createTempDir("second-checkout").toPath()
        Files.createDirectories(secondPath.resolve(".idea"))
        writeApp(secondPath.resolve("app"), "5.34.1", "modern-isolation")
        writeColorFixture(secondPath)
        val second = PlatformTestUtil.loadAndOpenProject(secondPath, testRootDisposable)

        try {
            val secondModule = doCreateRealModuleIn("second-app", second, getModuleType())
            val secondRoot = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(secondPath))
            PsiTestUtil.addContentRoot(secondModule, secondRoot)
            secondRoot.refresh(false, true)
            IndexingTestUtil.waitUntilIndexesAreReady(second)

            val firstSession = project.service<TaigaMcpSessionStatus>()
            val secondSession = second.service<TaigaMcpSessionStatus>()
            assertFalse(firstSession.successfulCall.get())
            assertFalse(secondSession.successfulCall.get())
            assertFalse(firstSession.id == secondSession.id)

            val inspect = tool("taiga_ui_inspect_project")
            val source = buildJsonObject { put("source", "app") }
            val firstCall = inspect.submitInProject(source, project)
            val secondCall = inspect.submitInProject(source, second)
            val first = PlatformTestUtil.waitForFuture(firstCall).successData()
            val modern = PlatformTestUtil.waitForFuture(secondCall).successData()

            assertEquals("4.110.0", first["version"]?.jsonPrimitive?.content)
            assertEquals("5.34.1", modern["version"]?.jsonPrimitive?.content)
            assertEquals(firstSession.id, first["webStormSession"]?.jsonPrimitive?.content)
            assertEquals(secondSession.id, modern["webStormSession"]?.jsonPrimitive?.content)
            assertNotNull(first["webStormConnection"])
            assertNotNull(modern["webStormConnection"])
            assertFalse(first["webStormConnection"] == modern["webStormConnection"])
            assertTrue(firstSession.successfulCall.get())
            assertTrue(secondSession.successfulCall.get())

            val icons = tool("taiga_ui_search_icons")
            val query =
                buildJsonObject {
                    put("source", "app")
                    put("query", "isolation")
                }
            val firstIcons = icons.submitInProject(query, project)
            val secondIcons = icons.submitInProject(query, second)
            assertIcon("@tui.legacy-isolation", PlatformTestUtil.waitForFuture(firstIcons).successData())
            assertIcon("@tui.modern-isolation", PlatformTestUtil.waitForFuture(secondIcons).successData())

            val legacyIcon =
                requireNotNull(
                    root.findFileByRelativePath("app/node_modules/@taiga-ui/icons/src/legacy-isolation.svg"),
                )
            runWriteAction { legacyIcon.rename(this, "updated-isolation.svg") }
            assertIcon("@tui.updated-isolation", icons.callInProject(query).successData())
            assertIcon("@tui.modern-isolation", icons.callInProject(query, second).successData())

            assertFolderPreviewsAreProjectBound(second)

            PlatformTestUtil.forceCloseProjectWithoutSaving(second)
            assertTrue(second.isDisposed)
            val surviving = inspect.callInProject(source).successData()
            assertEquals(first["webStormSession"], surviving["webStormSession"])
            assertEquals("4.110.0", surviving["version"]?.jsonPrimitive?.content)
            assertIcon("@tui.updated-isolation", icons.callInProject(query).successData())
        } finally {
            PlatformTestUtil.forceCloseProjectWithoutSaving(second)
        }
    }

    private fun writeColorFixture(path: Path) {
        val tokens = Files.createDirectories(path.resolve("node_modules/@taiga-ui/design-tokens"))
        Files.writeString(tokens.resolve("package.json"), """{"name":"@taiga-ui/design-tokens","version":"0.310.0"}""")
        Files.writeString(tokens.resolve("tokens.css"), ":root { --tui-white: #fff; }")
        Files.writeString(path.resolve("card.css"), ORIGINAL_COLOR)
    }

    private fun assertFolderPreviewsAreProjectBound(second: Project) {
        val preview = tool("taiga_ui_preview_folder_colors")
        val arguments = buildJsonObject { put("directory", ".") }
        val first = preview.callInProject(arguments, project).successData()
        val modern = preview.callInProject(arguments, second).successData()
        assertEquals("1", first["totalFiles"]?.jsonPrimitive?.content)
        assertEquals(first["files"], modern["files"])
        assertFalse(first["revision"] == modern["revision"])

        assertFolderApply(project, first, modern)
        assertFolderApply(second, modern, first)
    }

    private fun assertFolderApply(
        target: Project,
        own: JsonObject,
        foreign: JsonObject,
    ) {
        val apply = tool("taiga_ui_apply_folder_colors")

        fun arguments(preview: JsonObject) =
            buildJsonObject {
                put("directory", ".")
                put("revision", preview.getValue("revision"))
            }

        val stale = apply.callInProject(arguments(foreign), target)
        assertTrue(stale.isError)
        assertTrue(stale.toString().contains("Preview the folder again"))

        val pending = apply.callInProject(arguments(own), target).successData()
        assertEquals("confirmation_required", pending["status"]?.jsonPrimitive?.content)

        val path = Path.of(requireNotNull(target.basePath)).resolve("card.css")
        val file = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(path))
        val document = requireNotNull(FileDocumentManager.getInstance().getDocument(file))
        assertEquals(ORIGINAL_COLOR, document.text)
        assertEquals(ORIGINAL_COLOR, Files.readString(path))
    }

    private fun assertIcon(
        expected: String,
        result: JsonObject,
    ) {
        val match =
            result
                .getValue("matches")
                .jsonArray
                .single()
                .jsonObject
        assertEquals(expected, match["name"]?.jsonPrimitive?.content)
    }

    private companion object {
        const val ORIGINAL_COLOR = ".card { color: #fff; }"
    }
}
