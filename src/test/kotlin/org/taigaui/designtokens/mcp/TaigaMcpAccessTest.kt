package org.taigaui.designtokens.mcp

import com.intellij.openapi.components.service
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.EelOsFamily
import com.intellij.platform.eel.provider.LocalEelDescriptor
import com.intellij.testFramework.PsiTestUtil
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.taigaui.designtokens.settings.TaigaDesignTokensSettings
import java.nio.file.FileSystems
import java.nio.file.Files

class TaigaMcpAccessTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testMcpPathCannotFallBackToAnotherExecutionEnvironment() {
        val remote =
            object : EelDescriptor {
                override val name = "synthetic remote"
                override val osFamily = EelOsFamily.Posix
            }

        requireTaigaEelPath(LocalEelDescriptor, LocalEelDescriptor)
        requireTaigaEelPath(remote, remote)
        val error =
            org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                requireTaigaEelPath(remote, LocalEelDescriptor)
            }
        assertTrue(error.message.orEmpty().contains("project execution environment"))
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            requireTaigaEelPath(LocalEelDescriptor, remote)
        }
    }

    fun testMcpRelativePathsUseTheProjectFileSystem() {
        val directory = Files.createTempDirectory("taiga-mcp-path")
        val archive = directory.resolve("project.zip")

        try {
            FileSystems.newFileSystem(archive, mapOf("create" to "true")).use { fileSystem ->
                val root = fileSystem.getPath("/workspace")
                val selected = resolveTaigaMcpPath(root, "apps/demo/src/app.ts")
                assertSame(fileSystem, selected.fileSystem)
                assertEquals(root.resolve("apps/demo/src/app.ts"), selected)
                requireTaigaResolvedPath(selected, root.resolve("apps/demo/./src/app.ts"))
                org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                    requireTaigaResolvedPath(selected, root.resolve("apps/other/src/app.ts"))
                }
                org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                    requireTaigaResolvedPath(selected, directory.resolve("apps/demo/src/app.ts"))
                }
                assertEquals(root, resolveTaigaMcpPath(root, "."))

                for (source in listOf("", " ", "../outside", "apps/../demo", "/outside", "\u0000")) {
                    org.junit.Assert.assertThrows(IllegalStateException::class.java) {
                        resolveTaigaMcpPath(root, source)
                    }
                }
            }
        } finally {
            Files.deleteIfExists(archive)
            Files.deleteIfExists(directory)
        }
    }

    fun testDisablingExposureHidesTaigaToolsAndRejectsCachedCalls() {
        val settings = service<TaigaDesignTokensSettings>()
        val previouslyExposed = settings.exposeMcpTools
        settings.exposeMcpTools = true

        try {
            val allTools = registeredMcpTools().map { it.descriptor.name }.toSet()
            val otherTools = allTools.filterNot { it.startsWith("taiga_ui_") }.toSet()
            val cached = tool("taiga_ui_convert_rem")
            val args = buildJsonObject { put("rem", "1.25") }

            settings.exposeMcpTools = false

            assertEquals(otherTools, registeredMcpTools().map { it.descriptor.name }.toSet())
            val result = cached.callInProject(args)
            assertTrue(result.isError)
            assertTrue(result.toString().contains("Taiga UI MCP tools are disabled"))

            settings.exposeMcpTools = true

            assertEquals(allTools, registeredMcpTools().map { it.descriptor.name }.toSet())
            assertEquals(
                "20px",
                cached
                    .callInProject(args)
                    .successData()["css"]
                    ?.jsonPrimitive
                    ?.content,
            )
        } finally {
            settings.exposeMcpTools = previouslyExposed
        }
    }

    fun testDisablingChangesKeepsPreviewAndRejectsCachedMutationTools() {
        val settings = service<TaigaDesignTokensSettings>()
        val previouslyAllowed = settings.allowMcpChanges
        settings.allowMcpChanges = true

        try {
            val root = getOrCreateProjectBaseDir()
            PsiTestUtil.addContentRoot(module, root)
            val mutations =
                listOf(
                    "taiga_ui_apply_folder_colors",
                    "taiga_ui_apply_deprecated_tokens",
                    "taiga_ui_apply_import_fixes",
                    "taiga_ui_run_migration",
                    "taiga_ui_run_nx_migration_plan",
                ).map(::tool)

            settings.allowMcpChanges = false

            val preview =
                tool("taiga_ui_preview_folder_colors")
                    .callInProject(buildJsonObject { put("directory", ".") })
                    .successData()
            val args =
                buildJsonObject {
                    put("directory", ".")
                    put("revision", requireNotNull(preview["revision"]))
                }
            val available = registeredMcpTools().map { it.descriptor.name }.toSet()
            assertTrue("taiga_ui_inspect_migration" in available)
            assertTrue("taiga_ui_search_api" in available)
            assertTrue("taiga_ui_preview_deprecated_tokens" in available)
            assertTrue("taiga_ui_preview_import_fixes" in available)

            val sourceMutationTools = setOf("taiga_ui_apply_deprecated_tokens", "taiga_ui_apply_import_fixes")

            for (mutation in mutations) {
                assertFalse(mutation.descriptor.name in available)
                val mutationArgs =
                    if (mutation.descriptor.name in sourceMutationTools) {
                        buildJsonObject {
                            put("source", "styles.css")
                            put("revision", "cached")
                        }
                    } else {
                        args
                    }
                val result = mutation.callInProject(mutationArgs)
                assertTrue(result.isError)
                assertTrue(result.toString().contains("Project changes via Taiga UI MCP are disabled"))
            }

            settings.allowMcpChanges = true
            assertEquals(
                "no_changes",
                mutations
                    .first()
                    .callInProject(args)
                    .successData()["status"]
                    ?.jsonPrimitive
                    ?.content,
            )
        } finally {
            settings.allowMcpChanges = previouslyAllowed
        }
    }
}
