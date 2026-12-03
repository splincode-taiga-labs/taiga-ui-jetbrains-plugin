package org.taigaui.designtokens.mcp

import com.intellij.openapi.application.PathManager
import com.intellij.testFramework.PsiTestUtil
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.taigaui.designtokens.diagnostics.NetworkRequestDiagnostics
import org.taigaui.designtokens.icons.CdnIconCatalogCache
import org.taigaui.designtokens.settings.taigaIdeCacheRoot
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant

class TaigaProjectCdnDiagnosticsTest : TaigaMcpTestCase() {
    override fun isCreateDirectoryBasedProject(): Boolean = true

    fun testProjectDoctorReportsMissingAndStaleCdnCatalogWithoutNetworkRequests() {
        val root = getOrCreateProjectBaseDir()
        PsiTestUtil.addContentRoot(module, root)
        val path = root.toNioPath()
        writeApp(path, "4.93.0", "local")
        val proprietary = Files.createDirectories(path.resolve("node_modules/@taiga-ui/proprietary"))
        Files.writeString(
            proprietary.resolve("package.json"),
            """{"name":"@taiga-ui/proprietary","version":"4.93.0"}""",
        )
        root.refresh(false, true)

        val disk = Path.of(PathManager.getSystemPath(), "taiga-ui-companion", "icons", "cdn-v1.json")
        val backup = Files.createTempFile("taiga-cdn-test-backup", ".json")
        val existed = Files.exists(disk)

        try {
            if (existed) {
                Files.copy(disk, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            }
            Files.deleteIfExists(disk)
            val before = NetworkRequestDiagnostics.snapshot()
            val inspect = tool("taiga_ui_inspect_project")
            val args = buildJsonObject { put("source", ".") }
            val missing = inspect.callInProject(args).successData()
            val missingCache = requireNotNull(missing["sources"]?.jsonObject?.get("cdnIconCache")).jsonObject
            assertEquals("unavailable", missingCache["freshness"]?.jsonPrimitive?.content)
            assertEquals("0", missingCache["count"]?.jsonPrimitive?.content)
            assertEquals(JsonNull, missingCache["fetchedAt"])

            val fetchedAt = Instant.parse("2026-01-01T00:00:00Z")
            val content = """{"icons":{"fancy/medium":["info-circle","search"]}}"""
            assertNotNull(CdnIconCatalogCache(taigaIdeCacheRoot().resolve("icons")).write(content, fetchedAt))
            val stale = inspect.callInProject(args).successData()
            val staleCache = requireNotNull(stale["sources"]?.jsonObject?.get("cdnIconCache")).jsonObject
            assertEquals("stale", staleCache["freshness"]?.jsonPrimitive?.content)
            assertEquals("2", staleCache["count"]?.jsonPrimitive?.content)
            assertEquals(fetchedAt.toString(), staleCache["fetchedAt"]?.jsonPrimitive?.content)

            val counters = requireNotNull(stale["networkRequests"]).jsonObject
            assertEquals(
                before.mapKeys { it.key.key }.mapValues { it.value.toString() },
                counters.mapValues { it.value.jsonPrimitive.content },
            )
            assertEquals(before, NetworkRequestDiagnostics.snapshot())
        } finally {
            if (existed) {
                Files.copy(backup, disk, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            } else {
                Files.deleteIfExists(disk)
            }
            Files.deleteIfExists(backup)
        }
    }
}
