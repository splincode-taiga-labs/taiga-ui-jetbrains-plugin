package org.taigaui.designtokens.mcp

import com.intellij.openapi.components.service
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

class TaigaMcpProjectIsolationTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testConcurrentProjectCallsKeepVersionsSessionsAndCachesSeparate() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        writeApp(root.toNioPath().resolve("app"), "4.110.0", "legacy-isolation")
        root.refresh(false, true)

        val secondPath = createTempDir("second-checkout").toPath()
        Files.createDirectories(secondPath.resolve(".idea"))
        writeApp(secondPath.resolve("app"), "5.34.1", "modern-isolation")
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

            PlatformTestUtil.forceCloseProjectWithoutSaving(second)
            assertTrue(second.isDisposed)
            val surviving = inspect.callInProject(source).successData()
            assertEquals(first["webStormSession"], surviving["webStormSession"])
            assertEquals("4.110.0", surviving["version"]?.jsonPrimitive?.content)
            assertIcon("@tui.legacy-isolation", icons.callInProject(query).successData())
        } finally {
            PlatformTestUtil.forceCloseProjectWithoutSaving(second)
        }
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
}
