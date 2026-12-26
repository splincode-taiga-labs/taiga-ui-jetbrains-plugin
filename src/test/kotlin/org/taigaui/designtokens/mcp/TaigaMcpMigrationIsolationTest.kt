package org.taigaui.designtokens.mcp

import com.intellij.mcpserver.McpTool
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path

class TaigaMcpMigrationIsolationTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testMigrationRevisionsCannotAuthorizeAnotherProject() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        val firstPath = root.toNioPath()
        val secondPath = createTempDir("migration-checkout").toPath()
        Files.createDirectories(secondPath.resolve(".idea"))
        writeWorkspace(firstPath)
        writeWorkspace(secondPath)
        root.refresh(false, true)

        val second = PlatformTestUtil.loadAndOpenProject(secondPath, testRootDisposable)

        try {
            val secondModule = doCreateRealModuleIn("migration-app", second, getModuleType())
            val secondRoot = requireNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(secondPath))
            PsiTestUtil.addContentRoot(secondModule, secondRoot)
            secondRoot.refresh(false, true)

            assertIsolation("taiga_ui_inspect_migration", "taiga_ui_run_migration", second)
            for (path in listOf(firstPath, secondPath)) {
                assertWorkspaceUnchanged(path)
                assertFalse(Files.exists(path.resolve("migrations.json")))
                Files.writeString(path.resolve("migrations.json"), SAVED_PLAN)
            }
            root.refresh(false, true)
            secondRoot.refresh(false, true)

            assertIsolation("taiga_ui_inspect_nx_migration_plan", "taiga_ui_run_nx_migration_plan", second)
            for (path in listOf(firstPath, secondPath)) {
                assertWorkspaceUnchanged(path)
                assertEquals(SAVED_PLAN, Files.readString(path.resolve("migrations.json")))
            }
        } finally {
            PlatformTestUtil.forceCloseProjectWithoutSaving(second)
        }
    }

    private fun assertIsolation(
        inspectName: String,
        runName: String,
        second: Project,
    ) {
        val inspect = tool(inspectName)
        val args = buildJsonObject { put("directory", ".") }
        val firstCall = inspect.submitInProject(args, project)
        val secondCall = inspect.submitInProject(args, second)
        val first = PlatformTestUtil.waitForFuture(firstCall).successData()
        val other = PlatformTestUtil.waitForFuture(secondCall).successData()

        assertEquals(workspacePath(project), first["workspace"]?.jsonPrimitive?.content)
        assertEquals(workspacePath(second), other["workspace"]?.jsonPrimitive?.content)
        assertFalse(first["revision"] == other["revision"])

        val run = tool(runName)
        assertRevisionOwnership(run, project, first, other)
        assertRevisionOwnership(run, second, other, first)
    }

    private fun assertRevisionOwnership(
        run: McpTool,
        target: Project,
        own: JsonObject,
        foreign: JsonObject,
    ) {
        val rejected = run.callInProject(arguments(foreign), target)
        assertTrue(rejected.isError)
        assertTrue(rejected.toString().contains("Inspect the plan again"))

        val pending = run.callInProject(arguments(own), target).successData()
        assertEquals("confirmation_required", pending["status"]?.jsonPrimitive?.content)
    }

    private fun arguments(preview: JsonObject): JsonObject =
        buildJsonObject {
            put("directory", ".")
            put("revision", preview.getValue("revision"))
        }

    private fun workspacePath(target: Project): String =
        Path
            .of(requireNotNull(target.basePath))
            .toRealPath()
            .toString()

    private fun writeWorkspace(root: Path) {
        val nx = Files.createDirectories(root.resolve("node_modules/nx/bin"))
        val cdk = Files.createDirectories(root.resolve("node_modules/@taiga-ui/cdk"))
        Files.writeString(root.resolve("nx.json"), "{}")
        Files.writeString(root.resolve("package.json"), "{}")
        Files.writeString(nx.parent.resolve("package.json"), """{"bin":{"nx":"./bin/nx.js"}}""")
        Files.writeString(nx.resolve("nx.js"), "require('node:fs').writeFileSync('migration-ran', 'unexpected');")
        Files.writeString(cdk.resolve("package.json"), CDK_MANIFEST)
    }

    private fun assertWorkspaceUnchanged(root: Path) {
        assertFalse(Files.exists(root.resolve("migration-ran")))
        assertEquals("{}", Files.readString(root.resolve("package.json")))
        assertEquals(CDK_MANIFEST, Files.readString(root.resolve("node_modules/@taiga-ui/cdk/package.json")))
    }

    private companion object {
        const val CDK_MANIFEST = """{"name":"@taiga-ui/cdk","version":"4.110.0"}"""
        const val SAVED_PLAN = """{"migrations":[{"package":"@taiga-ui/cdk","name":"updateToV5","version":"5.0.0"}]}"""
    }
}
